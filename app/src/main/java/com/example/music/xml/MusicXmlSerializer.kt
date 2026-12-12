package com.example.music.xml

import com.example.music.model.*
import kotlin.math.roundToInt

object MusicXmlSerializer {

    private const val DIVISIONS = 4 // 1 quarter note = 4 divisions (supports 16ths cleanly)

    fun serialize(score: ScoreDocument): String {
        val sb = StringBuilder()
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<!DOCTYPE score-partwise PUBLIC "-//Recordare//DTD MusicXML 3.1 Partwise//EN" "http://www.musicxml.org/dtds/partwise.dtd">""")
        sb.appendLine("""<score-partwise version="3.1">""")
        sb.appendLine("""  <work><work-title>${escapeXml(score.title)}</work-title></work>""")
        sb.appendLine("""  <identification>""")
        sb.appendLine("""    <creator type="composer">${escapeXml(score.composer)}</creator>""")
        sb.appendLine("""    <encoding><software>Piano Studio</software></encoding>""")
        sb.appendLine("""  </identification>""")
        sb.appendLine("""  <part-list>""")
        sb.appendLine("""    <score-part id="P1"><part-name>Piano</part-name></score-part>""")
        sb.appendLine("""  </part-list>""")
        sb.appendLine("""  <part id="P1">""")

        val timelines = score.measureTimelines
        var activeTime = score.timeSignature
        score.measures.forEachIndexed { index, measure ->
            val mStartBeat = timelines.getOrNull(index)?.startBeatGlobal ?: 0.0
            sb.appendLine("""    <measure number="${measure.number}">""")
            val emitAttributes = index == 0 || measure.keySignature != null || measure.timeSignature != null
            if (emitAttributes) {
                sb.appendLine("""      <attributes>""")
                if (index == 0) {
                    sb.appendLine("""        <divisions>$DIVISIONS</divisions>""")
                }
                val k = measure.keySignature ?: if (index == 0) score.keySignature else null
                if (k != null) {
                    sb.appendLine("""        <key><fifths>${k.fifths}</fifths><mode>${escapeXml(k.mode)}</mode></key>""")
                }
                val t = measure.timeSignature ?: if (index == 0) score.timeSignature else null
                if (t != null) {
                    activeTime = t
                    sb.appendLine("""        <time><beats>${t.beats}</beats><beat-type>${t.beatType}</beat-type></time>""")
                }
                if (index == 0) {
                    sb.appendLine("""        <staves>2</staves>""")
                    sb.appendLine("""        <clef number="1"><sign>G</sign><line>2</line></clef>""")
                    sb.appendLine("""        <clef number="2"><sign>F</sign><line>4</line></clef>""")
                }
                sb.appendLine("""      </attributes>""")
            }

            val tempo = measure.tempoBpm ?: if (index == 0) score.tempoBpm else null
            if (tempo != null) {
                sb.appendLine("""      <direction placement="above"><direction-type><metronome><beat-unit>quarter</beat-unit><per-minute>$tempo</per-minute></metronome></direction-type><sound tempo="$tempo"/></direction>""")
            }

            val mDur = activeTime.measureQuarterBeats
            val measureTicks = (mDur * DIVISIONS).roundToInt().coerceAtLeast(1)
            val mPedals = score.pedalEvents.filter {
                it.beatGlobal >= mStartBeat - 0.02 && it.beatGlobal < mStartBeat + mDur - 0.01
            }
            for (ped in mPedals) {
                val offsetTicks = ((ped.beatGlobal - mStartBeat) * DIVISIONS).roundToInt().coerceIn(0, measureTicks)
                when (ped.pedalType) {
                    PedalType.SUSTAIN -> {
                        val pType = if (ped.isDown) "start" else "stop"
                        sb.appendLine("""      <direction placement="below"><direction-type><pedal type="$pType" line="yes" sign="yes"/></direction-type><offset>$offsetTicks</offset></direction>""")
                    }
                    PedalType.SOSTENUTO -> {
                        val pType = if (ped.isDown) "start" else "stop"
                        sb.appendLine("""      <direction placement="below"><direction-type><pedal type="$pType" sostenuto="yes" line="yes" sign="yes"/></direction-type><offset>$offsetTicks</offset></direction>""")
                    }
                    PedalType.UNA_CORDA -> {
                        val words = if (ped.isDown) "una corda" else "tre corde"
                        sb.appendLine("""      <direction placement="below"><direction-type><words font-style="italic">$words</words></direction-type><offset>$offsetTicks</offset></direction>""")
                    }
                }
            }

            val rightNotes = measure.notes.filter { it.hand == Hand.RIGHT }
            val leftNotes = measure.notes.filter { it.hand == Hand.LEFT }

            appendStaffNotes(sb, rightNotes, staff = 1, voice = 1, measureTicks = measureTicks)
            if (leftNotes.isNotEmpty()) {
                sb.appendLine("""      <backup><duration>$measureTicks</duration></backup>""")
                appendStaffNotes(sb, leftNotes, staff = 2, voice = 2, measureTicks = measureTicks)
            }

            sb.appendLine("""    </measure>""")
        }

        sb.appendLine("""  </part>""")
        sb.appendLine("""</score-partwise>""")
        return sb.toString()
    }

    private fun appendStaffNotes(
        sb: StringBuilder,
        notes: List<ScoreNote>,
        staff: Int,
        voice: Int,
        measureTicks: Int
    ) {
        if (notes.isEmpty()) return
        val sorted = notes.sortedBy { it.startBeatInMeasure }
        var cursorTicks = 0
        var lastStartTicks = -1

        for (note in sorted) {
            val startTicks = (note.startBeatInMeasure * DIVISIONS).roundToInt().coerceIn(0, measureTicks)
            val isChord = startTicks == lastStartTicks && !note.isRest
            if (!isChord && startTicks > cursorTicks) {
                val gap = startTicks - cursorTicks
                sb.appendLine("""      <forward><duration>$gap</duration></forward>""")
                cursorTicks = startTicks
            }
            val durTicks = (note.durationBeats * DIVISIONS).roundToInt().coerceAtLeast(1)

            sb.appendLine("""      <note>""")
            if (isChord) sb.appendLine("""        <chord/>""")
            if (note.isRest || note.pitch == null) {
                sb.appendLine("""        <rest/>""")
            } else {
                sb.appendLine("""        <pitch>""")
                sb.appendLine("""          <step>${note.pitch.step.uppercaseChar()}</step>""")
                if (note.pitch.alter != 0) {
                    sb.appendLine("""          <alter>${note.pitch.alter}</alter>""")
                }
                sb.appendLine("""          <octave>${note.pitch.octave}</octave>""")
                sb.appendLine("""        </pitch>""")
            }
            sb.appendLine("""        <duration>$durTicks</duration>""")
            if (note.tieStop) sb.appendLine("""        <tie type="stop"/>""")
            if (note.tieStart) sb.appendLine("""        <tie type="start"/>""")
            sb.appendLine("""        <voice>$voice</voice>""")
            sb.appendLine("""        <type>${note.noteType.xmlName}</type>""")
            if (note.dotted) sb.appendLine("""        <dot/>""")
            val accText = when (note.accidental) {
                Accidental.SHARP -> "sharp"
                Accidental.FLAT -> "flat"
                Accidental.NATURAL -> "natural"
                Accidental.DOUBLE_SHARP -> "double-sharp"
                Accidental.DOUBLE_FLAT -> "flat-flat"
                Accidental.NONE -> null
            }
            if (accText != null) sb.appendLine("""        <accidental>$accText</accidental>""")
            sb.appendLine("""        <staff>$staff</staff>""")
            if (note.finger != null) {
                sb.appendLine("""        <notations><technical><fingering>${note.finger}</fingering></technical></notations>""")
            }
            sb.appendLine("""      </note>""")

            if (!isChord) {
                lastStartTicks = startTicks
                cursorTicks = (startTicks + durTicks).coerceAtMost(measureTicks)
            }
        }
        if (cursorTicks < measureTicks) {
            sb.appendLine("""      <forward><duration>${measureTicks - cursorTicks}</duration></forward>""")
        }
    }

    private fun escapeXml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
