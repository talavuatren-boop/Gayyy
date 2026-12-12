package com.example.music.midi

import com.example.music.model.*
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

object MidiCodec {

    private data class RawMidiNote(
        val trackIndex: Int,
        val channel: Int,
        val midi: Int,
        val velocity: Int,
        val startTick: Long,
        val endTick: Long
    )

    fun parseBytes(
        bytes: ByteArray,
        fileName: String,
        scoreId: String = UUID.randomUUID().toString()
    ): ScoreDocument {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        if (bytes.size < 14) throw IllegalArgumentException("Invalid MIDI file")

        val headerTag = ByteArray(4).also { buf.get(it) }.toString(Charsets.US_ASCII)
        if (headerTag != "MThd") throw IllegalArgumentException("Missing MThd MIDI header")
        val headerLen = buf.int
        val format = buf.short.toInt() and 0xFFFF
        val numTracks = buf.short.toInt() and 0xFFFF
        val division = buf.short.toInt() and 0xFFFF
        if (headerLen > 6) buf.position(buf.position() + (headerLen - 6))

        val ppq = if ((division and 0x8000) == 0) division.coerceAtLeast(1) else 480

        var initialTempoBpm = 110
        var hasTempo = false
        var initialTime = TimeSignature(4, 4)
        var hasTime = false
        var initialKey = KeySignature(0, "major")
        var hasKey = false
        var titleFromTrack: String? = null

        val rawNotes = mutableListOf<RawMidiNote>()
        val rawPedalTicks = mutableListOf<Triple<Long, Boolean, PedalType>>()

        for (trackIdx in 0 until numTracks) {
            if (buf.remaining() < 8) break
            val tag = ByteArray(4).also { buf.get(it) }.toString(Charsets.US_ASCII)
            val trackLen = buf.int.coerceAtLeast(0)
            if (tag != "MTrk" || trackLen > buf.remaining()) break

            val trackEnd = buf.position() + trackLen
            var tick = 0L
            var runningStatus = 0
            val activeNotes = mutableMapOf<Pair<Int, Int>, Pair<Long, Int>>() // (channel, note) -> (startTick, vel)

            while (buf.position() < trackEnd) {
                val delta = readVlq(buf)
                tick += delta
                if (buf.position() >= trackEnd) break

                var status = buf.get().toInt() and 0xFF
                if (status < 0x80) {
                    buf.position(buf.position() - 1)
                    status = runningStatus
                } else if (status < 0xF0) {
                    runningStatus = status
                }

                if (status == 0xFF) {
                    // Meta event
                    if (buf.position() >= trackEnd) break
                    val metaType = buf.get().toInt() and 0xFF
                    val len = readVlq(buf).coerceIn(0, (trackEnd - buf.position()).coerceAtLeast(0))
                    val data = ByteArray(len).also { buf.get(it) }
                    when (metaType) {
                        0x03 -> {
                            val name = data.toString(Charsets.UTF_8).trim()
                            if (titleFromTrack == null && name.isNotBlank() && trackIdx == 0) {
                                titleFromTrack = name
                            }
                        }
                        0x51 -> if (len >= 3 && !hasTempo) {
                            val usPerQuarter = ((data[0].toInt() and 0xFF) shl 16) or
                                ((data[1].toInt() and 0xFF) shl 8) or
                                (data[2].toInt() and 0xFF)
                            if (usPerQuarter > 0) {
                                initialTempoBpm = (60_000_000.0 / usPerQuarter).roundToInt().coerceIn(30, 260)
                                hasTempo = true
                            }
                        }
                        0x58 -> if (len >= 2 && !hasTime) {
                            val num = data[0].toInt() and 0xFF
                            val denPow = data[1].toInt() and 0xFF
                            val den = 1 shl denPow.coerceIn(0, 5)
                            if (num > 0) {
                                initialTime = TimeSignature(num, den)
                                hasTime = true
                            }
                        }
                        0x59 -> if (len >= 2 && !hasKey) {
                            val fifths = data[0].toInt() // signed byte
                            val mode = if ((data[1].toInt() and 0xFF) == 1) "minor" else "major"
                            initialKey = KeySignature(fifths.coerceIn(-7, 7), mode)
                            hasKey = true
                        }
                    }
                } else if (status == 0xF0 || status == 0xF7) {
                    val len = readVlq(buf).coerceIn(0, (trackEnd - buf.position()).coerceAtLeast(0))
                    buf.position(buf.position() + len)
                } else {
                    val eventType = status and 0xF0
                    val channel = status and 0x0F
                    when (eventType) {
                        0x80, 0x90, 0xA0, 0xB0, 0xE0 -> {
                            if (buf.position() + 2 > trackEnd) break
                            val d1 = buf.get().toInt() and 0x7F
                            val d2 = buf.get().toInt() and 0x7F
                            if (eventType == 0x90 && d2 > 0) {
                                activeNotes[channel to d1] = tick to d2
                            } else if (eventType == 0x80 || (eventType == 0x90 && d2 == 0)) {
                                val start = activeNotes.remove(channel to d1)
                                if (start != null) {
                                    rawNotes.add(
                                        RawMidiNote(
                                            trackIndex = trackIdx,
                                            channel = channel,
                                            midi = d1,
                                            velocity = start.second,
                                            startTick = start.first,
                                            endTick = max(tick, start.first + (ppq / 8))
                                        )
                                    )
                                }
                            } else if (eventType == 0xB0) {
                                when (d1) {
                                    64 -> rawPedalTicks.add(Triple(tick, d2 >= 64, PedalType.SUSTAIN))
                                    66 -> rawPedalTicks.add(Triple(tick, d2 >= 64, PedalType.SOSTENUTO))
                                    67 -> rawPedalTicks.add(Triple(tick, d2 >= 64, PedalType.UNA_CORDA))
                                }
                            }
                        }
                        0xC0, 0xD0 -> {
                            if (buf.position() + 1 > trackEnd) break
                            buf.get()
                        }
                    }
                }
            }
            buf.position(trackEnd)
        }

        // Close dangling notes
        val measureQuarterBeats = initialTime.measureQuarterBeats
        val totalBeats = if (rawNotes.isEmpty()) 4.0 else {
            rawNotes.maxOf { it.endTick.toDouble() / ppq }
        }
        val numMeasures = ((totalBeats / measureQuarterBeats) + 0.999).toInt().coerceIn(1, 2000)

        // Heuristic: if Format 1 has multiple non-empty note tracks, map first note track to RIGHT, second to LEFT
        val noteTracks = rawNotes.map { it.trackIndex }.distinct().sorted()
        val preferFlat = initialKey.fifths < 0
        val measureNotes = Array(numMeasures) { mutableListOf<ScoreNote>() }
        var noteSeq = 0

        for (raw in rawNotes.sortedBy { it.startTick }) {
            val startBeatGlobal = snapBeat(raw.startTick.toDouble() / ppq)
            val durBeatsRaw = snapBeat((raw.endTick - raw.startTick).toDouble() / ppq).coerceAtLeast(0.25)
            val mIdx = (startBeatGlobal / measureQuarterBeats).toInt().coerceIn(0, numMeasures - 1)
            val startInMeasure = snapBeat(startBeatGlobal - mIdx * measureQuarterBeats)
            val remainingInMeasure = (measureQuarterBeats - startInMeasure).coerceAtLeast(0.25)
            val clampedDur = durBeatsRaw.coerceAtMost(remainingInMeasure)
            val (noteType, dotted) = NoteType.fromDurationBeats(clampedDur)
            val pitch = Pitch.fromMidi(raw.midi, preferFlat = preferFlat)
            val hand = when {
                format == 1 && noteTracks.size >= 2 -> {
                    if (raw.trackIndex == noteTracks[0]) Hand.RIGHT else Hand.LEFT
                }
                raw.midi >= 60 -> Hand.RIGHT
                else -> Hand.LEFT
            }
            val keyAlter = initialKey.keyAlterForStep(pitch.step)
            val accidental = if (pitch.alter != keyAlter) {
                when (pitch.alter) {
                    1 -> Accidental.SHARP
                    -1 -> Accidental.FLAT
                    0 -> Accidental.NATURAL
                    else -> Accidental.NONE
                }
            } else Accidental.NONE

            measureNotes[mIdx].add(
                ScoreNote(
                    id = "${scoreId}_mid_${noteSeq++}",
                    pitch = pitch,
                    isRest = false,
                    hand = hand,
                    staff = if (hand == Hand.RIGHT) 1 else 2,
                    voice = if (hand == Hand.RIGHT) 1 else 2,
                    startBeatInMeasure = startInMeasure,
                    durationBeats = clampedDur,
                    noteType = noteType,
                    dotted = dotted,
                    accidental = accidental,
                    velocity = raw.velocity
                )
            )
        }

        val measures = (0 until numMeasures).map { idx ->
            ScoreMeasure(
                number = idx + 1,
                notes = measureNotes[idx].sortedWith(
                    compareBy({ it.startBeatInMeasure }, { it.staff }, { -(it.pitch?.midiNumber ?: 0) })
                )
            )
        }

        val cleanTitle = titleFromTrack?.takeIf { it.isNotBlank() }
            ?: fileName.substringBeforeLast('.').replace('_', ' ').ifBlank { "MIDI Import" }

        val parsedPedals = rawPedalTicks
            .sortedBy { it.first }
            .map { (t, down, pType) ->
                PedalEvent(
                    beatGlobal = (t.toDouble() / ppq).coerceAtLeast(0.0),
                    isDown = down,
                    pedalType = pType
                )
            }

        return ScoreDocument(
            id = scoreId,
            title = cleanTitle,
            composer = "MIDI Import",
            genre = "Imported",
            difficulty = "Custom",
            keySignature = initialKey,
            timeSignature = initialTime,
            tempoBpm = initialTempoBpm,
            measures = measures,
            pedalEvents = parsedPedals,
            sourceFormat = ScoreFormat.MIDI,
            isEditable = true,
            pageCount = ((measures.size + 11) / 12).coerceAtLeast(1)
        )
    }

