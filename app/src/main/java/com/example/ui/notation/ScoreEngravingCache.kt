package com.example.ui.notation

import com.example.music.model.Accidental
import com.example.music.model.Hand
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

internal object SmuflGlyphs {
    const val BRACE = "\uE000"
    const val G_CLEF = "\uE050"
    const val F_CLEF = "\uE062"
    const val NOTEHEAD_WHOLE = "\uE0A2"
    const val NOTEHEAD_HALF = "\uE0A3"
    const val NOTEHEAD_BLACK = "\uE0A4"
    const val FLAG_8_UP = "\uE240"
    const val FLAG_8_DOWN = "\uE241"
    const val FLAG_16_UP = "\uE242"
    const val FLAG_16_DOWN = "\uE243"
    const val FLAG_32_UP = "\uE244"
    const val FLAG_32_DOWN = "\uE245"
    const val FLAT = "\uE260"
    const val NATURAL = "\uE261"
    const val SHARP = "\uE262"
    const val DOUBLE_SHARP = "\uE263"
    const val DOUBLE_FLAT = "\uE264"
    const val REST_WHOLE = "\uE4E3"
    const val REST_HALF = "\uE4E4"
    const val REST_QUARTER = "\uE4E5"
    const val REST_8 = "\uE4E6"
    const val REST_16 = "\uE4E7"
    const val REST_32 = "\uE4E8"
    const val PEDAL_MARK = "\uE650"
    const val PEDAL_STAR = "\uE655"
    const val METRONOME_QUARTER = "\uECA5"

    fun timeSigDigits(number: Int): String {
        return number.coerceAtLeast(1).toString().map { ch ->
            ('\uE080'.code + (ch - '0')).toChar()
        }.joinToString("")
    }

    fun accidental(acc: Accidental): String? = when (acc) {
        Accidental.FLAT -> FLAT
        Accidental.NATURAL -> NATURAL
        Accidental.SHARP -> SHARP
        Accidental.DOUBLE_SHARP -> DOUBLE_SHARP
        Accidental.DOUBLE_FLAT -> DOUBLE_FLAT
        Accidental.NONE -> null
    }
}

internal data class PrecomputedBeamPost(
    val baseX: Float,
    val startY: Float,
    val tipTargetY: Float,
    val beamCount: Int
)

internal data class PrecomputedBeamRun(
    val stemUp: Boolean,
    val posts: List<PrecomputedBeamPost>,
    val dxSpanFactor: Float
)

internal data class PrecomputedTieArc(
    val x1: Float,
    val x2: Float,
    val baseY: Float,
    val dir: Float
)

internal data class PrecomputedMeasureEngraving(
    val chordXShifts: Map<String, Float>,
    val chordShiftMultipliers: Map<String, Float>,
    val beamedIds: Set<String>,
    val beamRuns: List<PrecomputedBeamRun>
)

internal class PageEngravingCache(
    val page: PageLayout,
    val systems: Map<Int, List<MeasureLayout>>,
    val measureEngravings: Map<Int, PrecomputedMeasureEngraving>,
    val ties: List<PrecomputedTieArc>,
    val noteById: Map<String, NoteLayout>
)

