package com.example.music.model

import kotlin.math.abs
import kotlin.math.roundToInt

enum class Hand {
    RIGHT,
    LEFT
}

enum class Accidental(val symbol: String, val alterValue: Int?) {
    NONE("", null),
    SHARP("♯", 1),
    FLAT("♭", -1),
    NATURAL("♮", 0),
    DOUBLE_SHARP("𝄪", 2),
    DOUBLE_FLAT("𝄫", -2)
}

enum class NoteType(
    val baseBeats: Double,
    val displayName: String,
    val xmlName: String,
    val beamCount: Int
) {
    WHOLE(4.0, "Whole", "whole", 0),
    HALF(2.0, "Half", "half", 0),
    QUARTER(1.0, "Quarter", "quarter", 0),
    EIGHTH(0.5, "Eighth", "eighth", 1),
    SIXTEENTH(0.25, "16th", "16th", 2),
    THIRTY_SECOND(0.125, "32nd", "32nd", 3);

    companion object {
        fun fromXml(type: String?): NoteType = when (type?.lowercase()) {
            "whole", "breve" -> WHOLE
            "half" -> HALF
            "quarter" -> QUARTER
            "eighth" -> EIGHTH
            "16th" -> SIXTEENTH
            "32nd", "64th" -> THIRTY_SECOND
            else -> QUARTER
        }

        fun fromDurationBeats(beats: Double): Pair<NoteType, Boolean> {
            val candidates = listOf(
                WHOLE to false,
                HALF to true,
                HALF to false,
                QUARTER to true,
                QUARTER to false,
                EIGHTH to true,
                EIGHTH to false,
                SIXTEENTH to true,
                SIXTEENTH to false,
                THIRTY_SECOND to false
            )
            return candidates.minByOrNull { (type, dotted) ->
                val target = if (dotted) type.baseBeats * 1.5 else type.baseBeats
                abs(target - beats)
            } ?: (QUARTER to false)
        }
    }
}

enum class Clef {
    TREBLE,
    BASS
}

enum class ScoreFormat(val label: String) {
    MUSIC_XML("MusicXML"),
    MIDI("MIDI"),
    PDF_REFERENCE("PDF Reference"),
    IMAGE_REFERENCE("Image Reference")
}

data class KeySignature(
    val fifths: Int = 0,
    val mode: String = "major"
) {
    val displayName: String
        get() {
            val clamped = fifths.coerceIn(-7, 7)
            return if (mode.equals("minor", ignoreCase = true)) {
                val minorNames = mapOf(
                    -7 to "Ab Minor", -6 to "Eb Minor", -5 to "Bb Minor",
                    -4 to "F Minor", -3 to "C Minor", -2 to "G Minor",
                    -1 to "D Minor", 0 to "A Minor", 1 to "E Minor",
                    2 to "B Minor", 3 to "F# Minor", 4 to "C# Minor",
                    5 to "G# Minor", 6 to "D# Minor", 7 to "A# Minor"
                )
                minorNames[clamped] ?: "A Minor"
            } else {
                val majorNames = mapOf(
                    -7 to "Cb Major", -6 to "Gb Major", -5 to "Db Major",
                    -4 to "Ab Major", -3 to "Eb Major", -2 to "Bb Major",
                    -1 to "F Major", 0 to "C Major", 1 to "G Major",
                    2 to "D Major", 3 to "A Major", 4 to "E Major",
                    5 to "B Major", 6 to "F# Major", 7 to "C# Major"
                )
                majorNames[clamped] ?: "C Major"
            }
        }

    fun keyAlterForStep(step: Char): Int {
        val sharpOrder = listOf('F', 'C', 'G', 'D', 'A', 'E', 'B')
        val flatOrder = listOf('B', 'E', 'A', 'D', 'G', 'C', 'F')
        val upper = step.uppercaseChar()
        return when {
            fifths > 0 && sharpOrder.take(fifths.coerceAtMost(7)).contains(upper) -> 1
            fifths < 0 && flatOrder.take((-fifths).coerceAtMost(7)).contains(upper) -> -1
            else -> 0
        }
    }
}

data class TimeSignature(
    val beats: Int = 4,
    val beatType: Int = 4
) {
    val measureQuarterBeats: Double
        get() = beats * (4.0 / beatType.coerceAtLeast(1))

    val displayName: String
        get() = "$beats/$beatType"

    val metronomeBeatsPerBar: Int
        get() = when {
            beatType == 8 && beats % 3 == 0 && beats >= 6 -> (beats / 3).coerceAtLeast(1)
            else -> beats.coerceAtLeast(1)
        }

    val metronomeStepQuarterBeats: Double
        get() = when {
            beatType == 8 && beats % 3 == 0 && beats >= 6 -> 1.5
            else -> 4.0 / beatType.coerceAtLeast(1)
        }
}

