package com.example.ui.notation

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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.music.model.*
import com.example.ui.theme.*
import kotlin.math.abs
import kotlin.math.floor

@Composable
fun SheetMusicPageCanvas(
    score: ScoreDocument,
    page: PageLayout,
    totalPages: Int,
    cursorLocation: CursorLocation?,
    activeNoteIds: Set<String>,
    selectedNoteId: String?,
    selectedMeasureIndex: Int?,
    fingerMap: Map<String, Int>,
    showFingerings: Boolean,
    editMode: Boolean,
    onNoteOrMeasureTapped: (measureIndex: Int, note: ScoreNote?, beatInMeasure: Double) -> Unit,
    modifier: Modifier = Modifier
) {
    val textMeasurer = rememberTextMeasurer()

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(page.width / page.height)
            .shadow(12.dp, RoundedCornerShape(6.dp))
            .clip(RoundedCornerShape(6.dp))
            .background(MusicPaper)
            .border(1.dp, MusicPaperBorder, RoundedCornerShape(6.dp))
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(page, editMode) {
                    detectTapGestures { offset ->
                        val scaleX = page.width / size.width.toFloat()
                        val scaleY = page.height / size.height.toFloat()
                        val vx = offset.x * scaleX
                        val vy = offset.y * scaleY

                        // Find tapped measure
                        val tappedMeasure = page.measures.firstOrNull { m ->
                            vx in m.leftX..m.rightX && vy in (m.systemTopY - 30f)..(m.systemBottomY + 30f)
                        } ?: return@detectTapGestures

                        // Check nearest notehead within 20 virtual px
                        val nearestNote = tappedMeasure.noteLayouts.minByOrNull { nl ->
                            val dx = nl.x - vx
                            val dy = nl.y - vy
                            dx * dx + dy * dy
                        }?.takeIf { nl ->
                            val dx = nl.x - vx
                            val dy = nl.y - vy
                            (dx * dx + dy * dy) < 420f
                        }

                        val contentSpan = (tappedMeasure.rightX - tappedMeasure.contentStartX).coerceAtLeast(1f)
                        val rel = ((vx - tappedMeasure.contentStartX) / contentSpan).coerceIn(0f, 0.99f)
                        val tappedBeat = snapBeat(rel * tappedMeasure.durationBeats)

                        onNoteOrMeasureTapped(tappedMeasure.measureIndex, nearestNote?.note, tappedBeat)
                    }
                }
        ) {
            val scale = size.width / page.width
            val step = NotationLayoutEngine.STAFF_STEP * scale

            // Title & Composer Header on Page 0
            if (page.showHeader) {
                drawScoreHeader(
                    textMeasurer = textMeasurer,
                    score = score,
                    scale = scale,
                    pageWidthPx = size.width
                )
            }

            // Footer page number
            drawText(
                textMeasurer = textMeasurer,
                text = "Page ${page.pageIndex + 1} of $totalPages",
                style = TextStyle(
                    fontFamily = StudioSansFont,
                    fontSize = (11f * scale).sp.let { 11.sp },
                    color = MusicInkSubtle
                ),
                topLeft = Offset(size.width / 2f - 36f * scale, size.height - 34f * scale)
            )

            // Group measures by system to draw continuous 5-line staves + brace
            val systems = page.measures.groupBy { it.systemIndex }
            systems.forEach { (_, sysMeasures) ->
                val firstM = sysMeasures.first()
                val lastM = sysMeasures.last()
                val sysLeft = firstM.leftX * scale
                val sysRight = lastM.rightX * scale
                val trebleTop = firstM.trebleTopY * scale
                val bassTop = firstM.bassTopY * scale
                val sysBottom = firstM.systemBottomY * scale

                // Grand Staff Brace & Left Barline
                drawLine(
                    color = MusicInk,
                    start = Offset(sysLeft, trebleTop),
                    end = Offset(sysLeft, sysBottom),
                    strokeWidth = (2.2f * scale).coerceAtLeast(1.2f)
                )
                drawGrandBrace(sysLeft, trebleTop, sysBottom, scale)

                // 5 lines for Treble and 5 lines for Bass
                for (lineIdx in 0..4) {
                    val ty = trebleTop + lineIdx * 2f * step
                    drawLine(
                        color = MusicInk.copy(alpha = 0.85f),
                        start = Offset(sysLeft, ty),
                        end = Offset(sysRight, ty),
                        strokeWidth = (1.1f * scale).coerceAtLeast(0.8f)
                    )
                    val by = bassTop + lineIdx * 2f * step
                    drawLine(
                        color = MusicInk.copy(alpha = 0.85f),
                        start = Offset(sysLeft, by),
                        end = Offset(sysRight, by),
                        strokeWidth = (1.1f * scale).coerceAtLeast(0.8f)
                    )
                }

                // Draw each measure
                sysMeasures.forEachIndexed { idxInSys, m ->
                    val mLeft = m.leftX * scale
                    val mRight = m.rightX * scale
                    val isLastMeasureInScore = m.measureIndex == score.measures.lastIndex

                    // Selected measure highlight in Edit mode
                    if (editMode && selectedMeasureIndex == m.measureIndex) {
                        drawRoundRect(
                            color = MidnightPurple.copy(alpha = 0.08f),
                            topLeft = Offset(mLeft, trebleTop - 18f * scale),
                            size = Size(mRight - mLeft, sysBottom - trebleTop + 36f * scale),
                            cornerRadius = CornerRadius(6f * scale, 6f * scale)
                        )
                    }

                    // Measure number above system
                    drawText(
                        textMeasurer = textMeasurer,
                        text = "${m.measureNumber}",
                        style = TextStyle(
                            fontFamily = StudioMonoFont,
                            fontSize = 9.sp,
                            color = MusicInkSubtle
                        ),
                        topLeft = Offset(mLeft + 4f * scale, trebleTop - 20f * scale)
                    )

                    // Right barline (double barline on final measure)
                    if (isLastMeasureInScore) {
                        drawLine(
                            color = MusicInk,
                            start = Offset(mRight - 4.5f * scale, trebleTop),
                            end = Offset(mRight - 4.5f * scale, sysBottom),
                            strokeWidth = (1.2f * scale).coerceAtLeast(1f)
                        )
                        drawLine(
                            color = MusicInk,
                            start = Offset(mRight, trebleTop),
                            end = Offset(mRight, sysBottom),
                            strokeWidth = (3.4f * scale).coerceAtLeast(2f)
                        )
                    } else {
                        drawLine(
                            color = MusicInk.copy(alpha = 0.85f),
                            start = Offset(mRight, trebleTop),
                            end = Offset(mRight, sysBottom),
                            strokeWidth = (1.2f * scale).coerceAtLeast(1f)
                        )
                    }

                    var xOffset = mLeft + 10f * scale
                    if (m.showClefAndKey) {
                        drawTrebleClef(xOffset + 12f * scale, trebleTop, step, scale)
                        drawBassClef(xOffset + 10f * scale, bassTop, step, scale)
                        xOffset += 40f * scale
                    }

                    if (m.showClefAndKey || score.measures[m.measureIndex].keySignature != null) {
                        val keyWidth = drawKeySignature(
                            textMeasurer = textMeasurer,
                            fifths = m.keySignature.fifths,
                            startX = xOffset,
                            trebleTop = trebleTop,
                            bassTop = bassTop,
                            step = step,
                            scale = scale
                        )
                        xOffset += keyWidth
                    }

                    if (m.showTimeSignature) {
                        drawTimeSignature(
                            textMeasurer = textMeasurer,
                            time = m.timeSignature,
                            x = xOffset + 2f * scale,
                            trebleTop = trebleTop,
                            bassTop = bassTop,
                            step = step
                        )
                    }

                    // Draw Beamed Groups & Single Notes
                    drawMeasureNotes(
                        textMeasurer = textMeasurer,
                        measure = m,
                        scale = scale,
                        step = step,
                        activeNoteIds = activeNoteIds,
                        selectedNoteId = selectedNoteId,
                        fingerMap = fingerMap,
                        showFingerings = showFingerings
                    )
                }
            }

            // Draw Ties across noteheads
            drawTies(page, scale)

            // Draw Synchronized Vertical Playback Cursor
            if (cursorLocation != null && cursorLocation.pageIndex == page.pageIndex) {
                val cx = cursorLocation.x * scale
                val cyTop = cursorLocation.topY * scale
                val cyBottom = cursorLocation.bottomY * scale

                drawLine(
                    color = ChampagneGold.copy(alpha = 0.28f),
                    start = Offset(cx, cyTop),
                    end = Offset(cx, cyBottom),
                    strokeWidth = (10f * scale).coerceAtLeast(4f)
                )
                drawLine(
                    color = ChampagneGold,
                    start = Offset(cx, cyTop),
                    end = Offset(cx, cyBottom),
                    strokeWidth = (2.6f * scale).coerceAtLeast(1.8f)
                )
                // Diamond top cap
                val cap = Path().apply {
                    moveTo(cx, cyTop - 7f * scale)
                    lineTo(cx + 5f * scale, cyTop)
                    lineTo(cx, cyTop + 7f * scale)
                    lineTo(cx - 5f * scale, cyTop)
                    close()
                }
                drawPath(cap, color = ChampagneGold)
            }
        }
    }
}