    fun encodeToMidi(score: ScoreDocument): ByteArray {
        val ppq = 480
        val out = ByteArrayOutputStream()

        // MThd: format 1, 3 tracks (tempo/meta, RH, LH)
        out.write("MThd".toByteArray(Charsets.US_ASCII))
        out.write(intToBytes(6))
        out.write(shortToBytes(1))
        out.write(shortToBytes(3))
        out.write(shortToBytes(ppq))

        // Track 0: Tempo, Time Signature, Key Signature, Title
        val metaTrack = ByteArrayOutputStream()
        writeVlq(metaTrack, 0)
        metaTrack.write(0xFF)
        metaTrack.write(0x03)
        val titleBytes = score.title.toByteArray(Charsets.UTF_8)
        writeVlq(metaTrack, titleBytes.size)
        metaTrack.write(titleBytes)

        // Tempo
        val usPerQuarter = (60_000_000.0 / score.tempoBpm.coerceIn(30, 260)).roundToInt()
        writeVlq(metaTrack, 0)
        metaTrack.write(0xFF)
        metaTrack.write(0x51)
        metaTrack.write(0x03)
        metaTrack.write((usPerQuarter ushr 16) and 0xFF)
        metaTrack.write((usPerQuarter ushr 8) and 0xFF)
        metaTrack.write(usPerQuarter and 0xFF)

        // Time signature
        val denPow = when (score.timeSignature.beatType) {
            1 -> 0
            2 -> 1
            4 -> 2
            8 -> 3
            16 -> 4
            else -> 2
        }
        writeVlq(metaTrack, 0)
        metaTrack.write(0xFF)
        metaTrack.write(0x58)
        metaTrack.write(0x04)
        metaTrack.write(score.timeSignature.beats and 0xFF)
        metaTrack.write(denPow)
        metaTrack.write(24)
        metaTrack.write(8)

        // Key signature
        writeVlq(metaTrack, 0)
        metaTrack.write(0xFF)
        metaTrack.write(0x59)
        metaTrack.write(0x02)
        metaTrack.write(score.keySignature.fifths and 0xFF)
        metaTrack.write(if (score.keySignature.mode.equals("minor", ignoreCase = true)) 1 else 0)

        // End of track
        writeVlq(metaTrack, 0)
        metaTrack.write(byteArrayOf(0xFF.toByte(), 0x2F, 0x00))
        writeTrackChunk(out, metaTrack.toByteArray())

        // Track 1: Right Hand (+ CC64 sustain pedal), Track 2: Left Hand
        val events = score.playbackEvents
        writeHandTrack(
            out = out,
            events = events.filter { it.hand == Hand.RIGHT },
            pedalEvents = score.pedalEvents,
            channel = 0,
            ppq = ppq,
            name = "Right Hand"
        )
        writeHandTrack(
            out = out,
            events = events.filter { it.hand == Hand.LEFT },
            pedalEvents = emptyList(),
            channel = 1,
            ppq = ppq,
            name = "Left Hand"
        )

        return out.toByteArray()
    }