data class Pitch(
    val step: Char,
    val alter: Int = 0,
    val octave: Int
) {
    val midiNumber: Int
        get() {
            val baseSemitone = when (step.uppercaseChar()) {
                'C' -> 0
                'D' -> 2
                'E' -> 4
                'F' -> 5
                'G' -> 7
                'A' -> 9
                'B' -> 11
                else -> 0
            }
            return ((octave + 1) * 12 + baseSemitone + alter).coerceIn(21, 108)
        }

    /**
     * Diatonic step index where C0 = 0, D0 = 1, ..., C4 (Middle C) = 28, E4 = 30, etc.
     */
    val diatonicIndex: Int
        get() {
            val idx = when (step.uppercaseChar()) {
                'C' -> 0
                'D' -> 1
                'E' -> 2
                'F' -> 3
                'G' -> 4
                'A' -> 5
                'B' -> 6
                else -> 0
            }
            return octave * 7 + idx
        }

    val label: String
        get() {
            val acc = when (alter) {
                1 -> "#"
                -1 -> "b"
                2 -> "##"
                -2 -> "bb"
                else -> ""
            }
            return "${step.uppercaseChar()}$acc$octave"
        }

    companion object {
        fun fromMidi(midi: Int, preferFlat: Boolean = false): Pitch {
            val clamped = midi.coerceIn(21, 108)
            val octave = (clamped / 12) - 1
            val semitone = clamped % 12
            val sharpTable = arrayOf(
                'C' to 0, 'C' to 1, 'D' to 0, 'D' to 1,
                'E' to 0, 'F' to 0, 'F' to 1, 'G' to 0,
                'G' to 1, 'A' to 0, 'A' to 1, 'B' to 0
            )
            val flatTable = arrayOf(
                'C' to 0, 'D' to -1, 'D' to 0, 'E' to -1,
                'E' to 0, 'F' to 0, 'G' to -1, 'G' to 0,
                'A' to -1, 'A' to 0, 'B' to -1, 'B' to 0
            )
            val (step, alter) = if (preferFlat) flatTable[semitone] else sharpTable[semitone]
            return Pitch(step = step, alter = alter, octave = octave)
        }

        fun fromDiatonicIndex(index: Int, alter: Int = 0): Pitch {
            val clamped = index.coerceIn(5, 75) // A0 (5) to C8 (56)
            val octave = clamped / 7
            val steps = charArrayOf('C', 'D', 'E', 'F', 'G', 'A', 'B')
            val step = steps[clamped % 7]
            return Pitch(step = step, alter = alter, octave = octave)
        }
    }
}

data class ScoreNote(
    val id: String,
    val pitch: Pitch?,
    val isRest: Boolean,
    val hand: Hand,
    val staff: Int = if (hand == Hand.RIGHT) 1 else 2,
    val voice: Int = if (hand == Hand.RIGHT) 1 else 2,
    val startBeatInMeasure: Double,
    val durationBeats: Double,
    val noteType: NoteType,
    val dotted: Boolean = false,
    val accidental: Accidental = Accidental.NONE,
    val tieStart: Boolean = false,
    val tieStop: Boolean = false,
    val chordWithPrevious: Boolean = false,
    val finger: Int? = null,
    val velocity: Int = 84
)

data class ScoreMeasure(
    val number: Int,
    val notes: List<ScoreNote>,
    val keySignature: KeySignature? = null,
    val timeSignature: TimeSignature? = null,
    val tempoBpm: Int? = null
)

data class PlaybackNoteEvent(
    val noteId: String,
    val midiNumber: Int,
    val startBeatGlobal: Double,
    val durationBeats: Double,
    val hand: Hand,
    val velocity: Int,
    val measureIndex: Int,
    val pitchLabel: String,
    val finger: Int? = null
)

data class MeasureTimeline(
    val measureIndex: Int,
    val measureNumber: Int,
    val startBeatGlobal: Double,
    val durationBeats: Double,
    val tempoBpm: Int,
    val timeSignature: TimeSignature,
    val keySignature: KeySignature
)

enum class PedalType(val ccNumber: Int, val label: String, val startMark: String, val stopMark: String) {
    SUSTAIN(64, "Sustain", "Ped.", "*"),
    SOSTENUTO(66, "Sostenuto", "Sost.", "*"),
    UNA_CORDA(67, "Soft (Una Corda)", "una corda", "tre corde")
}

data class PedalEvent(
    val beatGlobal: Double,
    val isDown: Boolean,
    val pedalType: PedalType = PedalType.SUSTAIN
)

