package com.example.music.pdf

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.example.music.model.*
import com.example.ui.notation.NotationLayoutEngine
import java.io.ByteArrayOutputStream
import kotlin.math.abs

object ScorePdfExporter {

    fun exportToPdfBytes(score: ScoreDocument): ByteArray {
        val plan = NotationLayoutEngine.layout(score, measuresPerSystem = 2)
        val pdf = PdfDocument()

        val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(22, 24, 30)
            style = Paint.Style.FILL
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(22, 24, 30)
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val subtlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(90, 95, 108)
            style = Paint.Style.FILL
        }

        val pageWidth = NotationLayoutEngine.PAGE_WIDTH.toInt()
        val pageHeight = NotationLayoutEngine.PAGE_HEIGHT.toInt()
        val step = NotationLayoutEngine.STAFF_STEP

        plan.pages.forEachIndexed { idx, page ->
            val info = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, idx + 1).create()
            val pdfPage = pdf.startPage(info)
            val canvas = pdfPage.canvas
            canvas.drawColor(Color.WHITE)

            if (page.showHeader) {
                val titlePaint = Paint(inkPaint).apply {
                    textSize = 30f
                    typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText(score.title, pageWidth / 2f, 80f, titlePaint)

                val compPaint = Paint(subtlePaint).apply {
                    textSize = 15f
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                    textAlign = Paint.Align.RIGHT
                }
                canvas.drawText(score.composer, pageWidth - 56f, 126f, compPaint)

                val metaPaint = Paint(inkPaint).apply {
                    textSize = 13f
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
                    textAlign = Paint.Align.LEFT
                }
                canvas.drawText("Tempo = ${score.tempoBpm}  ·  ${score.keySignature.displayName}", 56f, 126f, metaPaint)
            }

            val footerPaint = Paint(subtlePaint).apply {
                textSize = 13f
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("Page ${idx + 1} of ${plan.pages.size}", pageWidth / 2f, pageHeight - 28f, footerPaint)

            val systems = page.measures.groupBy { it.systemIndex }
            systems.forEach { (_, sysMeasures) ->
                val firstM = sysMeasures.first()
                val lastM = sysMeasures.last()
                val sysLeft = firstM.leftX
                val sysRight = lastM.rightX
                val trebleTop = firstM.trebleTopY
                val bassTop = firstM.bassTopY
                val sysBottom = firstM.systemBottomY

                strokePaint.strokeWidth = 2.2f
                canvas.drawLine(sysLeft, trebleTop, sysLeft, sysBottom, strokePaint)

                strokePaint.strokeWidth = 1.0f
                for (lineIdx in 0..4) {
                    val ty = trebleTop + lineIdx * 2f * step
                    canvas.drawLine(sysLeft, ty, sysRight, ty, strokePaint)
                    val by = bassTop + lineIdx * 2f * step
                    canvas.drawLine(sysLeft, by, sysRight, by, strokePaint)
                }

                sysMeasures.forEach { m ->
                    val mLeft = m.leftX
                    val mRight = m.rightX
                    val isLast = m.measureIndex == score.measures.lastIndex

                    val mNumPaint = Paint(subtlePaint).apply {
                        textSize = 11f
                        typeface = Typeface.MONOSPACE
                    }
                    canvas.drawText("${m.measureNumber}", mLeft + 4f, trebleTop - 12f, mNumPaint)

                    if (isLast) {
                        strokePaint.strokeWidth = 1.2f
                        canvas.drawLine(mRight - 4.5f, trebleTop, mRight - 4.5f, sysBottom, strokePaint)
                        strokePaint.strokeWidth = 3.2f
                        canvas.drawLine(mRight, trebleTop, mRight, sysBottom, strokePaint)
                    } else {
                        strokePaint.strokeWidth = 1.2f
                        canvas.drawLine(mRight, trebleTop, mRight, sysBottom, strokePaint)
                    }

                    var xOffset = mLeft + 10f
                    if (m.showClefAndKey) {
                        val clefPaint = Paint(inkPaint).apply {
                            textSize = 36f
                            typeface = Typeface.SERIF
                        }
                        canvas.drawText("𝄞", xOffset, trebleTop + 34f, clefPaint)
                        canvas.drawText("𝄢", xOffset + 2f, bassTop + 30f, clefPaint)
                        xOffset += 40f
                    }

                    if (m.showClefAndKey || score.measures[m.measureIndex].keySignature != null) {
                        val count = abs(m.keySignature.fifths).coerceAtMost(7)
                        val sym = if (m.keySignature.fifths > 0) "♯" else "♭"
                        val keyPaint = Paint(inkPaint).apply { textSize = 16f }
                        val trebleSharpSteps = listOf(0, 3, -1, 2, 5, 1, 4)
                        val bassSharpSteps = listOf(2, 5, 1, 4, 7, 3, 6)
                        val trebleFlatSteps = listOf(4, 1, 5, 2, 6, 3, 7)
                        val bassFlatSteps = listOf(6, 3, 7, 4, 8, 5, 9)
                        val ts = if (m.keySignature.fifths > 0) trebleSharpSteps else trebleFlatSteps
                        val bs = if (m.keySignature.fifths > 0) bassSharpSteps else bassFlatSteps
                        for (k in 0 until count) {
                            canvas.drawText(sym, xOffset + k * 10f, trebleTop + ts[k] * step + 5f, keyPaint)
                            canvas.drawText(sym, xOffset + k * 10f, bassTop + bs[k] * step + 5f, keyPaint)
                        }
                        xOffset += count * 10f + 6f
                    }

                    if (m.showTimeSignature) {
                        val timePaint = Paint(inkPaint).apply {
                            textSize = 20f
                            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                        }
                        listOf(trebleTop, bassTop).forEach { top ->
                            canvas.drawText("${m.timeSignature.beats}", xOffset + 2f, top + 18f, timePaint)
                            canvas.drawText("${m.timeSignature.beatType}", xOffset + 2f, top + 39f, timePaint)
                        }
                    }

                    m.noteLayouts.forEach { nl ->
                        val note = nl.note
                        val nx = nl.x
                        val ny = nl.y
                        val staffTop = if (note.hand == Hand.RIGHT) trebleTop else bassTop
                        val staffBottom = staffTop + 8f * step

                        if (note.isRest) {
                            canvas.drawRect(nx - 5f, staffTop + 3f * step, nx + 5f, staffTop + 5f * step, inkPaint)
                            return@forEach
                        }

                        strokePaint.strokeWidth = 1.2f
                        if (ny < staffTop - step * 0.9f) {
                            var ly = staffTop - 2f * step
                            while (ly >= ny - step * 0.5f) {
                                canvas.drawLine(nx - 8f, ly, nx + 8f, ly, strokePaint)
                                ly -= 2f * step
                            }
                        } else if (ny > staffBottom + step * 0.9f) {
                            var ly = staffBottom + 2f * step
                            while (ly <= ny + step * 0.5f) {
                                canvas.drawLine(nx - 8f, ly, nx + 8f, ly, strokePaint)
                                ly += 2f * step
                            }
                        }

                        if (note.accidental != Accidental.NONE) {
                            val accPaint = Paint(inkPaint).apply { textSize = 15f }
                            canvas.drawText(note.accidental.symbol, nx - 14f, ny + 4f, accPaint)
                        }

                        val rx = 5.4f
                        val ry = 4.1f
                        val oval = RectF(nx - rx, ny - ry, nx + rx, ny + ry)
                        if (note.noteType == NoteType.WHOLE || note.noteType == NoteType.HALF) {
                            strokePaint.strokeWidth = 2.0f
                            canvas.drawOval(oval, strokePaint)
                        } else {
                            canvas.drawOval(oval, inkPaint)
                        }

                        if (note.dotted) {
                            canvas.drawCircle(nx + 9f, ny - 1.5f, 2f, inkPaint)
                        }

                        if (note.noteType != NoteType.WHOLE) {
                            val stemX = nx + if (nl.stemUp) rx - 0.8f else -(rx - 0.8f)
                            val stemEndY = ny + if (nl.stemUp) -27f else 27f
                            strokePaint.strokeWidth = 1.5f
                            canvas.drawLine(stemX, ny, stemX, stemEndY, strokePaint)
                            if (note.noteType.beamCount > 0) {
                                val dir = if (nl.stemUp) 1f else -1f
                                val p = Path().apply {
                                    moveTo(stemX, stemEndY)
                                    cubicTo(stemX + 8f, stemEndY + 5f * dir, stemX + 10f, stemEndY + 12f * dir, stemX + 4f, stemEndY + 16f * dir)
                                }
                                strokePaint.strokeWidth = 1.8f
                                canvas.drawPath(p, strokePaint)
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