    private data class MidiMsg(val tick: Long, val status: Int, val d1: Int, val d2: Int)

    private fun writeHandTrack(
        out: ByteArrayOutputStream,
        events: List<PlaybackNoteEvent>,
        pedalEvents: List<PedalEvent>,
        channel: Int,
        ppq: Int,
        name: String
    ) {
        val track = ByteArrayOutputStream()
        writeVlq(track, 0)
        track.write(0xFF)
        track.write(0x03)
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        writeVlq(track, nameBytes.size)
        track.write(nameBytes)

        val msgs = mutableListOf<MidiMsg>()
        events.forEach { ev ->
            val startTick = (ev.startBeatGlobal * ppq).roundToInt().toLong().coerceAtLeast(0L)
            val durTicks = (ev.durationBeats * ppq).roundToInt().toLong().coerceAtLeast(30L)
            msgs.add(MidiMsg(startTick, 0x90 or channel, ev.midiNumber and 0x7F, ev.velocity.coerceIn(1, 127)))
            msgs.add(MidiMsg(startTick + durTicks, 0x80 or channel, ev.midiNumber and 0x7F, 0))
        }
        pedalEvents.forEach { ped ->
            val tick = (ped.beatGlobal * ppq).roundToInt().toLong().coerceAtLeast(0L)
            msgs.add(MidiMsg(tick, 0xB0 or channel, ped.pedalType.ccNumber, if (ped.isDown) 127 else 0))
        }
        msgs.sortWith(compareBy({ it.tick }, { if ((it.status and 0xF0) == 0x80) 0 else 1 }))

        var lastTick = 0L
        for (m in msgs) {
            val delta = (m.tick - lastTick).coerceAtLeast(0L)
            lastTick = m.tick
            writeVlq(track, delta.toInt())
            track.write(m.status)
            track.write(m.d1)
            track.write(m.d2)
        }
        writeVlq(track, 0)
        track.write(byteArrayOf(0xFF.toByte(), 0x2F, 0x00))
        writeTrackChunk(out, track.toByteArray())
    }

