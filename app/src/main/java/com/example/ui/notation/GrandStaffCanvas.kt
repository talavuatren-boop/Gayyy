package com.example.ui.notation

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.music.model.*
import com.example.ui.theme.*
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

private object SmuflGlyphs {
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

private data class PrecomputedBeamPost(
    val baseX: Float,
    val startY: Float,
    val tipTargetY: Float,
    val beamCount: Int
)

private data class PrecomputedBeamRun(
    val stemUp: Boolean,
    val posts: List<PrecomputedBeamPost>,
    val dxSpanFactor: Float
)

private data class PrecomputedTieArc(
    val x1: Float,
    val x2: Float,
    val baseY: Float,
    val dir: Float
)

private data class PrecomputedMeasureEngraving(
    val chordXShifts: Map<String, Float>, // measured in scale=1 units (or head-width factor)
    val chordShiftMultipliers: Map<String, Float>, // +/- 1f for stemUp seconds
    val beamedIds: Set<String>,
    val beamRuns: List<PrecomputedBeamRun>
)

private class PageEngravingCache(
    val page: PageLayout,
    val systems: Map<Int, List<MeasureLayout>>,
    val measureEngravings: Map<Int, PrecomputedMeasureEngraving>,
    val ties: List<PrecomputedTieArc>,
    val noteById: Map<String, NoteLayout>
)

private fun buildPageEngravingCache(page: PageLayout): PageEngravingCache {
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

/**
 * Dual-layer sheet music canvas:
 * 1) Static engraved paper layer (HWUI-cached, zero invalidation during playback)
 * 2) Lightweight 120fps VSync overlay reading [beatProvider] directly inside Canvas DrawScope.
 */
@Composable
fun SheetMusicPageCanvas(
    score: ScoreDocument,
    page: PageLayout,
    totalPages: Int,
    activeNoteIds: Set<String>,
    selectedNoteId: String?,
    selectedMeasureIndex: Int?,
    fingerMap: Map<String, Int>,
    showFingerings: Boolean,
    editMode: Boolean,
    isPlaying: Boolean,
    currentBeatSnapshot: Double,
    beatProvider: () -> Double,
    onNoteOrMeasureTapped: (measureIndex: Int, note: ScoreNote?, beatInMeasure: Double) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val bravuraTypeface = remember(context) {
        runCatching { ResourcesCompat.getFont(context, R.font.bravura) }.getOrNull() ?: Typeface.SERIF
    }
    val playfairTypeface = remember(context) {
        runCatching { ResourcesCompat.getFont(context, R.font.playfair_display) }.getOrNull() ?: Typeface.SERIF
    }
    val sansTypeface = remember(context) {
        runCatching { ResourcesCompat.getFont(context, R.font.plus_jakarta_sans) }.getOrNull() ?: Typeface.SANS_SERIF
    }

    val playfairNormal = remember(playfairTypeface) { Typeface.create(playfairTypeface, Typeface.NORMAL) }
    val playfairItalic = remember(playfairTypeface) { Typeface.create(playfairTypeface, Typeface.ITALIC) }
    val playfairBoldItalic = remember(playfairTypeface) { Typeface.create(playfairTypeface, Typeface.BOLD_ITALIC) }
    val sansNormal = remember(sansTypeface) { Typeface.create(sansTypeface, Typeface.NORMAL) }
    val sansBold = remember(sansTypeface) { Typeface.create(sansTypeface, Typeface.BOLD) }

    val musicPaint = remember(bravuraTypeface) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = bravuraTypeface
            textAlign = Paint.Align.LEFT
        }
    }
    val textPaint = remember(playfairNormal) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = playfairNormal
        }
    }

    val inkArgb = remember { MusicInk.toArgb() }
    val subtleArgb = remember { MusicInkSubtle.toArgb() }
    val rhGoldArgb = remember { Color(0xFFB87F1E).toArgb() }
    val lhBlueArgb = remember { Color(0xFF1F6FEB).toArgb() }

    val pageCache = remember(page) { buildPageEngravingCache(page) }
    val isLastScorePage = remember(score.measures.size, page) {
        page.measures.lastOrNull()?.measureIndex == score.measures.lastIndex
    }

    // Isolated beat state read ONLY inside the dynamic overlay Canvas DrawScope
    val liveBeatState = remember(page.pageIndex, score.id) { mutableDoubleStateOf(currentBeatSnapshot) }
    LaunchedEffect(currentBeatSnapshot, isPlaying) {
        if (!isPlaying) {
            liveBeatState.doubleValue = currentBeatSnapshot
        }
    }
    LaunchedEffect(isPlaying, score.id, page.pageIndex) {
        if (!isPlaying) return@LaunchedEffect
        while (isActive) {
            withFrameNanos {
                liveBeatState.doubleValue = beatProvider()
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(page.width / page.height)
            .shadow(16.dp, RoundedCornerShape(6.dp))
            .clip(RoundedCornerShape(6.dp))
            .background(MusicPaper)
            .border(0.6.dp, MusicPaperBorder, RoundedCornerShape(6.dp))
    ) {
        // Layer 1: Static engraved score (no beat/playback dependencies -> zero per-frame redraws)
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(page, editMode) {
                    detectTapGestures { offset ->
                        val scaleX = page.width / size.width.toFloat()
                        val scaleY = page.height / size.height.toFloat()
                        val vx = offset.x * scaleX
                        val vy = offset.y * scaleY

                        val tappedMeasure = page.measures.firstOrNull { m ->
                            vx in m.leftX..m.rightX && vy in (m.systemTopY - 24f)..(m.systemBottomY + 42f)
                        } ?: return@detectTapGestures

                        val nearestNote = tappedMeasure.noteLayouts.minByOrNull { nl ->
                            val dx = nl.x - vx
                            val dy = nl.y - vy
                            dx * dx + dy * dy
                        }?.takeIf { nl ->
                            val dx = nl.x - vx
                            val dy = nl.y - vy
                            (dx * dx + dy * dy) < 360f
                        }

                        val contentSpan = (tappedMeasure.rightX - tappedMeasure.contentStartX).coerceAtLeast(1f)
                        val rel = ((vx - tappedMeasure.contentStartX) / contentSpan).coerceIn(0f, 0.99f)
                        val tappedBeat = snapBeat(rel * tappedMeasure.durationBeats)

                        onNoteOrMeasureTapped(tappedMeasure.measureIndex, nearestNote?.note, tappedBeat)
                    }
                }
        ) {
            if (size.width <= 40f || size.height <= 40f) return@Canvas
            val scale = size.width / page.width
            val step = NotationLayoutEngine.STAFF_STEP * scale
            val emPx = 8f * step

            if (page.showHeader) {
                drawScoreHeader(
                    score = score,
                    scale = scale,
                    pageWidthPx = size.width,
                    musicPaint = musicPaint,
                    textPaint = textPaint,
                    playfairNormal = playfairNormal,
                    sansBold = sansBold,
                    inkArgb = inkArgb,
                    subtleArgb = subtleArgb
                )
            }

            if (totalPages > 1) {
                drawIntoCanvas { canvas ->
                    textPaint.typeface = playfairNormal
                    textPaint.color = subtleArgb
                    textPaint.textSize = 13f * scale
                    textPaint.textAlign = Paint.Align.CENTER
                    canvas.nativeCanvas.drawText(
                        "${page.pageIndex + 1}",
                        size.width / 2f,
                        size.height - 26f * scale,
                        textPaint
                    )
                }
            }

            pageCache.systems.forEach { (_, sysMeasures) ->
                val firstM = sysMeasures.first()
                val lastM = sysMeasures.last()
                val sysLeft = firstM.leftX * scale
                val sysRight = lastM.rightX * scale
                val trebleTop = firstM.trebleTopY * scale
                val bassTop = firstM.bassTopY * scale
                val sysBottom = firstM.systemBottomY * scale

                drawLine(
                    color = MusicInk,
                    start = Offset(sysLeft, trebleTop),
                    end = Offset(sysLeft, sysBottom),
                    strokeWidth = (1.5f * scale).coerceAtLeast(1.0f)
                )
                drawSmuflBrace(
                    musicPaint = musicPaint,
                    emPx = emPx,
                    sysLeft = sysLeft,
                    trebleTop = trebleTop,
                    sysBottom = sysBottom,
                    scale = scale,
                    inkArgb = inkArgb
                )

                val staffLineStroke = (0.95f * scale).coerceAtLeast(0.7f)
                for (lineIdx in 0..4) {
                    val ty = trebleTop + lineIdx * 2f * step
                    drawLine(
                        color = MusicInk.copy(alpha = 0.88f),
                        start = Offset(sysLeft, ty),
                        end = Offset(sysRight, ty),
                        strokeWidth = staffLineStroke
                    )
                    val by = bassTop + lineIdx * 2f * step
                    drawLine(
                        color = MusicInk.copy(alpha = 0.88f),
                        start = Offset(sysLeft, by),
                        end = Offset(sysRight, by),
                        strokeWidth = staffLineStroke
                    )
                }

                sysMeasures.forEachIndexed { posInSys, m ->
                    val mLeft = m.leftX * scale
                    val mRight = m.rightX * scale
                    val isLastMeasureInScore = m.measureIndex == score.measures.lastIndex

                    if (editMode && selectedMeasureIndex == m.measureIndex) {
                        drawRoundRect(
                            color = AccentCobalt.copy(alpha = 0.08f),
                            topLeft = Offset(mLeft, trebleTop - 14f * scale),
                            size = Size(
                                (mRight - mLeft).coerceAtLeast(1f),
                                (sysBottom - trebleTop + 34f * scale).coerceAtLeast(1f)
                            ),
                            cornerRadius = CornerRadius(6f * scale, 6f * scale)
                        )
                    }

                    if (posInSys == 0 && m.measureNumber > 1) {
                        drawIntoCanvas { canvas ->
                            textPaint.typeface = sansNormal
                            textPaint.color = subtleArgb
                            textPaint.textSize = 11f * scale
                            textPaint.textAlign = Paint.Align.LEFT
                            canvas.nativeCanvas.drawText(
                                "${m.measureNumber}",
                                mLeft + 2f * scale,
                                trebleTop - 9f * scale,
                                textPaint
                            )
                        }
                    }

                    if (isLastMeasureInScore) {
                        drawLine(
                            color = MusicInk,
                            start = Offset(mRight - 4.5f * scale, trebleTop),
                            end = Offset(mRight - 4.5f * scale, sysBottom),
                            strokeWidth = (1.1f * scale).coerceAtLeast(0.8f)
                        )
                        drawLine(
                            color = MusicInk,
                            start = Offset(mRight, trebleTop),
                            end = Offset(mRight, sysBottom),
                            strokeWidth = (3.4f * scale).coerceAtLeast(2.0f)
                        )
                    } else {
                        drawLine(
                            color = MusicInk.copy(alpha = 0.88f),
                            start = Offset(mRight, trebleTop),
                            end = Offset(mRight, sysBottom),
                            strokeWidth = (1.05f * scale).coerceAtLeast(0.8f)
                        )
                    }

                    var xOffset = mLeft + 7f * scale
                    musicPaint.textSize = emPx
                    musicPaint.color = inkArgb
                    musicPaint.textAlign = Paint.Align.LEFT

                    if (m.showClefAndKey) {
                        drawIntoCanvas { canvas ->
                            canvas.nativeCanvas.drawText(
                                SmuflGlyphs.G_CLEF,
                                xOffset,
                                trebleTop + 6f * step,
                                musicPaint
                            )
                            canvas.nativeCanvas.drawText(
                                SmuflGlyphs.F_CLEF,
                                xOffset + 1f * scale,
                                bassTop + 2f * step,
                                musicPaint
                            )
                        }
                        xOffset += 29f * scale
                    }

                    if (m.showClefAndKey || score.measures.getOrNull(m.measureIndex)?.keySignature != null) {
                        val keyWidth = drawKeySignatureSmufl(
                            musicPaint = musicPaint,
                            fifths = m.keySignature.fifths.coerceIn(-7, 7),
                            startX = xOffset,
                            trebleTop = trebleTop,
                            bassTop = bassTop,
                            step = step,
                            scale = scale,
                            inkArgb = inkArgb
                        )
                        xOffset += keyWidth
                    }

                    if (m.showTimeSignature) {
                        drawTimeSignatureSmufl(
                            musicPaint = musicPaint,
                            time = m.timeSignature,
                            x = xOffset + 2f * scale,
                            trebleTop = trebleTop,
                            bassTop = bassTop,
                            step = step,
                            inkArgb = inkArgb
                        )
                    }

                    drawStaticMeasureNotesSmufl(
                        musicPaint = musicPaint,
                        textPaint = textPaint,
                        playfairItalic = playfairItalic,
                        measure = m,
                        engraving = pageCache.measureEngravings[m.measureIndex],
                        scale = scale,
                        step = step,
                        emPx = emPx,
                        selectedNoteId = selectedNoteId,
                        fingerMap = fingerMap,
                        showFingerings = showFingerings,
                        inkArgb = inkArgb,
                        rhGoldArgb = rhGoldArgb,
                        lhBlueArgb = lhBlueArgb
                    )

                    if (m.pedalMarks.isNotEmpty()) {
                        drawStaticMeasurePedalMarksSmufl(
                            musicPaint = musicPaint,
                            textPaint = textPaint,
                            playfairBoldItalic = playfairBoldItalic,
                            measure = m,
                            scale = scale,
                            step = step,
                            inkArgb = inkArgb
                        )
                    }
                }
            }

            drawPrecomputedTies(pageCache.ties, scale)
        }

        // Layer 2: Lightweight 120fps VSync cursor, active note highlight, and active pedal highlight
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (size.width <= 40f || size.height <= 40f) return@Canvas
            val scale = size.width / page.width
            val step = NotationLayoutEngine.STAFF_STEP * scale
            val nowBeat = liveBeatState.doubleValue

            // Active note highlights (minimal draw circles over static engraved heads)
            if (activeNoteIds.isNotEmpty()) {
                activeNoteIds.forEach { id ->
                    val nl = pageCache.noteById[id] ?: return@forEach
                    if (nl.note.isRest) return@forEach
                    val nx = nl.x * scale
                    val ny = nl.y * scale
                    val highlight = if (nl.note.hand == Hand.RIGHT) RightHandGold else LeftHandBlue
                    drawCircle(
                        color = highlight.copy(alpha = 0.28f),
                        radius = 10.5f * scale,
                        center = Offset(nx, ny)
                    )
                    drawCircle(
                        color = highlight,
                        radius = 4.2f * scale,
                        center = Offset(nx, ny)
                    )
                }
            }

            // Active pedal gold shimmer underline when pedal mark is currently depressed
            page.measures.forEach { m ->
                if (m.pedalMarks.isEmpty()) return@forEach
                val basePedY = m.systemBottomY * scale + 24f * scale
                m.pedalMarks.forEach { pm ->
                    if (!pm.isDown) return@forEach
                    val nextReleaseBeat = score.pedalEvents.firstOrNull {
                        it.pedalType == pm.pedalType && !it.isDown && it.beatGlobal > pm.beatGlobal + 0.015
                    }?.beatGlobal ?: Double.MAX_VALUE
                    if (nowBeat in pm.beatGlobal..nextReleaseBeat) {
                        val px = pm.x * scale
                        val rowY = when (pm.pedalType) {
                            PedalType.SUSTAIN -> basePedY
                            PedalType.SOSTENUTO -> basePedY + 13f * scale
                            PedalType.UNA_CORDA -> basePedY + 25f * scale
                        }
                        drawCircle(
                            color = Color(0xFFC89228).copy(alpha = 0.34f),
                            radius = 11f * scale,
                            center = Offset(px + 3f * scale, rowY - 3f * scale)
                        )
                        val endPx = pm.endX?.times(scale)?.minus(4f * scale)
                        if (endPx != null && endPx > px + 22f * scale) {
                            val lineStart = px + if (pm.pedalType == PedalType.UNA_CORDA) 42f * scale else 20f * scale
                            if (endPx > lineStart + 6f * scale) {
                                drawLine(
                                    color = Color(0xFFC89228).copy(alpha = 0.78f),
                                    start = Offset(lineStart, rowY - 2f * scale),
                                    end = Offset(endPx, rowY - 2f * scale),
                                    strokeWidth = (2.2f * scale).coerceAtLeast(1.4f)
                                )
                            }
                        }
                    }
                }
            }

            // Smooth VSync vertical playback cursor line
            val firstStart = page.measures.firstOrNull()?.startBeatGlobal ?: return@Canvas
            val lastM = page.measures.lastOrNull() ?: return@Canvas
            val pageEnd = lastM.startBeatGlobal + lastM.durationBeats
            val onThisPage = if (isLastScorePage) {
                nowBeat >= firstStart - 1e-6 && nowBeat <= pageEnd + 1e-6
            } else {
                nowBeat >= firstStart - 1e-6 && nowBeat < pageEnd - 1e-6
            }
            if (onThisPage) {
                val activeMeasure = page.measures.lastOrNull { it.startBeatGlobal <= nowBeat + 1e-6 }
                    ?: page.measures.first()
                val localBeat = (nowBeat - activeMeasure.startBeatGlobal).coerceIn(0.0, activeMeasure.durationBeats)
                val cx = activeMeasure.xForBeatInMeasure(localBeat) * scale
                val cyTop = (activeMeasure.trebleTopY - 16f) * scale
                val cyBottom = (activeMeasure.bassTopY + NotationLayoutEngine.STAFF_HEIGHT + 16f) * scale

                drawLine(
                    color = ChampagneGold.copy(alpha = 0.25f),
                    start = Offset(cx, cyTop),
                    end = Offset(cx, cyBottom),
                    strokeWidth = (8.5f * scale).coerceAtLeast(3.5f)
                )
                drawLine(
                    color = Color(0xFFC89228),
                    start = Offset(cx, cyTop),
                    end = Offset(cx, cyBottom),
                    strokeWidth = (2.2f * scale).coerceAtLeast(1.4f)
                )
            }
        }
    }
}

