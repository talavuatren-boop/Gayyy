package com.example.music.pdf

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.music.model.*
import com.example.ui.notation.NotationLayoutEngine
import com.example.ui.notation.SmuflGlyphs
import com.example.ui.notation.buildPageEngravingCache
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

object ScorePdfExporter {

    fun exportToPdfBytes(score: ScoreDocument, context: Context? = null): ByteArray {
        val plan = NotationLayoutEngine.layout(score, measuresPerSystem = 4)
        val pdf = PdfDocument()

        val bravura = context?.let {
            runCatching { ResourcesCompat.getFont(it, R.font.bravura) }.getOrNull()
        } ?: Typeface.SERIF
        val playfair = context?.let {
            runCatching { ResourcesCompat.getFont(it, R.font.playfair_display) }.getOrNull()
        } ?: Typeface.SERIF
        val playfairItalic = Typeface.create(playfair, Typeface.ITALIC)
        val playfairBoldItalic = Typeface.create(playfair, Typeface.BOLD_ITALIC)

        val inkColor = Color.rgb(14, 16, 21)
        val subtleColor = Color.rgb(84, 91, 107)

        val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColor
            style = Paint.Style.FILL
        }
        val musicPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColor
            typeface = bravura
            textAlign = Paint.Align.LEFT
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColor
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColor
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.BUTT
            strokeJoin = Paint.Join.MITER
        }
        val subtlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = subtleColor
            style = Paint.Style.FILL
        }

        val pageWidth = NotationLayoutEngine.PAGE_WIDTH.toInt()
        val pageHeight = NotationLayoutEngine.PAGE_HEIGHT.toInt()
        val step = NotationLayoutEngine.STAFF_STEP
        val emPx = 8f * step

        if (plan.pages.isEmpty()) {
            val info = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 1).create()
            val pdfPage = pdf.startPage(info)
            val canvas = pdfPage.canvas
            canvas.drawColor(Color.WHITE)
            val titlePaint = Paint(inkPaint).apply {
                textSize = 35f
                typeface = playfair
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(score.title.ifBlank { "Untitled Score" }, pageWidth / 2f, 96f, titlePaint)
            pdf.finishPage(pdfPage)
        }

        plan.pages.forEachIndexed { idx, page ->
            val info = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, idx + 1).create()
            val pdfPage = pdf.startPage(info)
            val canvas = pdfPage.canvas
            canvas.drawColor(Color.WHITE)

            val pageCache = buildPageEngravingCache(page)

            if (page.showHeader) {
                val titlePaint = Paint(inkPaint).apply {
                    textSize = 35f
                    typeface = playfair
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText(score.title.ifBlank { "Untitled Score" }, pageWidth / 2f, 76f, titlePaint)

                val compPaint = Paint(subtlePaint).apply {
                    textSize = 15.5f
                    typeface = playfair
                    textAlign = Paint.Align.RIGHT
                }
                canvas.drawText(score.composer, pageWidth - 52f, 118f, compPaint)

                musicPaint.textSize = 20f
                canvas.drawText(SmuflGlyphs.METRONOME_QUARTER, 88f, 166f, musicPaint)
                val qW = musicPaint.measureText(SmuflGlyphs.METRONOME_QUARTER)
                val metaPaint = Paint(inkPaint).apply {
                    textSize = 14f
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    textAlign = Paint.Align.LEFT
                }
                canvas.drawText(" = ${score.tempoBpm}", 88f + qW + 2f, 166f, metaPaint)
            }

            if (plan.pages.size > 1) {
                val footerPaint = Paint(subtlePaint).apply {
                    textSize = 13f
                    typeface = playfair
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("${idx + 1}", pageWidth / 2f, pageHeight - 26f, footerPaint)
            }

            pageCache.systems.forEach { (_, sysMeasures) ->
                val firstM = sysMeasures.first()
                val lastM = sysMeasures.last()
                val sysLeft = firstM.leftX
                val sysRight = lastM.rightX
                val trebleTop = firstM.trebleTopY
                val bassTop = firstM.bassTopY
                val sysBottom = firstM.systemBottomY

                strokePaint.strokeWidth = 1.5f
                canvas.drawLine(sysLeft, trebleTop, sysLeft, sysBottom, strokePaint)

                val sysH = (sysBottom - trebleTop).coerceAtLeast(10f)
                val yScale = sysH / emPx
                val xScale = (yScale * 0.44f).coerceIn(0.95f, 2.2f)
                musicPaint.textSize = emPx
                val bw = musicPaint.measureText(SmuflGlyphs.BRACE) * xScale
                canvas.save()
                canvas.translate(sysLeft - 2.5f - bw, sysBottom)
                canvas.scale(xScale, yScale)
                canvas.drawText(SmuflGlyphs.BRACE, 0f, 0f, musicPaint)
                canvas.restore()

                strokePaint.strokeWidth = 0.95f
                for (lineIdx in 0..4) {
                    val ty = trebleTop + lineIdx * 2f * step
                    canvas.drawLine(sysLeft, ty, sysRight, ty, strokePaint)
                    val by = bassTop + lineIdx * 2f * step
                    canvas.drawLine(sysLeft, by, sysRight, by, strokePaint)
                }

                sysMeasures.forEachIndexed { posInSys, m ->
                    val mLeft = m.leftX
                    val mRight = m.rightX
                    val isLast = m.measureIndex == score.measures.lastIndex

                    if (posInSys == 0 && m.measureNumber > 1) {
                        val mNumPaint = Paint(subtlePaint).apply {
                            textSize = 11f
                            typeface = Typeface.SANS_SERIF
                        }
                        canvas.drawText("${m.measureNumber}", mLeft + 2f, trebleTop - 9f, mNumPaint)
                    }

                    if (isLast) {
                        strokePaint.strokeWidth = 1.1f
                        canvas.drawLine(mRight - 4.5f, trebleTop, mRight - 4.5f, sysBottom, strokePaint)
                        strokePaint.strokeWidth = 3.4f
                        canvas.drawLine(mRight, trebleTop, mRight, sysBottom, strokePaint)
                    } else {
                        strokePaint.strokeWidth = 1.05f
                        canvas.drawLine(mRight, trebleTop, mRight, sysBottom, strokePaint)
                    }

                    var xOffset = mLeft + 7f
                    musicPaint.textSize = emPx
                    if (m.showClefAndKey) {
                        canvas.drawText(SmuflGlyphs.G_CLEF, xOffset, trebleTop + 6f * step, musicPaint)
                        canvas.drawText(SmuflGlyphs.F_CLEF, xOffset + 1f, bassTop + 2f * step, musicPaint)
                        xOffset += 29f
                    }

                    if (m.showClefAndKey || score.measures.getOrNull(m.measureIndex)?.keySignature != null) {
                        val count = abs(m.keySignature.fifths).coerceAtMost(7)
                        val glyph = if (m.keySignature.fifths > 0) SmuflGlyphs.SHARP else SmuflGlyphs.FLAT
                        val trebleSharpSteps = listOf(0, 3, -1, 2, 5, 1, 4)
                        val bassSharpSteps = listOf(2, 5, 1, 4, 7, 3, 6)
                        val trebleFlatSteps = listOf(4, 1, 5, 2, 6, 3, 7)
                        val bassFlatSteps = listOf(6, 3, 7, 4, 8, 5, 9)
                        val ts = if (m.keySignature.fifths > 0) trebleSharpSteps else trebleFlatSteps
                        val bs = if (m.keySignature.fifths > 0) bassSharpSteps else bassFlatSteps
                        for (k in 0 until count) {
                            canvas.drawText(glyph, xOffset + k * 8.2f, trebleTop + ts[k] * step, musicPaint)
                            canvas.drawText(glyph, xOffset + k * 8.2f, bassTop + bs[k] * step, musicPaint)
                        }
                        if (count > 0) xOffset += count * 8.2f + 5f
                    }

                    if (m.showTimeSignature) {
                        val num = SmuflGlyphs.timeSigDigits(m.timeSignature.beats)
                        val den = SmuflGlyphs.timeSigDigits(m.timeSignature.beatType)
                        listOf(trebleTop, bassTop).forEach { top ->
                            canvas.drawText(num, xOffset + 2f, top + 2f * step, musicPaint)
                            canvas.drawText(den, xOffset + 2f, top + 6f * step, musicPaint)
                        }
                    }

                    val headBlackW = musicPaint.measureText(SmuflGlyphs.NOTEHEAD_BLACK).coerceAtLeast(6f)
                    val headHalfW = headBlackW * 0.5f

                    val engraving = pageCache.measureEngravings[m.measureIndex]
                    val shiftMults = engraving?.chordShiftMultipliers ?: emptyMap()
                    val beamedIds = engraving?.beamedIds ?: emptySet()
                    val beamRuns = engraving?.beamRuns ?: emptyList()

                    // 1. Precomputed beam runs & stems (single/double/triple beams + broken beamlets)
                    beamRuns.forEach { run ->
                        val stemUp = run.stemUp
                        val stemOffset = if (stemUp) headHalfW - 0.5f else -(headHalfW - 0.5f)
                        val firstBaseX = run.posts.first().baseX + stemOffset
                        val lastBaseX = run.posts.last().baseX + stemOffset
                        var y1 = run.posts.first().tipTargetY
                        var y2 = run.posts.last().tipTargetY
                        val maxSlant = 8.5f
                        y2 = y1 + (y2 - y1).coerceIn(-maxSlant, maxSlant)

                        val dxSpan = (lastBaseX - firstBaseX).coerceAtLeast(1f)
                        var extraShift = 0f
                        run.posts.forEach { p ->
                            val px = p.baseX + stemOffset
                            val t = ((px - firstBaseX) / dxSpan).coerceIn(0f, 1f)
                            val lineY = y1 + (y2 - y1) * t
                            val needed = p.tipTargetY - lineY
                            if (stemUp && needed < extraShift) extraShift = needed
                            if (!stemUp && needed > extraShift) extraShift = needed
                        }
                        y1 += extraShift
                        y2 += extraShift

                        strokePaint.strokeWidth = 1.15f
                        run.posts.forEach { p ->
                            val px = p.baseX + stemOffset
                            val t = ((px - firstBaseX) / dxSpan).coerceIn(0f, 1f)
                            val beamY = y1 + (y2 - y1) * t
                            canvas.drawLine(px, p.startY, px, beamY, strokePaint)
                        }

                        beamPaint.strokeWidth = 3.6f
                        canvas.drawLine(firstBaseX, y1, lastBaseX, y2, beamPaint)

                        val beamStep = if (stemUp) 5.0f else -5.0f
                        beamPaint.strokeWidth = 2.8f
                        for (beamLevel in 2..3) {
                            val levelShift = beamStep * (beamLevel - 1)
                            for (i in run.posts.indices) {
                                val p = run.posts[i]
                                if (p.beamCount >= beamLevel) {
                                    val px = p.baseX + stemOffset
                                    val nextHas = i + 1 < run.posts.size && run.posts[i + 1].beamCount >= beamLevel
                                    val prevHas = i - 1 >= 0 && run.posts[i - 1].beamCount >= beamLevel
                                    if (nextHas) {
                                        val np = run.posts[i + 1]
                                        val npx = np.baseX + stemOffset
                                        val tA = ((px - firstBaseX) / dxSpan).coerceIn(0f, 1f)
                                        val tB = ((npx - firstBaseX) / dxSpan).coerceIn(0f, 1f)
                                        canvas.drawLine(
                                            px, y1 + (y2 - y1) * tA + levelShift,
                                            npx, y1 + (y2 - y1) * tB + levelShift,
                                            beamPaint
                                        )
                                    } else if (!prevHas) {
                                        val stubDir = if (i == run.posts.lastIndex) -1f else 1f
                                        val endX = px + 6.5f * stubDir
                                        val tA = ((px - firstBaseX) / dxSpan).coerceIn(0f, 1f)
                                        val tB = (endX - firstBaseX) / dxSpan
                                        canvas.drawLine(
                                            px, y1 + (y2 - y1) * tA + levelShift,
                                            endX, y1 + (y2 - y1) * tB + levelShift,
                                            beamPaint
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 2. Noteheads, rests, accidentals, ledger lines, shared chord stems & flags, fingerings
                    val drawnChordStems = mutableSetOf<Triple<Hand, Int, Int>>()
                    val fingerPaint = Paint(inkPaint).apply {
                        typeface = playfairItalic
                        textSize = 9.5f
                        textAlign = Paint.Align.CENTER
                    }
                    m.noteLayouts.forEach { nl ->
                        val note = nl.note
                        val baseX = nl.x
                        val shiftSign = shiftMults[note.id] ?: 0f
                        val nx = baseX + shiftSign * (headBlackW - 1.1f)
                        val ny = nl.y
                        val staffTop = if (note.hand == Hand.RIGHT) trebleTop else bassTop
                        val staffBottom = staffTop + 8f * step

                        if (note.isRest) {
                            val rGlyph = when (note.noteType) {
                                NoteType.WHOLE -> SmuflGlyphs.REST_WHOLE
                                NoteType.HALF -> SmuflGlyphs.REST_HALF
                                NoteType.QUARTER -> SmuflGlyphs.REST_QUARTER
                                NoteType.EIGHTH -> SmuflGlyphs.REST_8
                                NoteType.SIXTEENTH -> SmuflGlyphs.REST_16
                                NoteType.THIRTY_SECOND -> SmuflGlyphs.REST_32
                            }
                            val ry = if (note.noteType == NoteType.WHOLE) staffTop + 2f * step else staffTop + 4f * step
                            val rw = musicPaint.measureText(rGlyph)
                            canvas.drawText(rGlyph, baseX - rw * 0.5f, ry, musicPaint)
                            return@forEach
                        }

                        strokePaint.strokeWidth = 1.1f
                        if (ny < staffTop - step * 0.9f) {
                            var ly = staffTop - 2f * step
                            while (ly >= ny - step * 0.4f) {
                                canvas.drawLine(nx - headHalfW - 2.6f, ly, nx + headHalfW + 2.6f, ly, strokePaint)
                                ly -= 2f * step
                            }
                        } else if (ny > staffBottom + step * 0.9f) {
                            var ly = staffBottom + 2f * step
                            while (ly <= ny + step * 0.4f) {
                                canvas.drawLine(nx - headHalfW - 2.6f, ly, nx + headHalfW + 2.6f, ly, strokePaint)
                                ly += 2f * step
                            }
                        }

                        val accGlyph = SmuflGlyphs.accidental(note.accidental)
                        if (accGlyph != null) {
                            musicPaint.textAlign = Paint.Align.RIGHT
                            canvas.drawText(accGlyph, nx - headHalfW - 2.5f, ny, musicPaint)
                            musicPaint.textAlign = Paint.Align.LEFT
                        }

                        val headGlyph = when (note.noteType) {
                            NoteType.WHOLE -> SmuflGlyphs.NOTEHEAD_WHOLE
                            NoteType.HALF -> SmuflGlyphs.NOTEHEAD_HALF
                            else -> SmuflGlyphs.NOTEHEAD_BLACK
                        }
                        val hw = musicPaint.measureText(headGlyph).coerceAtLeast(headBlackW) * 0.5f
                        canvas.drawText(headGlyph, nx - hw, ny, musicPaint)

                        if (note.dotted) {
                            val dotShiftY = if (abs((ny - staffTop) / step) % 2f < 0.45f) -0.45f * step else 0f
                            canvas.drawCircle(nx + hw + 3.2f, ny + dotShiftY, 1.55f, inkPaint)
                        }

                        val beatBucket = (note.startBeatInMeasure * 48.0).roundToInt()
                        if (note.noteType != NoteType.WHOLE &&
                            note.id !in beamedIds &&
                            drawnChordStems.add(Triple(note.hand, note.voice, beatBucket))
                        ) {
                            val chordNotes = m.noteLayouts.filter {
                                !it.note.isRest && it.note.hand == note.hand && it.note.voice == note.voice &&
                                    (it.note.startBeatInMeasure * 48.0).roundToInt() == beatBucket
                            }
                            val topY = chordNotes.minOf { it.y }
                            val botY = chordNotes.maxOf { it.y }
                            val stemUp = nl.stemUp
                            val stemX = baseX + if (stemUp) headHalfW - 0.5f else -(headHalfW - 0.5f)
                            val stemStartY = if (stemUp) botY else topY
                            val stemEndY = (if (stemUp) topY else botY) + if (stemUp) -22.5f else 22.5f
                            strokePaint.strokeWidth = 1.15f
                            canvas.drawLine(stemX, stemStartY, stemX, stemEndY, strokePaint)

                            val flagGlyph = when (note.noteType) {
                                NoteType.EIGHTH -> if (stemUp) SmuflGlyphs.FLAG_8_UP else SmuflGlyphs.FLAG_8_DOWN
                                NoteType.SIXTEENTH -> if (stemUp) SmuflGlyphs.FLAG_16_UP else SmuflGlyphs.FLAG_16_DOWN
                                NoteType.THIRTY_SECOND -> if (stemUp) SmuflGlyphs.FLAG_32_UP else SmuflGlyphs.FLAG_32_DOWN
                                else -> null
                            }
                            if (flagGlyph != null) {
                                canvas.drawText(flagGlyph, stemX - 0.45f, stemEndY, musicPaint)
                            }
                        }

                        val explicitFinger = note.finger
                        if (explicitFinger != null) {
                            val fy = if (note.hand == Hand.RIGHT) ny - 11f else ny + 14f
                            canvas.drawText("$explicitFinger", nx, fy, fingerPaint)
                        }
                    }

                    // 3. Pedal marks matching GrandStaffCanvas spacing
                    if (m.pedalMarks.isNotEmpty()) {
                        val pedPaint = Paint(inkPaint).apply {
                            textSize = 11.5f
                            typeface = playfairBoldItalic
                        }
                        m.pedalMarks.forEach { pm ->
                            val rowOffset = when (pm.pedalType) {
                                PedalType.SUSTAIN -> 0f
                                PedalType.SOSTENUTO -> 13f
                                PedalType.UNA_CORDA -> 25f
                            }
                            val y = sysBottom + 24f + rowOffset
                            if (pm.pedalType == PedalType.SUSTAIN) {
                                musicPaint.textSize = 6.2f * step
                                canvas.drawText(
                                    if (pm.isDown) SmuflGlyphs.PEDAL_MARK else SmuflGlyphs.PEDAL_STAR,
                                    pm.x - 5f,
                                    y,
                                    musicPaint
                                )
                            } else {
                                pedPaint.textSize = if (pm.pedalType == PedalType.UNA_CORDA) 10.5f else 11.5f
                                val text = if (pm.isDown) pm.pedalType.startMark else pm.pedalType.stopMark
                                canvas.drawText(text, pm.x - 4f, y, pedPaint)
                            }
                            if (pm.isDown && pm.endX != null && pm.endX > pm.x + 22f) {
                                val lineStart = pm.x + if (pm.pedalType == PedalType.UNA_CORDA) 42f else 20f
                                val endPx = pm.endX - 4f
                                if (endPx > lineStart + 6f) {
                                    strokePaint.strokeWidth = 1.0f
                                    canvas.drawLine(lineStart, y - 2f, endPx, y - 2f, strokePaint)
                                }
                            }
                        }
                    }
                }
            }

            // 4. Crescent ties matching GrandStaffCanvas
            pageCache.ties.forEach { tie ->
                val midX = (tie.x1 + tie.x2) * 0.5f
                val outerApex = tie.baseY + tie.dir * 8.5f
                val innerApex = tie.baseY + tie.dir * 6.2f
                val crescent = Path().apply {
                    moveTo(tie.x1, tie.baseY)
                    quadTo(midX, outerApex, tie.x2, tie.baseY)
                    quadTo(midX, innerApex, tie.x1, tie.baseY)
                    close()
                }
                canvas.drawPath(crescent, inkPaint)
            }

            pdf.finishPage(pdfPage)
        }

        val out = ByteArrayOutputStream()
        pdf.writeTo(out)
        pdf.close()
        return out.toByteArray()
    }
}