private fun DrawScope.drawScoreHeader(
    textMeasurer: TextMeasurer,
    score: ScoreDocument,
    scale: Float,
    pageWidthPx: Float
) {
    val titleLayout = textMeasurer.measure(
        text = score.title,
        style = TextStyle(
            fontFamily = DisplaySerifFont,
            fontWeight = FontWeight.SemiBold,
            fontSize = 22.sp,
            color = MusicInk
        )
    )
    drawText(
        textLayoutResult = titleLayout,
        topLeft = Offset(((pageWidthPx - titleLayout.size.width) / 2f).coerceAtLeast(24f), 46f * scale)
    )

    val composerLayout = textMeasurer.measure(
        text = score.composer,
        style = TextStyle(
            fontFamily = StudioSansFont,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            color = MusicInkSubtle
        )
    )
    drawText(
        textLayoutResult = composerLayout,
        topLeft = Offset((pageWidthPx - composerLayout.size.width - 56f * scale).coerceAtLeast(24f), 110f * scale)
    )

    drawText(
        textMeasurer = textMeasurer,
        text = "♩ = ${score.tempoBpm}  ·  ${score.keySignature.displayName}",
        style = TextStyle(
            fontFamily = StudioMonoFont,
            fontSize = 10.sp,
            color = MusicInk
        ),
        topLeft = Offset(56f * scale, 114f * scale)
    )
}

