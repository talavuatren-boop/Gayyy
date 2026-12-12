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
import java.io.ByteArrayOutputStream
import kotlin.math.abs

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

        val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(14, 16, 21)
            style = Paint.Style.FILL
        }
        val musicPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(14, 16, 21)
            typeface = bravura
            textAlign = Paint.Align.LEFT
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(14, 16, 21)
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val subtlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(84, 91, 107)
            style = Paint.Style.FILL
        }

        val pageWidth = NotationLayoutEngine.PAGE_WIDTH.toInt()
        val pageHeight = NotationLayoutEngine.PAGE_HEIGHT.toInt()
        val step = NotationLayoutEngine.STAFF_STEP
        val emPx = 8f * step

        plan.pages.forEachIndexed { idx, page ->
            val info = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, idx + 1).create()
            val pdfPage = pdf.startPage(info)
            val canvas = pdfPage.canvas
            canvas.drawColor(Color.WHITE)

            if (page.showHeader) {
                val titlePaint = Paint(inkPaint).apply {
                    textSize = 35f
                    typeface = playfair
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText(score.title, pageWidth / 2f, 76f, titlePaint)

                val compPaint = Paint(subtlePaint).apply {
                    textSize = 15.5f
                    typeface = playfair
                    textAlign = Paint.Align.RIGHT
                }
                canvas.drawText(score.composer, pageWidth - 52f, 118f, compPaint)

                musicPaint.textSize = 20f
                canvas.drawText("\uECA5", 88f, 166f, musicPaint)
                val qW = musicPaint.measureText("\uECA5")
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

            val systems = page.measures.groupBy { it.systemIndex }
            systems.forEach { (_, sysMeasures) ->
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
                val bw = musicPaint.measureText("\uE000") * xScale
                canvas.save()
                canvas.translate(sysLeft - 2.5f - bw, sysBottom)
                canvas.scale(xScale, yScale)
                canvas.drawText("\uE000", 0f, 0f, musicPaint)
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
                        canvas.drawText("\uE050", xOffset, trebleTop + 6f * step, musicPaint)
                        canvas.drawText("\uE062", xOffset + 1f, bassTop + 2f * step, musicPaint)
                        xOffset += 29f
                    }

                    if (m.showClefAndKey || score.measures.getOrNull(m.measureIndex)?.keySignature != null) {
                        val count = abs(m.keySignature.fifths).coerceAtMost(7)
                        val glyph = if (m.keySignature.fifths > 0) "\uE262" else "\uE260"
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
                        val num = m.timeSignature.beats.toString().map { ('\uE080'.code + (it - '0')).toChar() }.joinToString("")
                        val den = m.timeSignature.beatType.toString().map { ('\uE080'.code + (it - '0')).toChar() }.joinToString("")
                        listOf(trebleTop, bassTop).forEach { top ->
                            canvas.drawText(num, xOffset + 2f, top + 2f * step, musicPaint)
                            canvas.drawText(den, xOffset + 2f, top + 6f * step, musicPaint)
                        }
                    }

                    val headBlackW = musicPaint.measureText("\uE0A4").coerceAtLeast(6f)
                    val headHalfW = headBlackW * 0.5f

                    m.noteLayouts.forEach { nl ->
                        val note = nl.note
                        val nx = nl.x
                        val ny = nl.y
                        val staffTop = if (note.hand == Hand.RIGHT) trebleTop else bassTop
                        val staffBottom = staffTop + 8f * step

                        if (note.isRest) {
                            val rGlyph = when (note.noteType) {
                                NoteType.WHOLE -> "\uE4E3"
                                NoteType.HALF -> "\uE4E4"
                                NoteType.QUARTER -> "\uE4E5"
                                NoteType.EIGHTH -> "\uE4E6"
                                NoteType.SIXTEENTH -> "\uE4E7"
                            }
                            val ry = if (note.noteType == NoteType.WHOLE) staffTop + 2f * step else staffTop + 4f * step
                            val rw = musicPaint.measureText(rGlyph)
                            canvas.drawText(rGlyph, nx - rw * 0.5f, ry, musicPaint)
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

                        val accGlyph = when (note.accidental) {
                            Accidental.FLAT -> "\uE260"
                            Accidental.NATURAL -> "\uE261"
                            Accidental.SHARP -> "\uE262"
                            Accidental.DOUBLE_SHARP -> "\uE263"
                            Accidental.DOUBLE_FLAT -> "\uE264"
                            Accidental.NONE -> null
                        }
                        if (accGlyph != null) {
                            musicPaint.textAlign = Paint.Align.RIGHT
                            canvas.drawText(accGlyph, nx - headHalfW - 2.5f, ny, musicPaint)
                            musicPaint.textAlign = Paint.Align.LEFT
                        }

                        val headGlyph = when (note.noteType) {
                            NoteType.WHOLE -> "\uE0A2"
                            NoteType.HALF -> "\uE0A3"
                            else -> "\uE0A4"
                        }
                        val hw = musicPaint.measureText(headGlyph) * 0.5f
                        canvas.drawText(headGlyph, nx - hw, ny, musicPaint)

                        if (note.dotted) {
                            canvas.drawCircle(nx + hw + 3.2f, ny - 1f, 1.55f, inkPaint)
                        }

                        if (note.noteType != NoteType.WHOLE) {
                            val stemX = nx + if (nl.stemUp) headHalfW - 0.5f else -(headHalfW - 0.5f)
                            val stemEndY = ny + if (nl.stemUp) -22.5f else 22.5f
                            strokePaint.strokeWidth = 1.15f
                            canvas.drawLine(stemX, ny, stemX, stemEndY, strokePaint)
                            val flagGlyph = when (note.noteType) {
                                NoteType.EIGHTH -> if (nl.stemUp) "\uE240" else "\uE241"
                                NoteType.SIXTEENTH -> if (nl.stemUp) "\uE242" else "\uE243"
                                else -> null
                            }
                            if (flagGlyph != null) {
                                canvas.drawText(flagGlyph, stemX - 0.45f, stemEndY, musicPaint)
                            }
                        }
                    }

                    if (m.pedalMarks.isNotEmpty()) {
                        val pedPaint = Paint(inkPaint).apply {
                            textSize = 11.5f
                            typeface = Typeface.create(playfair, Typeface.BOLD_ITALIC)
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
                                canvas.drawText(if (pm.isDown) "\uE650" else "\uE655", pm.x - 5f, y, musicPaint)
                            } else {
                                val text = if (pm.isDown) pm.pedalType.startMark else pm.pedalType.stopMark
                                canvas.drawText(text, pm.x - 4f, y, pedPaint)
                            }
                            if (pm.isDown && pm.endX != null && pm.endX > pm.x + 22f) {
                                strokePaint.strokeWidth = 1.0f
                                canvas.drawLine(pm.x + 20f, y - 2f, pm.endX - 4f, y - 2f, strokePaint)
                            }
                        }
                    }
                }
            }

            pdf.finishPage(pdfPage)
        }

        val out = ByteArrayOutputStream()
        pdf.writeTo(out)
        pdf.close()
        return out.toByteArray()
    }
}