internal fun buildPageEngravingCache(page: PageLayout): PageEngravingCache {
    val systems = page.measures.groupBy { it.systemIndex }
    val measureEngravings = HashMap<Int, PrecomputedMeasureEngraving>(page.measures.size)
    val noteById = HashMap<String, NoteLayout>(page.measures.size * 12)
    val allNotes = ArrayList<NoteLayout>(page.measures.size * 12)

    page.measures.forEach { m ->
        val shiftMults = HashMap<String, Float>()
        listOf(Hand.RIGHT, Hand.LEFT).forEach { hand ->
            val byBucket = m.noteLayouts
                .filter { it.note.hand == hand && !it.note.isRest && it.note.pitch != null }
                .groupBy { (it.note.startBeatInMeasure * 48.0).roundToInt() }
            byBucket.values.forEach { chord ->
                if (chord.size >= 2) {
                    val sorted = chord.sortedBy { it.y }
                    val stemUp = chord.first().stemUp
                    for (i in 0 until sorted.size - 1) {
                        val upper = sorted[i]
                        val lower = sorted[i + 1]
                        if (abs(lower.y - upper.y) <= NotationLayoutEngine.STAFF_STEP * 1.15f &&
                            !shiftMults.containsKey(upper.note.id)
                        ) {
                            val target = if (stemUp) upper.note.id else lower.note.id
                            shiftMults[target] = if (stemUp) 1f else -1f
                        }
                    }
                }
            }
        }

        val beamedIds = HashSet<String>()
        val beamRuns = ArrayList<PrecomputedBeamRun>()
        val groupSpan = when {
            m.timeSignature.beats == 6 && m.timeSignature.beatType == 8 -> 1.5
            m.timeSignature.beats == 3 && m.timeSignature.beatType == 8 -> 1.5
            m.timeSignature.beats == 3 -> 1.0
            else -> 1.0
        }

        val trebleTop = m.trebleTopY
        val bassTop = m.bassTopY
        val step = NotationLayoutEngine.STAFF_STEP

        val voiceGroups = m.noteLayouts.groupBy { it.note.hand to it.note.voice }
        voiceGroups.forEach { (handVoice, voiceNotes) ->
            val hand = handVoice.first
            val beatBuckets = voiceNotes
                .groupBy { (it.note.startBeatInMeasure * 48.0).roundToInt() }
                .entries
                .sortedBy { it.key }

            val runs = mutableListOf<List<List<NoteLayout>>>()
            var currentRun = mutableListOf<List<NoteLayout>>()
            var currentGroupIdx = -1

            for ((_, bucketNotes) in beatBuckets) {
                val anchor = bucketNotes.first()
                val isBeamable = !anchor.note.isRest && anchor.note.noteType.beamCount > 0
                val grpIdx = floor(anchor.note.startBeatInMeasure / groupSpan).toInt()
                if (isBeamable) {
                    val prevBeat = currentRun.lastOrNull()?.first()?.note?.startBeatInMeasure
                    val gapOk = prevBeat == null || (anchor.note.startBeatInMeasure - prevBeat) <= 1.05
                    if (currentRun.isEmpty() || (grpIdx == currentGroupIdx && gapOk)) {
                        currentRun.add(bucketNotes)
                        currentGroupIdx = grpIdx
                    } else {
                        if (currentRun.size >= 2) runs.add(currentRun)
                        currentRun = mutableListOf(bucketNotes)
                        currentGroupIdx = grpIdx
                    }
                } else {
                    if (currentRun.size >= 2) runs.add(currentRun)
                    currentRun = mutableListOf()
                    currentGroupIdx = -1
                }
            }
            if (currentRun.size >= 2) runs.add(currentRun)

            runs.forEach { run ->
                val allNotesInRun = run.flatten()
                val staffTop = if (hand == Hand.RIGHT) trebleTop else bassTop
                val staffMid = staffTop + 4f * step
                val avgY = allNotesInRun.map { it.y }.average().toFloat()
                val stemUp = avgY >= staffMid
                val minStemLen = 22f

                val posts = run.map { bucket ->
                    val bx = bucket.first().x
                    val topY = bucket.minOf { it.y }
                    val botY = bucket.maxOf { it.y }
                    val startY = if (stemUp) botY else topY
                    val tipY = (if (stemUp) topY else botY) + if (stemUp) -minStemLen else minStemLen
                    val maxBeams = bucket.maxOf { it.note.noteType.beamCount }
                    bucket.forEach { beamedIds.add(it.note.id) }
                    PrecomputedBeamPost(bx, startY, tipY, maxBeams)
                }
                beamRuns.add(PrecomputedBeamRun(stemUp = stemUp, posts = posts, dxSpanFactor = 1f))
            }
        }

        m.noteLayouts.forEach { nl ->
            noteById[nl.note.id] = nl
            allNotes.add(nl)
        }

        measureEngravings[m.measureIndex] = PrecomputedMeasureEngraving(
            chordXShifts = emptyMap(),
            chordShiftMultipliers = shiftMults,
            beamedIds = beamedIds,
            beamRuns = beamRuns
        )
    }

    val ties = ArrayList<PrecomputedTieArc>()
    allNotes.forEachIndexed { idx, startNl ->
        if (startNl.note.tieStart && startNl.note.pitch != null) {
            val endNl = allNotes.drop(idx + 1).firstOrNull {
                it.note.tieStop &&
                    it.note.hand == startNl.note.hand &&
                    it.note.pitch?.midiNumber == startNl.note.pitch.midiNumber &&
                    it.measureIndex <= startNl.measureIndex + 1
            }
            if (endNl != null && (endNl.measureIndex == startNl.measureIndex || endNl.x > startNl.x)) {
                val x1 = startNl.x + 4.5f
                val x2 = endNl.x - 4.5f
                if (x2 > x1 + 4f) {
                    val dir = if (startNl.stemUp) 1f else -1f
                    val baseY = startNl.y + dir * (1.2f * NotationLayoutEngine.STAFF_STEP)
                    ties.add(PrecomputedTieArc(x1 = x1, x2 = x2, baseY = baseY, dir = dir))
                }
            }
        }
    }

    return PageEngravingCache(
        page = page,
        systems = systems,
        measureEngravings = measureEngravings,
        ties = ties,
        noteById = noteById
    )
}