private fun DrawScope.drawScoreHeader(
    score: ScoreDocument,
    scale: Float,
    pageWidthPx: Float,
    musicPaint: Paint,
    textPaint: Paint,
    playfairNormal: Typeface,
    sansBold: Typeface,
    inkArgb: Int,
    subtleArgb: Int
) {
    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas

        textPaint.typeface = playfairNormal
        textPaint.color = inkArgb
        textPaint.textSize = 35f * scale
        textPaint.textAlign = Paint.Align.CENTER
        nc.drawText(score.title.ifBlank { "Untitled Score" }, pageWidthPx / 2f, 76f * scale, textPaint)

        textPaint.typeface = playfairNormal
        textPaint.color = subtleArgb
        textPaint.textSize = 15.5f * scale
        textPaint.textAlign = Paint.Align.RIGHT
        nc.drawText(score.composer, pageWidthPx - 52f * scale, 118f * scale, textPaint)

        val metX = 88f * scale
        val metY = 166f * scale
        musicPaint.color = inkArgb
        musicPaint.textSize = 20f * scale
        musicPaint.textAlign = Paint.Align.LEFT
        nc.drawText(SmuflGlyphs.METRONOME_QUARTER, metX, metY, musicPaint)

        val qWidth = musicPaint.measureText(SmuflGlyphs.METRONOME_QUARTER)
        textPaint.typeface = sansBold
        textPaint.color = inkArgb
        textPaint.textSize = 14f * scale
        textPaint.textAlign = Paint.Align.LEFT
        nc.drawText(" = ${score.tempoBpm}", metX + qWidth + 2f * scale, metY, textPaint)
    }
}