    private fun writeTrackChunk(out: ByteArrayOutputStream, data: ByteArray) {
        out.write("MTrk".toByteArray(Charsets.US_ASCII))
        out.write(intToBytes(data.size))
        out.write(data)
    }

    private fun readVlq(buf: ByteBuffer): Int {
        var value = 0
        var count = 0
        while (buf.hasRemaining() && count < 4) {
            val b = buf.get().toInt() and 0xFF
            value = (value shl 7) or (b and 0x7F)
            if ((b and 0x80) == 0) break
            count++
        }
        return value
    }

    private fun writeVlq(out: ByteArrayOutputStream, value: Int) {
        var v = value.coerceAtLeast(0)
        var buffer = v and 0x7F
        while ((v ushr 7) > 0) {
            v = v ushr 7
            buffer = (buffer shl 8) or ((v and 0x7F) or 0x80)
        }
        while (true) {
            out.write(buffer and 0xFF)
            if ((buffer and 0x80) != 0) {
                buffer = buffer ushr 8
            } else {
                break
            }
        }
    }

    private fun intToBytes(v: Int): ByteArray = byteArrayOf(
        ((v ushr 24) and 0xFF).toByte(),
        ((v ushr 16) and 0xFF).toByte(),
        ((v ushr 8) and 0xFF).toByte(),
        (v and 0xFF).toByte()
    )

    private fun shortToBytes(v: Int): ByteArray = byteArrayOf(
        ((v ushr 8) and 0xFF).toByte(),
        (v and 0xFF).toByte()
    )
}
