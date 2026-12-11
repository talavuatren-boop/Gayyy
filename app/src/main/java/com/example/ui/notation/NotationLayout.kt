package com.example.ui.notation

import com.example.music.model.*
import kotlin.math.max

data class BeatXAnchor(
    val beatInMeasure: Double,
    val x: Float
)

data class NoteLayout(
    val note: ScoreNote,
    val x: Float,
    val y: Float,
    val stemUp: Boolean,
    val measureIndex: Int,
    val pageIndex: Int
)

data class MeasureLayout(
    val measureIndex: Int,
    val measureNumber: Int,
    val pageIndex: Int,
    val systemIndex: Int,
    val leftX: Float,
    val rightX: Float,
    val contentStartX: Float,
    val trebleTopY: Float,
    val bassTopY: Float,
    val systemTopY: Float,
    val systemBottomY: Float,
    val showClefAndKey: Boolean,
    val showTimeSignature: Boolean,
    val keySignature: KeySignature,
    val timeSignature: TimeSignature,
    val startBeatGlobal: Double,
    val durationBeats: Double,
    val anchors: List<BeatXAnchor>,
    val noteLayouts: List<NoteLayout>
) {
    fun xForBeatInMeasure(beatInMeasure: Double): Float {
        if (anchors.isEmpty()) return contentStartX
        val clamped = beatInMeasure.coerceIn(0.0, durationBeats)
        if (clamped <= anchors.first().beatInMeasure) {
            val first = anchors.first()
            val t = if (first.beatInMeasure > 0.0) (clamped / first.beatInMeasure).toFloat() else 1f
            return contentStartX + (first.x - contentStartX) * t
        }
        for (i in 0 until anchors.size - 1) {
            val a = anchors[i]
            val b = anchors[i + 1]
            if (clamped <= b.beatInMeasure) {
                val span = (b.beatInMeasure - a.beatInMeasure).coerceAtLeast(1e-5)
                val t = ((clamped - a.beatInMeasure) / span).toFloat()
                return a.x + (b.x - a.x) * t
            }
        }
        val last = anchors.last()
        val remSpan = (durationBeats - last.beatInMeasure).coerceAtLeast(1e-5)
        val t = ((clamped - last.beatInMeasure) / remSpan).toFloat().coerceIn(0f, 1f)
        return last.x + ((rightX - 10f) - last.x) * t
    }
}

data class PageLayout(
    val pageIndex: Int,
    val width: Float,
    val height: Float,
    val showHeader: Boolean,
    val measures: List<MeasureLayout>
)

data class ScorePagePlan(
    val pages: List<PageLayout>,
    val allMeasures: List<MeasureLayout>,
    val staffStep: Float = 5.5f
) {
    fun cursorPositionAtBeat(globalBeat: Double): CursorLocation? {
        if (allMeasures.isEmpty()) return null
        val m = allMeasures.lastOrNull { it.startBeatGlobal <= globalBeat + 1e-6 } ?: allMeasures.first()
        val localBeat = (globalBeat - m.startBeatGlobal).coerceIn(0.0, m.durationBeats)
        val x = m.xForBeatInMeasure(localBeat)
        return CursorLocation(
            pageIndex = m.pageIndex,
            measureIndex = m.measureIndex,
            x = x,
            topY = m.trebleTopY - 22f,
            bottomY = m.bassTopY + 44f + 22f
        )
    }
}

data class CursorLocation(
    val pageIndex: Int,
    val measureIndex: Int,
    val x: Float,
    val topY: Float,
    val bottomY: Float
)

object NotationLayoutEngine {
    const val PAGE_WIDTH = 960f
    const val PAGE_HEIGHT = 1280f
    const val MARGIN_X = 56f
    const val STAFF_STEP = 5.5f          // half-space
    const val STAFF_HEIGHT = STAFF_STEP * 8f // 5 lines = 4 spaces = 44f
    const val GRAND_GAP = 72f            // distance between treble bottom and bass top
    const val SYSTEM_HEIGHT = STAFF_HEIGHT * 2f + GRAND_GAP // 160f

    fun staffYForDiatonic(diatonicIndex: Int, clef: Clef, staffTopY: Float): Float {
        // Treble top line = F5 (diatonic = 5*7 + 3 = 38)
        // Bass top line = A3 (diatonic = 3*7 + 5 = 26)
        val topLineDiatonic = if (clef == Clef.TREBLE) 38 else 26
        val stepsDown = topLineDiatonic - diatonicIndex
        return staffTopY + stepsDown * STAFF_STEP
    }