private fun DrawScope.drawSmuflBrace(
    musicPaint: Paint,
    emPx: Float,
    sysLeft: Float,
    trebleTop: Float,
    sysBottom: Float,
    scale: Float,
    inkArgb: Int
) {
    val sysHeight = (sysBottom - trebleTop).coerceAtLeast(10f)
    val yScale = sysHeight / emPx.coerceAtLeast(1f)
    val xScale = (yScale * 0.44f).coerceIn(0.95f, 2.2f)
    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        musicPaint.color = inkArgb
        musicPaint.textSize = emPx
        musicPaint.textAlign = Paint.Align.LEFT
        val rawW = musicPaint.measureText(SmuflGlyphs.BRACE).coerceAtLeast(2f)
        nc.save()
        nc.translate(sysLeft - 2.5f * scale - rawW * xScale, sysBottom)
        nc.scale(xScale, yScale)
        nc.drawText(SmuflGlyphs.BRACE, 0f, 0f, musicPaint)
        nc.restore()
    }
}

private fun DrawScope.drawKeySignatureSmufl(
    musicPaint: Paint,
    fifths: Int,
    startX: Float,
    trebleTop: Float,
    bassTop: Float,
    step: Float,
    scale: Float,
    inkArgb: Int
): Float {
    if (fifths == 0) return 0f
    val count = abs(fifths).coerceAtMost(7)
    val isSharp = fifths > 0
    val glyph = if (isSharp) SmuflGlyphs.SHARP else SmuflGlyphs.FLAT

    val trebleSharpSteps = listOf(0, 3, -1, 2, 5, 1, 4)
    val bassSharpSteps = listOf(2, 5, 1, 4, 7, 3, 6)
    val trebleFlatSteps = listOf(4, 1, 5, 2, 6, 3, 7)
    val bassFlatSteps = listOf(6, 3, 7, 4, 8, 5, 9)

    val tSteps = if (isSharp) trebleSharpSteps else trebleFlatSteps
    val bSteps = if (isSharp) bassSharpSteps else bassFlatSteps

    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        musicPaint.color = inkArgb
        musicPaint.textAlign = Paint.Align.LEFT
        for (i in 0 until count) {
            val x = startX + i * 8.2f * scale
            nc.drawText(glyph, x, trebleTop + tSteps[i] * step, musicPaint)
            nc.drawText(glyph, x, bassTop + bSteps[i] * step, musicPaint)
        }
    }
    return count * 8.2f * scale + 5f * scale
}