data class ScoreDocument(
    val id: String,
    val title: String,
    val composer: String,
    val genre: String = "Classical",
    val difficulty: String = "Intermediate",
    val keySignature: KeySignature = KeySignature(),
    val timeSignature: TimeSignature = TimeSignature(),
    val tempoBpm: Int = 100,
    val measures: List<ScoreMeasure> = emptyList(),
    val pedalEvents: List<PedalEvent> = emptyList(),
    val sourceFormat: ScoreFormat = ScoreFormat.MUSIC_XML,
    val isEditable: Boolean = true,
    val pageCount: Int = 1
) {
    val measureTimelines: List<MeasureTimeline> by lazy {
        var cursorBeat = 0.0
        var activeTime = timeSignature
        var activeKey = keySignature
        var activeTempo = tempoBpm
        measures.mapIndexed { idx, m ->
            m.timeSignature?.let { activeTime = it }
            m.keySignature?.let { activeKey = it }
            m.tempoBpm?.let { activeTempo = it }
            val dur = activeTime.measureQuarterBeats
            val tl = MeasureTimeline(
                measureIndex = idx,
                measureNumber = m.number,
                startBeatGlobal = cursorBeat,
                durationBeats = dur,
                tempoBpm = activeTempo,
                timeSignature = activeTime,
                keySignature = activeKey
            )
            cursorBeat += dur
            tl
        }
    }

    val totalBeats: Double by lazy {
        measureTimelines.sumOf { it.durationBeats }.coerceAtLeast(4.0)
    }

    val playbackEvents: List<PlaybackNoteEvent> by lazy {
        val timelines = measureTimelines
        val events = mutableListOf<PlaybackNoteEvent>()
        val openTies = mutableMapOf<Pair<Int, Hand>, MutableList<PlaybackNoteEvent>>()

        measures.forEachIndexed { mIdx, measure ->
            val mStart = timelines.getOrNull(mIdx)?.startBeatGlobal ?: 0.0
            measure.notes.forEach { note ->
                if (!note.isRest && note.pitch != null) {
                    val midi = note.pitch.midiNumber
                    val globalStart = mStart + note.startBeatInMeasure
                    val key = midi to note.hand
                    if (note.tieStop) {
                        val pending = openTies[key]?.removeFirstOrNull()
                        if (pending != null) {
                            val merged = pending.copy(
                                durationBeats = ((globalStart + note.durationBeats) - pending.startBeatGlobal).coerceAtLeast(0.125)
                            )
                            val idx = events.indexOfFirst { it.noteId == pending.noteId }
                            if (idx >= 0) events[idx] = merged
                            if (note.tieStart) {
                                openTies.getOrPut(key) { mutableListOf() }.add(merged)
                            }
                            return@forEach
                        }
                    }
                    val ev = PlaybackNoteEvent(
                        noteId = note.id,
                        midiNumber = midi,
                        startBeatGlobal = globalStart,
                        durationBeats = note.durationBeats.coerceAtLeast(0.125),
                        hand = note.hand,
                        velocity = note.velocity,
                        measureIndex = mIdx,
                        pitchLabel = note.pitch.label,
                        finger = note.finger
                    )
                    events.add(ev)
                    if (note.tieStart) {
                        openTies.getOrPut(key) { mutableListOf() }.add(ev)
                    }
                }
            }
        }
        events.sortedBy { it.startBeatGlobal }
    }

    fun effectiveTempoAtBeat(globalBeat: Double): Int {
        val m = measureTimelines.lastOrNull { it.startBeatGlobal <= globalBeat + 1e-6 }
        return m?.tempoBpm ?: tempoBpm
    }

    fun measureIndexAtBeat(globalBeat: Double): Int {
        val idx = measureTimelines.indexOfLast { it.startBeatGlobal <= globalBeat + 1e-6 }
        return idx.coerceAtLeast(0)
    }

    /**
     * Maps a global quarter-note beat position onto the exact time-signature-aware metronome grid.
     * Returns (globalTickIndex, beatIndexInMeasure) where beatIndexInMeasure == 0 is the downbeat.
     */
    fun metronomeTickAtBeat(globalBeat: Double): Pair<Int, Int> {
        val timelines = measureTimelines
        if (timelines.isEmpty()) return 0 to 0
        val mIdx = measureIndexAtBeat(globalBeat)
        var ticksBefore = 0
        for (i in 0 until mIdx) {
            ticksBefore += timelines[i].timeSignature.metronomeBeatsPerBar
        }
        val tl = timelines[mIdx]
        val step = tl.timeSignature.metronomeStepQuarterBeats.coerceAtLeast(0.25)
        val maxIdx = (tl.timeSignature.metronomeBeatsPerBar - 1).coerceAtLeast(0)
        val beatInBar = kotlin.math.floor(((globalBeat - tl.startBeatGlobal) + 1e-6) / step)
            .toInt()
            .coerceIn(0, maxIdx)
        return (ticksBefore + beatInBar) to beatInBar
    }
}

fun isBlackMidiKey(midi: Int): Boolean {
    return when (midi % 12) {
        1, 3, 6, 8, 10 -> true
        else -> false
    }
}

fun midiNoteName(midi: Int): String {
    val names = arrayOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")
    val octave = (midi / 12) - 1
    return "${names[midi.coerceIn(0, 127) % 12]}$octave"
}

fun snapBeat(beat: Double): Double = (beat * 48.0).roundToInt() / 48.0