    fun layout(score: ScoreDocument, measuresPerSystem: Int = 2): ScorePagePlan {
        val timelines = score.measureTimelines
        val systemsPerPageFirst = 4
        val systemsPerPageNext = 5

        val usableWidth = PAGE_WIDTH - MARGIN_X * 2f
        val measureGroups = score.measures.chunked(measuresPerSystem.coerceIn(1, 4))

        val pages = mutableListOf<PageLayout>()
        val allMeasures = mutableListOf<MeasureLayout>()

        var groupIdx = 0
        var pageIdx = 0
        var globalMeasureIdx = 0

        while (groupIdx < measureGroups.size) {
            val isFirstPage = pageIdx == 0
            val maxSys = if (isFirstPage) systemsPerPageFirst else systemsPerPageNext
            var currentTopY = if (isFirstPage) 210f else 90f
            val pageMeasures = mutableListOf<MeasureLayout>()

            var sysOnPage = 0
            while (groupIdx < measureGroups.size && sysOnPage < maxSys) {
                val group = measureGroups[groupIdx]
                val trebleTop = currentTopY
                val bassTop = trebleTop + STAFF_HEIGHT + GRAND_GAP
                val sysBottom = bassTop + STAFF_HEIGHT

                // Compute prefix widths for each measure in system
                val prefixes = group.mapIndexed { posInSys, m ->
                    val showClef = posInSys == 0
                    val key = timelines.getOrNull(globalMeasureIdx + posInSys)?.keySignature ?: score.keySignature
                    val showKey = showClef || m.keySignature != null
                    val showTime = (globalMeasureIdx + posInSys == 0) || m.timeSignature != null
                    var p = 18f
                    if (showClef) p += 46f
                    if (showKey) p += (kotlin.math.abs(key.fifths) * 11f + 8f)
                    if (showTime) p += 30f
                    p
                }

                // Weight measure content width by beat diversity so dense 16th-note measures get more room
                val weights = group.map { m ->
                    val distinctBeats = m.notes.map { (it.startBeatInMeasure * 16).toInt() }.distinct().size
                    max(4, distinctBeats).toFloat()
                }
                val totalPrefix = prefixes.sum()
                val remainingWidth = (usableWidth - totalPrefix).coerceAtLeast(100f)
                val totalWeight = weights.sum().coerceAtLeast(1f)

                var cursorX = MARGIN_X
                group.forEachIndexed { posInSys, m ->
                    val mIdx = globalMeasureIdx + posInSys
                    val tl = timelines.getOrNull(mIdx)
                    val activeKey = tl?.keySignature ?: score.keySignature
                    val activeTime = tl?.timeSignature ?: score.timeSignature
                    val startGlobal = tl?.startBeatGlobal ?: 0.0
                    val durGlobal = tl?.durationBeats ?: activeTime.measureQuarterBeats

                    val mWidth = prefixes[posInSys] + remainingWidth * (weights[posInSys] / totalWeight)
                    val leftX = cursorX
                    val rightX = leftX + mWidth
                    val contentStartX = leftX + prefixes[posInSys]
                    val contentWidth = (rightX - contentStartX - 16f).coerceAtLeast(40f)

                    // Build proportional beat anchors
                    val sortedBeats = m.notes.map { it.startBeatInMeasure }.distinct().sorted()
                    val anchors = if (sortedBeats.isEmpty()) {
                        listOf(BeatXAnchor(0.0, contentStartX + 12f))
                    } else {
                        // Combine linear time proportion (65%) + equal event slot (35%) for readable engraving
                        sortedBeats.mapIndexed { idx, b ->
                            val timeFrac = (b / durGlobal.coerceAtLeast(0.5)).toFloat().coerceIn(0f, 0.96f)
                            val slotFrac = idx.toFloat() / max(1, sortedBeats.size).toFloat()
                            val blended = timeFrac * 0.65f + slotFrac * 0.35f
                            BeatXAnchor(b, contentStartX + 8f + blended * contentWidth)
                        }
                    }

                    val anchorMap = anchors.associate { ((it.beatInMeasure * 16).toInt()) to it.x }
                    val noteLayouts = m.notes.map { note ->
                        val nx = anchorMap[(note.startBeatInMeasure * 16).toInt()]
                            ?: contentStartX + 8f
                        val clef = if (note.hand == Hand.RIGHT) Clef.TREBLE else Clef.BASS
                        val staffTop = if (note.hand == Hand.RIGHT) trebleTop else bassTop
                        val ny = if (note.isRest || note.pitch == null) {
                            staffTop + STAFF_HEIGHT / 2f
                        } else {
                            staffYForDiatonic(note.pitch.diatonicIndex, clef, staffTop)
                        }
                        val midLineDiatonic = if (clef == Clef.TREBLE) 34 else 22
                        val stemUp = if (note.pitch != null) note.pitch.diatonicIndex < midLineDiatonic else true
                        NoteLayout(
                            note = note,
                            x = nx,
                            y = ny,
                            stemUp = stemUp,
                            measureIndex = mIdx,
                            pageIndex = pageIdx
                        )
                    }

                    val ml = MeasureLayout(
                        measureIndex = mIdx,
                        measureNumber = m.number,
                        pageIndex = pageIdx,
                        systemIndex = groupIdx,
                        leftX = leftX,
                        rightX = rightX,
                        contentStartX = contentStartX,
                        trebleTopY = trebleTop,
                        bassTopY = bassTop,
                        systemTopY = trebleTop,
                        systemBottomY = sysBottom,
                        showClefAndKey = posInSys == 0,
                        showTimeSignature = (mIdx == 0) || m.timeSignature != null,
                        keySignature = activeKey,
                        timeSignature = activeTime,
                        startBeatGlobal = startGlobal,
                        durationBeats = durGlobal,
                        anchors = anchors,
                        noteLayouts = noteLayouts
                    )
                    pageMeasures.add(ml)
                    allMeasures.add(ml)
                    cursorX = rightX
                }

                globalMeasureIdx += group.size
                groupIdx++
                sysOnPage++
                currentTopY += SYSTEM_HEIGHT + 78f
            }

            pages.add(
                PageLayout(
                    pageIndex = pageIdx,
                    width = PAGE_WIDTH,
                    height = PAGE_HEIGHT,
                    showHeader = isFirstPage,
                    measures = pageMeasures
                )
            )
            pageIdx++
        }

        return ScorePagePlan(pages = pages, allMeasures = allMeasures, staffStep = STAFF_STEP)
    }
}