private fun DrawScope.drawTimeSignatureSmufl(
    musicPaint: Paint,
    time: TimeSignature,
    x: Float,
    trebleTop: Float,
    bassTop: Float,
    step: Float,
    inkArgb: Int
) {
    val num = SmuflGlyphs.timeSigDigits(time.beats)
    val den = SmuflGlyphs.timeSigDigits(time.beatType)
    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        musicPaint.color = inkArgb
        musicPaint.textAlign = Paint.Align.LEFT
        listOf(trebleTop, bassTop).forEach { top ->
            nc.drawText(num, x, top + 2f * step, musicPaint)
            nc.drawText(den, x, top + 6f * step, musicPaint)
        }
    }
}

private fun DrawScope.drawStaticMeasureNotesSmufl(
    musicPaint: Paint,
    textPaint: Paint,
    playfairItalic: Typeface,
    measure: MeasureLayout,
    engraving: PrecomputedMeasureEngraving?,
    scale: Float,
    step: Float,
    emPx: Float,
    selectedNoteId: String?,
    fingerMap: Map<String, Int>,
    showFingerings: Boolean,
    inkArgb: Int,
    rhGoldArgb: Int,
    lhBlueArgb: Int
) {
    val trebleTop = measure.trebleTopY * scale
    val bassTop = measure.bassTopY * scale
    musicPaint.textSize = emPx
    val headBlackW = musicPaint.measureText(SmuflGlyphs.NOTEHEAD_BLACK).coerceAtLeast(6f * scale)
    val headHalfW = headBlackW * 0.5f

    val shiftMults = engraving?.chordShiftMultipliers ?: emptyMap()
    val beamedIds = engraving?.beamedIds ?: emptySet()
    val beamRuns = engraving?.beamRuns ?: emptyList()

    // Draw precomputed beams & stems cleanly
    beamRuns.forEach { run ->
        val stemUp = run.stemUp
        val stemOffset = if (stemUp) headHalfW - 0.5f * scale else -(headHalfW - 0.5f * scale)
        val firstBaseX = run.posts.first().baseX * scale + stemOffset
        val lastBaseX = run.posts.last().baseX * scale + stemOffset
        var y1 = run.posts.first().tipTargetY * scale
        var y2 = run.posts.last().tipTargetY * scale
        val maxSlant = 8.5f * scale
        y2 = y1 + (y2 - y1).coerceIn(-maxSlant, maxSlant)

        val dxSpan = (lastBaseX - firstBaseX).coerceAtLeast(1f)
        var extraShift = 0f
        run.posts.forEach { p ->
            val px = p.baseX * scale + stemOffset
            val t = ((px - firstBaseX) / dxSpan).coerceIn(0f, 1f)
            val lineY = y1 + (y2 - y1) * t
            val tipScaled = p.tipTargetY * scale
            if (stemUp) {
                val needed = tipScaled - lineY
                if (needed < extraShift) extraShift = needed
            } else {
                val needed = tipScaled - lineY
                if (needed > extraShift) extraShift = needed
            }
        }
        y1 += extraShift
        y2 += extraShift

        run.posts.forEach { p ->
            val px = p.baseX * scale + stemOffset
            val t = ((px - firstBaseX) / dxSpan).coerceIn(0f, 1f)
            val beamY = y1 + (y2 - y1) * t
            drawLine(
                color = MusicInk,
                start = Offset(px, p.startY * scale),
                end = Offset(px, beamY),
                strokeWidth = (1.15f * scale).coerceAtLeast(0.85f)
            )
        }

        drawLine(
            color = MusicInk,
            start = Offset(firstBaseX, y1),
            end = Offset(lastBaseX, y2),
            strokeWidth = (3.6f * scale).coerceAtLeast(2.2f),
            cap = StrokeCap.Butt
        )

        val shift2 = if (stemUp) 5.4f * scale else -5.4f * scale
        for (i in run.posts.indices) {
            val p = run.posts[i]
            if (p.beamCount >= 2) {
                val px = p.baseX * scale + stemOffset
                val nextHas2 = i + 1 < run.posts.size && run.posts[i + 1].beamCount >= 2
                val prevHas2 = i - 1 >= 0 && run.posts[i - 1].beamCount >= 2
                if (nextHas2) {
                    val np = run.posts[i + 1]
                    val npx = np.baseX * scale + stemOffset
                    val tA = ((px - firstBaseX) / dxSpan).coerceIn(0f, 1f)
                    val tB = ((npx - firstBaseX) / dxSpan).coerceIn(0f, 1f)
                    drawLine(
                        color = MusicInk,
                        start = Offset(px, y1 + (y2 - y1) * tA + shift2),
                        end = Offset(npx, y1 + (y2 - y1) * tB + shift2),
                        strokeWidth = (3.2f * scale).coerceAtLeast(1.8f),
                        cap = StrokeCap.Butt
                    )
                } else if (!prevHas2) {
                    val stubDir = if (i == run.posts.lastIndex) -1f else 1f
                    val endX = px + 6.5f * scale * stubDir
                    val tA = ((px - firstBaseX) / dxSpan).coerceIn(0f, 1f)
                    val tB = ((endX - firstBaseX) / dxSpan)
                    drawLine(
                        color = MusicInk,
                        start = Offset(px, y1 + (y2 - y1) * tA + shift2),
                        end = Offset(endX, y1 + (y2 - y1) * tB + shift2),
                        strokeWidth = (3.2f * scale).coerceAtLeast(1.8f),
                        cap = StrokeCap.Butt
                    )
                }
            }
        }
    }

    val drawnChordStems = mutableSetOf<Pair<Hand, Int>>()
    measure.noteLayouts.forEach { nl ->
        val note = nl.note
        val baseX = nl.x * scale
        val shiftSign = shiftMults[note.id] ?: 0f
        val nx = baseX + shiftSign * (headBlackW - 1.1f * scale)
        val ny = nl.y * scale
        val isSelected = note.id == selectedNoteId

        if (note.isRest) {
            drawRestSmufl(
                musicPaint = musicPaint,
                type = note.noteType,
                x = baseX,
                staffTop = if (note.hand == Hand.RIGHT) trebleTop else bassTop,
                step = step,
                inkArgb = inkArgb
            )
            return@forEach
        }

        val staffTop = if (note.hand == Hand.RIGHT) trebleTop else bassTop
        val staffBottom = staffTop + 8f * step

        val ledgerHalfW = headHalfW + 2.6f * scale
        if (ny < staffTop - step * 0.9f) {
            var ly = staffTop - 2f * step
            while (ly >= ny - step * 0.4f) {
                drawLine(
                    color = MusicInk,
                    start = Offset(nx - ledgerHalfW, ly),
                    end = Offset(nx + ledgerHalfW, ly),
                    strokeWidth = (1.1f * scale).coerceAtLeast(0.8f)
                )
                ly -= 2f * step
            }
        } else if (ny > staffBottom + step * 0.9f) {
            var ly = staffBottom + 2f * step
            while (ly <= ny + step * 0.4f) {
                drawLine(
                    color = MusicInk,
                    start = Offset(nx - ledgerHalfW, ly),
                    end = Offset(nx + ledgerHalfW, ly),
                    strokeWidth = (1.1f * scale).coerceAtLeast(0.8f)
                )
                ly += 2f * step
            }
        }

        if (isSelected) {
            drawCircle(
                color = AccentCobalt,
                radius = 8.5f * scale,
                center = Offset(nx, ny),
                style = Stroke(width = (1.6f * scale).coerceAtLeast(1f))
            )
        }

        val accGlyph = SmuflGlyphs.accidental(note.accidental)
        if (accGlyph != null) {
            drawIntoCanvas { canvas ->
                musicPaint.color = inkArgb
                musicPaint.textSize = emPx
                musicPaint.textAlign = Paint.Align.RIGHT
                canvas.nativeCanvas.drawText(accGlyph, nx - headHalfW - 2.5f * scale, ny, musicPaint)
                musicPaint.textAlign = Paint.Align.LEFT
            }
        }

        val headGlyph = when (note.noteType) {
            NoteType.WHOLE -> SmuflGlyphs.NOTEHEAD_WHOLE
            NoteType.HALF -> SmuflGlyphs.NOTEHEAD_HALF
            else -> SmuflGlyphs.NOTEHEAD_BLACK
        }
        musicPaint.textSize = emPx
        val thisHeadW = musicPaint.measureText(headGlyph).coerceAtLeast(headBlackW)
        val thisHalfW = thisHeadW * 0.5f

        drawIntoCanvas { canvas ->
            musicPaint.color = inkArgb
            musicPaint.textAlign = Paint.Align.LEFT
            canvas.nativeCanvas.drawText(headGlyph, nx - thisHalfW, ny, musicPaint)
        }

        if (note.dotted) {
            val dotShiftY = if (abs((ny - staffTop) / step) % 2f < 0.45f) -0.45f * step else 0f
            drawCircle(
                color = MusicInk,
                radius = (1.55f * scale).coerceAtLeast(1.1f),
                center = Offset(nx + thisHalfW + 3.2f * scale, ny + dotShiftY)
            )
        }

        val beatBucket = (note.startBeatInMeasure * 48.0).roundToInt()
        if (note.noteType != NoteType.WHOLE && note.id !in beamedIds && drawnChordStems.add(note.hand to beatBucket)) {
            val chordNotes = measure.noteLayouts.filter {
                !it.note.isRest && it.note.hand == note.hand && (it.note.startBeatInMeasure * 48.0).roundToInt() == beatBucket
            }
            val topY = chordNotes.minOf { it.y * scale }
            val botY = chordNotes.maxOf { it.y * scale }
            val stemUp = nl.stemUp
            val stemX = baseX + if (stemUp) headHalfW - 0.5f * scale else -(headHalfW - 0.5f * scale)
            val stemStartY = if (stemUp) botY else topY
            val stemLen = 22.5f * scale
            val stemEndY = (if (stemUp) topY else botY) + if (stemUp) -stemLen else stemLen

            drawLine(
                color = MusicInk,
                start = Offset(stemX, stemStartY),
                end = Offset(stemX, stemEndY),
                strokeWidth = (1.15f * scale).coerceAtLeast(0.85f)
            )

            val flagGlyph = when (note.noteType) {
                NoteType.EIGHTH -> if (stemUp) SmuflGlyphs.FLAG_8_UP else SmuflGlyphs.FLAG_8_DOWN
                NoteType.SIXTEENTH -> if (stemUp) SmuflGlyphs.FLAG_16_UP else SmuflGlyphs.FLAG_16_DOWN
                else -> null
            }
            if (flagGlyph != null) {
                drawIntoCanvas { canvas ->
                    musicPaint.color = inkArgb
                    musicPaint.textSize = emPx
                    musicPaint.textAlign = Paint.Align.LEFT
                    canvas.nativeCanvas.drawText(flagGlyph, stemX - 0.45f * scale, stemEndY, musicPaint)
                }
            }
        }

        if (showFingerings) {
            val finger = note.finger ?: fingerMap[note.id]
            if (finger != null) {
                val fy = if (note.hand == Hand.RIGHT) ny - 11f * scale else ny + 14f * scale
                drawIntoCanvas { canvas ->
                    textPaint.typeface = playfairItalic
                    textPaint.color = if (note.hand == Hand.RIGHT) rhGoldArgb else lhBlueArgb
                    textPaint.textSize = 9.5f * scale
                    textPaint.textAlign = Paint.Align.CENTER
                    canvas.nativeCanvas.drawText("$finger", nx, fy, textPaint)
                }
            }
        }
    }
}