private fun DrawScope.drawGrandBrace(x: Float, topY: Float, bottomY: Float, scale: Float) {
    val midY = (topY + bottomY) / 2f
    val curve = 13f * scale
    val path = Path().apply {
        moveTo(x - 3f * scale, topY)
        cubicTo(
            x - curve * 1.4f, topY + (midY - topY) * 0.25f,
            x + 2f * scale, midY - (midY - topY) * 0.22f,
            x - curve, midY
        )
        cubicTo(
            x + 2f * scale, midY + (bottomY - midY) * 0.22f,
            x - curve * 1.4f, bottomY - (bottomY - midY) * 0.25f,
            x - 3f * scale, bottomY
        )
    }
    drawPath(
        path = path,
        color = MusicInk,
        style = Stroke(width = (2.2f * scale).coerceAtLeast(1.4f), cap = StrokeCap.Round)
    )
}

private fun DrawScope.drawTrebleClef(cx: Float, staffTop: Float, step: Float, scale: Float) {
    val gLineY = staffTop + 6f * step // G4 line (2nd from bottom)
    val path = Path().apply {
        // Tail curl below staff
        moveTo(cx - 2f * scale, staffTop + 10.2f * step)
        cubicTo(
            cx + 4f * scale, staffTop + 11.4f * step,
            cx + 7f * scale, staffTop + 9f * step,
            cx + 4f * scale, staffTop + 5f * step
        )
        // Tall stem up above staff
        lineTo(cx + 1.5f * scale, staffTop - 2.6f * step)
        // Top loop
        cubicTo(
            cx + 6.5f * scale, staffTop - 1.2f * step,
            cx + 7f * scale, staffTop + 1.8f * step,
            cx - 2f * scale, staffTop + 4f * step
        )
        // Belly & spiral around G4 line
        cubicTo(
            cx - 8f * scale, staffTop + 5.8f * step,
            cx - 6f * scale, staffTop + 8.6f * step,
            cx + 2f * scale, staffTop + 8.2f * step
        )
        cubicTo(
            cx + 7.5f * scale, staffTop + 7.8f * step,
            cx + 7f * scale, gLineY - 1.5f * step,
            cx + 1.5f * scale, gLineY - 1.2f * step
        )
        cubicTo(
            cx - 2.2f * scale, gLineY - 0.8f * step,
            cx - 1.5f * scale, gLineY + 1.5f * step,
            cx + 1.5f * scale, gLineY + 1.2f * step
        )
    }
    drawPath(
        path = path,
        color = MusicInk,
        style = Stroke(width = (1.9f * scale).coerceAtLeast(1.3f), cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
    drawCircle(color = MusicInk, radius = 2.4f * scale, center = Offset(cx - 2f * scale, staffTop + 9.8f * step))
}

private fun DrawScope.drawBassClef(cx: Float, staffTop: Float, step: Float, scale: Float) {
    val fLineY = staffTop + 2f * step // F3 line (2nd from top)
    drawCircle(color = MusicInk, radius = 3.2f * scale, center = Offset(cx + 2f * scale, fLineY))
    val path = Path().apply {
        moveTo(cx + 2f * scale, fLineY)
        cubicTo(
            cx + 2f * scale, staffTop - 0.6f * step,
            cx + 13f * scale, staffTop - 0.5f * step,
            cx + 13.5f * scale, staffTop + 2.8f * step
        )
        cubicTo(
            cx + 14f * scale, staffTop + 5.6f * step,
            cx + 6f * scale, staffTop + 7.4f * step,
            cx, staffTop + 7.8f * step
        )
    }
    drawPath(
        path = path,
        color = MusicInk,
        style = Stroke(width = (2.1f * scale).coerceAtLeast(1.4f), cap = StrokeCap.Round)
    )
    // Two dots straddling F3 line
    drawCircle(color = MusicInk, radius = 1.8f * scale, center = Offset(cx + 17.5f * scale, staffTop + 1f * step))
    drawCircle(color = MusicInk, radius = 1.8f * scale, center = Offset(cx + 17.5f * scale, staffTop + 3f * step))
}

private fun DrawScope.drawKeySignature(
    textMeasurer: TextMeasurer,
    fifths: Int,
    startX: Float,
    trebleTop: Float,
    bassTop: Float,
    step: Float,
    scale: Float
): Float {
    if (fifths == 0) return 0f
    val count = abs(fifths).coerceAtMost(7)
    val isSharp = fifths > 0
    val symbol = if (isSharp) "♯" else "♭"
    // Diatonic offsets from top line (0 = top line, 1 = space below, etc.)
    val trebleSharpSteps = listOf(0, 3, -1, 2, 5, 1, 4) // F5, C5, G5, D5, A4, E5, B4
    val bassSharpSteps = listOf(2, 5, 1, 4, 7, 3, 6)   // F3, C3, G3, D3, A2, E3, B2
    val trebleFlatSteps = listOf(4, 1, 5, 2, 6, 3, 7)  // B4, E5, A4, D5, G4, C5, F4
    val bassFlatSteps = listOf(6, 3, 7, 4, 8, 5, 9)    // B2, E3, A2, D3, G2, C3, F2

    val tSteps = if (isSharp) trebleSharpSteps else trebleFlatSteps
    val bSteps = if (isSharp) bassSharpSteps else bassFlatSteps

    for (i in 0 until count) {
        val x = startX + i * 10f * scale
        drawText(
            textMeasurer = textMeasurer,
            text = symbol,
            style = TextStyle(fontSize = 13.sp, color = MusicInk, fontWeight = FontWeight.Bold),
            topLeft = Offset(x, trebleTop + tSteps[i] * step - 11f * scale)
        )
        drawText(
            textMeasurer = textMeasurer,
            text = symbol,
            style = TextStyle(fontSize = 13.sp, color = MusicInk, fontWeight = FontWeight.Bold),
            topLeft = Offset(x, bassTop + bSteps[i] * step - 11f * scale)
        )
    }
    return count * 10f * scale + 6f * scale
}

private fun DrawScope.drawTimeSignature(
    textMeasurer: TextMeasurer,
    time: TimeSignature,
    x: Float,
    trebleTop: Float,
    bassTop: Float,
    step: Float
) {
    val style = TextStyle(
        fontFamily = DisplaySerifFont,
        fontWeight = FontWeight.Bold,
        fontSize = 15.sp,
        color = MusicInk
    )
    listOf(trebleTop, bassTop).forEach { top ->
        drawText(textMeasurer = textMeasurer, text = "${time.beats}", topLeft = Offset(x, top - 2f), style = style)
        drawText(textMeasurer = textMeasurer, text = "${time.beatType}", topLeft = Offset(x, top + 3.4f * step), style = style)
    }
}

private fun DrawScope.drawMeasureNotes(
    textMeasurer: TextMeasurer,
    measure: MeasureLayout,
    scale: Float,
    step: Float,
    activeNoteIds: Set<String>,
    selectedNoteId: String?,
    fingerMap: Map<String, Int>,
    showFingerings: Boolean
) {
    val trebleTop = measure.trebleTopY * scale
    val bassTop = measure.bassTopY * scale

    // Group beamed 8th/16th notes per hand & beat
    val beamedIds = mutableSetOf<String>()
    listOf(Hand.RIGHT, Hand.LEFT).forEach { hand ->
        val handNotes = measure.noteLayouts
            .filter { it.note.hand == hand && !it.note.isRest && it.note.noteType.beamCount > 0 }
            .groupBy { (it.note.startBeatInMeasure * 16).toInt() }
            .values
            .map { it.first() } // chord anchor per beat
            .sortedBy { it.note.startBeatInMeasure }

        val beatGroups = handNotes.groupBy { floor(it.note.startBeatInMeasure).toInt() }
        beatGroups.values.forEach { grp ->
            if (grp.size >= 2) {
                val avgY = grp.map { it.y * scale }.average().toFloat()
                val staffMid = (if (hand == Hand.RIGHT) trebleTop else bassTop) + 4f * step
                val stemUp = avgY >= staffMid
                val stemLen = 28f * scale
                val firstX = grp.first().x * scale + if (stemUp) 5f * scale else -5f * scale
                val lastX = grp.last().x * scale + if (stemUp) 5f * scale else -5f * scale
                val firstTipY = (grp.first().y * scale) + if (stemUp) -stemLen else stemLen
                val lastTipY = (grp.last().y * scale) + if (stemUp) -stemLen else stemLen
                // Limit beam slant
                val clampedLastTipY = firstTipY + (lastTipY - firstTipY).coerceIn(-12f * scale, 12f * scale)

                grp.forEach { nl ->
                    beamedIds.add(nl.note.id)
                    // Also mark chord siblings at same beat as beamed
                    measure.noteLayouts
                        .filter { it.note.hand == hand && abs(it.note.startBeatInMeasure - nl.note.startBeatInMeasure) < 0.02 }
                        .forEach { beamedIds.add(it.note.id) }

                    val nx = nl.x * scale
                    val ny = nl.y * scale
                    val sx = nx + if (stemUp) 5f * scale else -5f * scale
                    val t = if (abs(lastX - firstX) > 1f) ((sx - firstX) / (lastX - firstX)).coerceIn(0f, 1f) else 0f
                    val beamY = firstTipY + (clampedLastTipY - firstTipY) * t
                    drawLine(
                        color = MusicInk,
                        start = Offset(sx, ny),
                        end = Offset(sx, beamY),
                        strokeWidth = (1.5f * scale).coerceAtLeast(1f)
                    )
                }

                // Primary beam
                drawLine(
                    color = MusicInk,
                    start = Offset(firstX, firstTipY),
                    end = Offset(lastX, clampedLastTipY),
                    strokeWidth = (4f * scale).coerceAtLeast(2.5f),
                    cap = StrokeCap.Butt
                )
                // Secondary 16th beam if any note is 16th
                if (grp.any { it.note.noteType == NoteType.SIXTEENTH }) {
                    val shift = if (stemUp) 6f * scale else -6f * scale
                    drawLine(
                        color = MusicInk,
                        start = Offset(firstX, firstTipY + shift),
                        end = Offset(lastX, clampedLastTipY + shift),
                        strokeWidth = (3.4f * scale).coerceAtLeast(2f),
                        cap = StrokeCap.Butt
                    )
                }
            }
        }
    }

    // Draw individual notes, chords, rests, ledger lines, accidentals, and active halos
    val drawnChordStems = mutableSetOf<Pair<Hand, Int>>()
    measure.noteLayouts.forEach { nl ->
        val note = nl.note
        val nx = nl.x * scale
        val ny = nl.y * scale
        val isActive = note.id in activeNoteIds
        val isSelected = note.id == selectedNoteId

        if (note.isRest) {
            drawRest(note.noteType, nx, if (note.hand == Hand.RIGHT) trebleTop else bassTop, step, scale, isActive)
            return@forEach
        }

        val staffTop = if (note.hand == Hand.RIGHT) trebleTop else bassTop
        val staffBottom = staffTop + 8f * step

        // Ledger lines above or below staff
        if (ny < staffTop - step * 0.9f) {
            var ly = staffTop - 2f * step
            while (ly >= ny - step * 0.5f) {
                drawLine(MusicInk, Offset(nx - 8f * scale, ly), Offset(nx + 8f * scale, ly), strokeWidth = (1.2f * scale).coerceAtLeast(0.9f))
                ly -= 2f * step
            }
        } else if (ny > staffBottom + step * 0.9f) {
            var ly = staffBottom + 2f * step
            while (ly <= ny + step * 0.5f) {
                drawLine(MusicInk, Offset(nx - 8f * scale, ly), Offset(nx + 8f * scale, ly), strokeWidth = (1.2f * scale).coerceAtLeast(0.9f))
                ly += 2f * step
            }
        }

        val activeColor = if (note.hand == Hand.RIGHT) RightHandGold else LeftHandPurple
        if (isActive) {
            drawCircle(
                color = activeColor.copy(alpha = 0.35f),
                radius = 12f * scale,
                center = Offset(nx, ny)
            )
        }
        if (isSelected) {
            drawCircle(
                color = MidnightPurple,
                radius = 10.5f * scale,
                center = Offset(nx, ny),
                style = Stroke(width = 2f * scale)
            )
        }

        // Accidental to left
        if (note.accidental != Accidental.NONE) {
            drawText(
                textMeasurer = textMeasurer,
                text = note.accidental.symbol,
                style = TextStyle(fontSize = 12.sp, color = if (isActive) activeColor else MusicInk, fontWeight = FontWeight.Bold),
                topLeft = Offset(nx - 14f * scale, ny - 10f * scale)
            )
        }

        // Notehead (hollow for Whole/Half, filled for Quarter/Eighth/16th)
        val noteColor = if (isActive) activeColor else MusicInk
        val isHollow = note.noteType == NoteType.WHOLE || note.noteType == NoteType.HALF
        val rx = 5.4f * scale
        val ry = 4.1f * scale
        if (isHollow) {
            drawOval(
                color = noteColor,
                topLeft = Offset(nx - rx, ny - ry),
                size = Size(rx * 2f, ry * 2f),
                style = Stroke(width = (2.1f * scale).coerceAtLeast(1.4f))
            )
        } else {
            drawOval(
                color = noteColor,
                topLeft = Offset(nx - rx, ny - ry),
                size = Size(rx * 2f, ry * 2f)
            )
        }

        // Augmentation dot
        if (note.dotted) {
            drawCircle(
                color = noteColor,
                radius = 2f * scale,
                center = Offset(nx + 9.5f * scale, ny - 1.5f * scale)
            )
        }

        // Stem + Flag (if not whole note and not already beamed)
        val beatBucket = (note.startBeatInMeasure * 16).toInt()
        if (note.noteType != NoteType.WHOLE && note.id !in beamedIds && drawnChordStems.add(note.hand to beatBucket)) {
            val chordNotes = measure.noteLayouts.filter {
                !it.note.isRest && it.note.hand == note.hand && (it.note.startBeatInMeasure * 16).toInt() == beatBucket
            }
            val topY = chordNotes.minOf { it.y * scale }
            val botY = chordNotes.maxOf { it.y * scale }
            val stemUp = nl.stemUp
            val stemX = nx + if (stemUp) rx - 0.8f else -(rx - 0.8f)
            val stemStartY = if (stemUp) botY else topY
            val stemEndY = (if (stemUp) topY else botY) + if (stemUp) -27f * scale else 27f * scale

            drawLine(
                color = noteColor,
                start = Offset(stemX, stemStartY),
                end = Offset(stemX, stemEndY),
                strokeWidth = (1.5f * scale).coerceAtLeast(1f)
            )
            // Single note flag
            if (note.noteType.beamCount > 0) {
                val dir = if (stemUp) 1f else -1f
                val flag = Path().apply {
                    moveTo(stemX, stemEndY)
                    cubicTo(
                        stemX + 8f * scale, stemEndY + 5f * scale * dir,
                        stemX + 10f * scale, stemEndY + 12f * scale * dir,
                        stemX + 4f * scale, stemEndY + 16f * scale * dir
                    )
                }
                drawPath(flag, color = noteColor, style = Stroke(width = (1.8f * scale).coerceAtLeast(1.2f), cap = StrokeCap.Round))
            }
        }

        // Ergonomic fingering number indicator (if enabled)
        if (showFingerings) {
            val finger = note.finger ?: fingerMap[note.id]
            if (finger != null) {
                val fy = if (note.hand == Hand.RIGHT) ny - 17f * scale else ny + 8f * scale
                drawText(
                    textMeasurer = textMeasurer,
                    text = "$finger",
                    style = TextStyle(
                        fontFamily = StudioMonoFont,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (note.hand == Hand.RIGHT) Color(0xFF8C6B23) else Color(0xFF4D3EB8)
                    ),
                    topLeft = Offset(nx - 3f * scale, fy)
                )
            }
        }
    }
}

private fun DrawScope.drawRest(
    type: NoteType,
    x: Float,
    staffTop: Float,
    step: Float,
    scale: Float,
    isActive: Boolean
) {
    val color = if (isActive) ChampagneGold else MusicInk
    when (type) {
        NoteType.WHOLE -> {
            drawRect(
                color = color,
                topLeft = Offset(x - 6f * scale, staffTop + 2f * step),
                size = Size(12f * scale, 4f * scale)
            )
        }
        NoteType.HALF -> {
            drawRect(
                color = color,
                topLeft = Offset(x - 6f * scale, staffTop + 4f * step - 4f * scale),
                size = Size(12f * scale, 4f * scale)
            )
        }
        NoteType.QUARTER -> {
            val cy = staffTop + 4f * step
            val path = Path().apply {
                moveTo(x - 2f * scale, cy - 10f * scale)
                lineTo(x + 3f * scale, cy - 3f * scale)
                lineTo(x - 3f * scale, cy + 2f * scale)
                lineTo(x + 3f * scale, cy + 8f * scale)
                cubicTo(x - 2f * scale, cy + 7f * scale, x - 4f * scale, cy + 12f * scale, x + 1f * scale, cy + 14f * scale)
            }
            drawPath(path, color = color, style = Stroke(width = (2.1f * scale).coerceAtLeast(1.3f), cap = StrokeCap.Round))
        }
        NoteType.EIGHTH, NoteType.SIXTEENTH -> {
            val cy = staffTop + 4f * step
            drawCircle(color = color, radius = 2.5f * scale, center = Offset(x - 2f * scale, cy - 4f * scale))
            drawLine(
                color = color,
                start = Offset(x + 3f * scale, cy - 6f * scale),
                end = Offset(x - 3f * scale, cy + 9f * scale),
                strokeWidth = (1.8f * scale).coerceAtLeast(1.1f)
            )
        }
    }
}

private fun DrawScope.drawTies(page: PageLayout, scale: Float) {
    val allNotes = page.measures.flatMap { it.noteLayouts }
    allNotes.forEachIndexed { idx, startNl ->
        if (startNl.note.tieStart && startNl.note.pitch != null) {
            val endNl = allNotes.drop(idx + 1).firstOrNull {
                it.note.tieStop &&
                    it.note.hand == startNl.note.hand &&
                    it.note.pitch?.midiNumber == startNl.note.pitch.midiNumber &&
                    it.measureIndex <= startNl.measureIndex + 1
            }
            if (endNl != null && endNl.measureIndex == startNl.measureIndex || (endNl != null && endNl.x > startNl.x)) {
                val x1 = startNl.x * scale + 4f * scale
                val x2 = endNl.x * scale - 4f * scale
                val y = startNl.y * scale + 7f * scale
                val path = Path().apply {
                    moveTo(x1, y)
                    quadraticBezierTo((x1 + x2) / 2f, y + 14f * scale, x2, y)
                }
                drawPath(path, color = MusicInk, style = Stroke(width = (1.5f * scale).coerceAtLeast(1f)))
            }
        }
    }
}
