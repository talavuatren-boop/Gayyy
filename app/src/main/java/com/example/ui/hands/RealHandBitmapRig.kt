package com.example.ui.hands

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.R
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Isolated photorealistic human hand part with calibrated anchor pivot inside its cropped bitmap.
 * All coordinates are derived from the source right-hand dorsal studio photograph.
 */
data class HandPartSprite(
    val image: ImageBitmap,
    val pivotXFrac: Float,
    val pivotYFrac: Float,
    val tipXFrac: Float,
    val tipYFrac: Float,
    val widthRatioToFull: Float,
    val heightRatioToFull: Float
)

data class RealHandBitmapRig(
    val fullAspect: Float,
    val palm: HandPartSprite,
    val fingerParts: Map<Int, HandPartSprite>, // 1=Thumb .. 5=Pinky
    // Normalized positions (0..1) of each finger's MCP knuckle on the PALM anchor coordinate space
    val knuckleAnchorInFull: Map<Int, Pair<Float, Float>>
) {
    companion object {
        @Volatile
        private var cachedRig: RealHandBitmapRig? = null

        fun loadOrGet(context: Context): RealHandBitmapRig? {
            cachedRig?.let { return it }
            return synchronized(this) {
                cachedRig ?: buildRig(context)?.also { cachedRig = it }
            }
        }

        private fun buildRig(context: Context): RealHandBitmapRig? = runCatching {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(context.resources, R.drawable.img_real_hand_right_1796999737301, boundsOpts)
            val rawH = boundsOpts.outHeight.coerceAtLeast(1)
            var sampleSz = 1
            while (rawH / (sampleSz * 2) >= 768) {
                sampleSz *= 2
            }

            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inSampleSize = sampleSz
            }
            val decoded = BitmapFactory.decodeResource(
                context.resources,
                R.drawable.img_real_hand_right_1796999737301,
                opts
            ) ?: return@runCatching null

            // Downscale to crisp ~720px height so slicing & GPU upload are fast (~20ms) and razor-sharp
            val targetH = 768
            val scale = targetH.toFloat() / decoded.height.coerceAtLeast(1)
            val targetW = (decoded.width * scale).toInt().coerceAtLeast(1)
            val src = if (decoded.height > targetH) {
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                    if (it != decoded) decoded.recycle()
                }
            } else {
                decoded
            }

            val w = src.width.coerceAtLeast(1)
            val h = src.height.coerceAtLeast(1)
            val pixels = IntArray(w * h)
            src.getPixels(pixels, 0, w, 0, 0, w, h)
            src.recycle()

            // 1. Border-connected flood-fill to cleanly remove studio white background without touching nails
            val bgMask = BooleanArray(w * h)
            val queue = IntArray(w * h)
            var head = 0
            var tail = 0

            fun isNearStudioWhite(argb: Int): Boolean {
                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF
                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                val lum = (r * 299 + g * 587 + b * 114) / 1000
                return lum >= 232 && (maxC - minC) <= 22
            }

            fun enqueueIfWhite(idx: Int) {
                if (idx in pixels.indices && tail < queue.size && !bgMask[idx] && isNearStudioWhite(pixels[idx])) {
                    bgMask[idx] = true
                    queue[tail++] = idx
                }
            }

            for (x in 0 until w) {
                enqueueIfWhite(x)
                enqueueIfWhite((h - 1) * w + x)
            }
            for (y in 0 until h) {
                enqueueIfWhite(y * w)
                enqueueIfWhite(y * w + (w - 1))
            }

            while (head < tail) {
                val cur = queue[head++]
                val cx = cur % w
                val cy = cur / w
                if (cx > 0) enqueueIfWhite(cur - 1)
                if (cx + 1 < w) enqueueIfWhite(cur + 1)
                if (cy > 0) enqueueIfWhite(cur - w)
                if (cy + 1 < h) enqueueIfWhite(cur + w)
            }

            // Apply smooth anti-aliased alpha matte + gentle de-fringe near cut edge
            val baseAlpha = IntArray(w * h)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val idx = y * w + x
                    if (bgMask[idx]) {
                        baseAlpha[idx] = 0
                    } else {
                        var bgNeighbors = 0
                        for (dy in -1..1) {
                            for (dx in -1..1) {
                                val nx = x + dx
                                val ny = y + dy
                                if (nx in 0 until w && ny in 0 until h && bgMask[ny * w + nx]) {
                                    bgNeighbors++
                                }
                            }
                        }
                        val argb = pixels[idx]
                        val r = (argb ushr 16) and 0xFF
                        val g = (argb ushr 8) and 0xFF
                        val b = argb and 0xFF
                        val lum = (r * 299 + g * 587 + b * 114) / 1000
                        val feather = if (bgNeighbors > 0) {
                            ((246 - lum) * 7).coerceIn(40, 235)
                        } else {
                            255
                        }
                        baseAlpha[idx] = feather
                    }
                }
            }

            // 2. Calibrated anatomical landmark coordinates on the source photograph (0..1)
            val knuckles = mapOf(
                1 to (0.285f to 0.515f), // Thumb saddle pivot
                2 to (0.382f to 0.418f), // Index MCP
                3 to (0.505f to 0.398f), // Middle MCP
                4 to (0.608f to 0.410f), // Ring MCP
                5 to (0.694f to 0.458f)  // Pinky MCP
            )
            val tips = mapOf(
                1 to (0.185f to 0.365f),
                2 to (0.355f to 0.155f),
                3 to (0.505f to 0.115f),
                4 to (0.628f to 0.155f),
                5 to (0.768f to 0.270f)
            )

            // Helper: line boundary from (x1,y1) -> (x2,y2) returning x at given y
            fun lineXAtY(x1: Float, y1: Float, x2: Float, y2: Float, y: Float): Float {
                val t = (y - y1) / (y2 - y1)
                return x1 + (x2 - x1) * t
            }

            fun cropWeightedPart(
                uMin: Float, uMax: Float, vMin: Float, vMax: Float,
                pivotU: Float, pivotV: Float, tipU: Float, tipV: Float,
                weightAt: (u: Float, v: Float) -> Float
            ): HandPartSprite {
                val x0 = (uMin * w).toInt().coerceIn(0, w - 1)
                val x1 = (uMax * w).toInt().coerceIn(x0 + 1, w)
                val y0 = (vMin * h).toInt().coerceIn(0, h - 1)
                val y1 = (vMax * h).toInt().coerceIn(y0 + 1, h)
                val cw = x1 - x0
                val ch = y1 - y0
                val out = IntArray(cw * ch)

                for (py in 0 until ch) {
                    val sy = y0 + py
                    val v = sy.toFloat() / h
                    for (px in 0 until cw) {
                        val sx = x0 + px
                        val u = sx.toFloat() / w
                        val sIdx = sy * w + sx
                        val a0 = baseAlpha[sIdx]
                        if (a0 <= 0) {
                            out[py * cw + px] = 0
                        } else {
                            val wt = weightAt(u, v).coerceIn(0f, 1f)
                            val finalA = (a0 * wt).toInt().coerceIn(0, 255)
                            val rgb = pixels[sIdx] and 0x00FFFFFF
                            out[py * cw + px] = (finalA shl 24) or rgb
                        }
                    }
                }
                val bmp = Bitmap.createBitmap(out, cw, ch, Bitmap.Config.ARGB_8888)
                return HandPartSprite(
                    image = bmp.asImageBitmap(),
                    pivotXFrac = ((pivotU * w - x0) / cw).coerceIn(0f, 1f),
                    pivotYFrac = ((pivotV * h - y0) / ch).coerceIn(0f, 1f),
                    tipXFrac = ((tipU * w - x0) / cw).coerceIn(0f, 1f),
                    tipYFrac = ((tipV * h - y0) / ch).coerceIn(0f, 1f),
                    widthRatioToFull = cw.toFloat() / w,
                    heightRatioToFull = ch.toFloat() / h
                )
            }

            fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
                val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
                return t * t * (3f - 2f * t)
            }

            // Palm + Wrist + Forearm (feathers smoothly up into MCP knuckles and cuts away Thumb cleanly)
            val palmSprite = cropWeightedPart(
                uMin = 0.23f, uMax = 0.80f, vMin = 0.36f, vMax = 1.0f,
                pivotU = 0.515f, pivotV = 0.72f, tipU = 0.505f, tipV = 0.40f
            ) { u, v ->
                val thumbCutX = lineXAtY(0.305f, 0.450f, 0.255f, 0.610f, v)
                val thumbFade = if (v < 0.62f) smoothStep(thumbCutX - 0.012f, thumbCutX + 0.022f, u) else 1f
                val ridgeV = when {
                    u < 0.436f -> 0.402f
                    u < 0.568f -> 0.382f
                    u < 0.675f -> 0.395f
                    else -> 0.438f
                }
                val topFade = smoothStep(ridgeV - 0.018f, ridgeV + 0.032f, v)
                thumbFade * topFade
            }

            // Finger 1: Thumb
            val thumbSprite = cropWeightedPart(
                uMin = 0.11f, uMax = 0.36f, vMin = 0.31f, vMax = 0.63f,
                pivotU = knuckles[1]!!.first, pivotV = knuckles[1]!!.second,
                tipU = tips[1]!!.first, tipV = tips[1]!!.second
            ) { u, v ->
                val cutX = lineXAtY(0.305f, 0.450f, 0.255f, 0.610f, v)
                val rightFade = 1f - smoothStep(cutX - 0.005f, cutX + 0.030f, u)
                val botFade = 1f - smoothStep(0.57f, 0.61f, v)
                rightFade * botFade
            }

            // Finger 2: Index
            val indexSprite = cropWeightedPart(
                uMin = 0.28f, uMax = 0.44f, vMin = 0.09f, vMax = 0.47f,
                pivotU = knuckles[2]!!.first, pivotV = knuckles[2]!!.second,
                tipU = tips[2]!!.first, tipV = tips[2]!!.second
            ) { u, v ->
                val botFade = 1f - smoothStep(0.415f, 0.458f, v)
                val rightFade = 1f - smoothStep(0.428f, 0.440f, u)
                val leftFade = if (v > 0.36f) smoothStep(0.290f, 0.312f, u) else 1f
                botFade * rightFade * leftFade
            }

            // Finger 3: Middle
            val middleSprite = cropWeightedPart(
                uMin = 0.43f, uMax = 0.575f, vMin = 0.06f, vMax = 0.45f,
                pivotU = knuckles[3]!!.first, pivotV = knuckles[3]!!.second,
                tipU = tips[3]!!.first, tipV = tips[3]!!.second
            ) { u, v ->
                val botFade = 1f - smoothStep(0.392f, 0.438f, v)
                val leftFade = smoothStep(0.432f, 0.444f, u)
                val rightFade = 1f - smoothStep(0.560f, 0.573f, u)
                botFade * leftFade * rightFade
            }

            // Finger 4: Ring
            val ringSprite = cropWeightedPart(
                uMin = 0.56f, uMax = 0.695f, vMin = 0.09f, vMax = 0.46f,
                pivotU = knuckles[4]!!.first, pivotV = knuckles[4]!!.second,
                tipU = tips[4]!!.first, tipV = tips[4]!!.second
            ) { u, v ->
                val botFade = 1f - smoothStep(0.405f, 0.448f, v)
                val leftFade = smoothStep(0.562f, 0.574f, u)
                val sepX = lineXAtY(0.688f, 0.33f, 0.668f, 0.44f, v)
                val rightFade = 1f - smoothStep(sepX - 0.012f, sepX + 0.008f, u)
                botFade * leftFade * rightFade
            }

            // Finger 5: Pinky
            val pinkySprite = cropWeightedPart(
                uMin = 0.65f, uMax = 0.84f, vMin = 0.21f, vMax = 0.52f,
                pivotU = knuckles[5]!!.first, pivotV = knuckles[5]!!.second,
                tipU = tips[5]!!.first, tipV = tips[5]!!.second
            ) { u, v ->
                val botFade = 1f - smoothStep(0.452f, 0.500f, v)
                val sepX = lineXAtY(0.688f, 0.33f, 0.668f, 0.44f, v)
                val leftFade = smoothStep(sepX - 0.008f, sepX + 0.012f, u)
                botFade * leftFade
            }

            RealHandBitmapRig(
                fullAspect = w.toFloat() / h.toFloat(),
                palm = palmSprite,
                fingerParts = mapOf(
                    1 to thumbSprite,
                    2 to indexSprite,
                    3 to middleSprite,
                    4 to ringSprite,
                    5 to pinkySprite
                ),
                knuckleAnchorInFull = knuckles
            )
        }.getOrNull()
    }
}