private fun DrawScope.drawRestSmufl(
    musicPaint: Paint,
    type: NoteType,
    x: Float,
    staffTop: Float,
    step: Float,
    inkArgb: Int
) {
    val glyph = when (type) {
        NoteType.WHOLE -> SmuflGlyphs.REST_WHOLE
        NoteType.HALF -> SmuflGlyphs.REST_HALF
        NoteType.QUARTER -> SmuflGlyphs.REST_QUARTER
        NoteType.EIGHTH -> SmuflGlyphs.REST_8
        NoteType.SIXTEENTH -> SmuflGlyphs.REST_16
    }
    val refY = when (type) {
        NoteType.WHOLE -> staffTop + 2f * step
        NoteType.HALF, NoteType.QUARTER, NoteType.EIGHTH, NoteType.SIXTEENTH -> staffTop + 4f * step
    }
    val gw = musicPaint.measureText(glyph)
    drawIntoCanvas { canvas ->
        musicPaint.color = inkArgb
        musicPaint.textAlign = Paint.Align.LEFT
        canvas.nativeCanvas.drawText(glyph, x - gw * 0.5f, refY, musicPaint)
    }
}

private fun DrawScope.drawPrecomputedTies(ties: List<PrecomputedTieArc>, scale: Float) {
    ties.forEach { tie ->
        val x1 = tie.x1 * scale
        val x2 = tie.x2 * scale
        val baseY = tie.baseY * scale
        val midX = (x1 + x2) * 0.5f
        val outerApex = baseY + tie.dir * (8.5f * scale)
        val innerApex = baseY + tie.dir * (6.2f * scale)
        val crescent = Path().apply {
            moveTo(x1, baseY)
            quadraticBezierTo(midX, outerApex, x2, baseY)
            quadraticBezierTo(midX, innerApex, x1, baseY)
            close()
        }
        drawPath(crescent, color = MusicInk)
    }
}

private fun DrawScope.drawStaticMeasurePedalMarksSmufl(
    musicPaint: Paint,
    textPaint: Paint,
    playfairBoldItalic: Typeface,
    measure: MeasureLayout,
    scale: Float,
    step: Float,
    inkArgb: Int
) {
    val basePedY = measure.systemBottomY * scale + 24f * scale
    measure.pedalMarks.forEach { pm ->
        val px = pm.x * scale
        val rowY = when (pm.pedalType) {
            PedalType.SUSTAIN -> basePedY
            PedalType.SOSTENUTO -> basePedY + 13f * scale
            PedalType.UNA_CORDA -> basePedY + 25f * scale
        }

        val markColor = when (pm.pedalType) {
            PedalType.SUSTAIN -> MusicInk
            PedalType.SOSTENUTO -> AccentCobalt
            PedalType.UNA_CORDA -> MusicInkSubtle
        }
        val markArgb = if (pm.pedalType != PedalType.SUSTAIN) markColor.toArgb() else inkArgb

        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            if (pm.pedalType == PedalType.SUSTAIN) {
                musicPaint.color = markArgb
                musicPaint.textSize = 6.2f * step
                musicPaint.textAlign = Paint.Align.LEFT
                val glyph = if (pm.isDown) SmuflGlyphs.PEDAL_MARK else SmuflGlyphs.PEDAL_STAR
                nc.drawText(glyph, px - 5f * scale, rowY, musicPaint)
            } else {
                textPaint.typeface = playfairBoldItalic
                textPaint.color = markArgb
                textPaint.textSize = if (pm.pedalType == PedalType.UNA_CORDA) 10.5f * scale else 11.5f * scale
                textPaint.textAlign = Paint.Align.LEFT
                val label = if (pm.isDown) pm.pedalType.startMark else pm.pedalType.stopMark
                nc.drawText(label, px - 4f * scale, rowY, textPaint)
            }
        }

        if (pm.isDown && pm.endX != null && pm.endX * scale > px + 22f * scale) {
            val endPx = pm.endX * scale - 4f * scale
            val lineY = rowY - 2f * scale
            val lineStart = px + if (pm.pedalType == PedalType.UNA_CORDA) 42f * scale else 20f * scale
            if (endPx > lineStart + 6f * scale) {
                drawLine(
                    color = markColor.copy(alpha = 0.42f),
                    start = Offset(lineStart, lineY),
                    end = Offset(endPx, lineY),
                    strokeWidth = (1.0f * scale).coerceAtLeast(0.75f)
                )
            }
        }
    }
}
