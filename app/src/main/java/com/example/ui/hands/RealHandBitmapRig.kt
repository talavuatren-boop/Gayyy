package com.example.ui.hands

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.R
import kotlin.math.max
import kotlin.math.min

/**
 * Isolated photorealistic, vein-free human hand part with calibrated anchor pivots inside its cropped bitmap.
 * All normalized coordinates are calibrated against `clean_real_hand_1797153508663.jpg`.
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
    // Normalized positions (0..1) of each finger's MCP knuckle in full source hand space
    val knuckleAnchorInFull: Map<Int, Pair<Float, Float>>,
    // Normalized palm reference bounds for proportional placement
    val palmUMin: Float,
    val palmUMax: Float,
    val palmVMin: Float,
    val palmVMax: Float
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
            BitmapFactory.decodeResource(context.resources, R.drawable.clean_real_hand_1797153508663, boundsOpts)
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
                R.drawable.clean_real_hand_1797153508663,
                opts
            ) ?: return@runCatching null

            // Downscale to crisp ~768px height so slicing & GPU upload are fast and razor-sharp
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

            // 1. Border-connected flood-fill to cleanly remove pure studio white background without touching nails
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
                return lum >= 234 && (maxC - minC) <= 22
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

            // Smooth anti-aliased alpha matte + white-edge de-fringing for dark piano backdrop
            val baseAlpha = IntArray(w * h)
            val cleanRgb = IntArray(w * h)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val idx = y * w + x
                    val argb = pixels[idx]
                    if (bgMask[idx]) {
                        baseAlpha[idx] = 0
                        cleanRgb[idx] = 0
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
                        val r = (argb ushr 16) and 0xFF
                        val g = (argb ushr 8) and 0xFF
                        val b = argb and 0xFF
                        val lum = (r * 299 + g * 587 + b * 114) / 1000
                        val alpha = if (bgNeighbors > 0) {
                            ((246 - lum) * 7).coerceIn(36, 232)
                        } else {
                            255
                        }
                        baseAlpha[idx] = alpha
                        if (alpha < 250) {
                            // Remove bright white background bleed from anti-aliased edge pixels
                            val af = (alpha / 255f).coerceAtLeast(0.28f)
                            val dr = (((r - 255f * (1f - af)) / af)).toInt().coerceIn(0, 255)
                            val dg = (((g - 255f * (1f - af)) / af)).toInt().coerceIn(0, 255)
                            val db = (((b - 255f * (1f - af)) / af)).toInt().coerceIn(0, 255)
                            cleanRgb[idx] = (dr shl 16) or (dg shl 8) or db
                        } else {
                            cleanRgb[idx] = argb and 0x00FFFFFF
                        }
                    }
                }
            }

            // 2. Calibrated anatomical landmark coordinates on `clean_real_hand_1797153508663.jpg`
            val knuckles = mapOf(
                1 to (0.312f to 0.528f), // Thumb saddle pivot
                2 to (0.412f to 0.422f), // Index MCP
                3 to (0.514f to 0.405f), // Middle MCP
                4 to (0.604f to 0.415f), // Ring MCP
                5 to (0.686f to 0.458f)  // Pinky MCP
            )
            val tips = mapOf(
                1 to (0.221f to 0.361f),
                2 to (0.408f to 0.141f),
                3 to (0.515f to 0.111f),
                4 to (0.608f to 0.157f),
                5 to (0.717f to 0.255f)
            )

            fun lineXAtY(x1: Float, y1: Float, x2: Float, y2: Float, y: Float): Float {
                val t = (y - y1) / (y2 - y1)
                return x1 + (x2 - x1) * t
            }

            fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
                val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
                return t * t * (3f - 2f * t)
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
                            out[py * cw + px] = (finalA shl 24) or cleanRgb[sIdx]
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

            // Palm + Wrist + Forearm (feathers smoothly up into MCP arch and separates cleanly from Thumb)
            val palmUMin = 0.250f
            val palmUMax = 0.742f
            val palmVMin = 0.390f
            val palmVMax = 1.0f
            val palmSprite = cropWeightedPart(
                uMin = palmUMin, uMax = palmUMax, vMin = palmVMin, vMax = palmVMax,
                pivotU = 0.530f, pivotV = 0.435f, tipU = 0.535f, tipV = 0.76f
            ) { u, v ->
                val thumbCutX = lineXAtY(0.344f, 0.475f, 0.272f, 0.608f, v)
                val thumbFade = if (v < 0.625f) smoothStep(thumbCutX - 0.014f, thumbCutX + 0.022f, u) else 1f
                val ridgeV = when {
                    u < 0.464f -> 0.415f
                    u < 0.562f -> 0.400f
                    u < 0.652f -> 0.412f
                    else -> 0.448f
                }
                val topFade = smoothStep(ridgeV - 0.018f, ridgeV + 0.030f, v)
                thumbFade * topFade
            }

            // Finger 1: Thumb
            val thumbSprite = cropWeightedPart(
                uMin = 0.175f, uMax = 0.355f, vMin = 0.340f, vMax = 0.625f,
                pivotU = knuckles[1]!!.first, pivotV = knuckles[1]!!.second,
                tipU = tips[1]!!.first, tipV = tips[1]!!.second
            ) { u, v ->
                val cutX = lineXAtY(0.344f, 0.475f, 0.272f, 0.608f, v)
                val rightFade = 1f - smoothStep(cutX - 0.010f, cutX + 0.024f, u)
                val botFade = 1f - smoothStep(0.575f, 0.618f, v)
                rightFade * botFade
            }

            // Finger 2: Index
            val indexSprite = cropWeightedPart(
                uMin = 0.344f, uMax = 0.470f, vMin = 0.125f, vMax = 0.468f,
                pivotU = knuckles[2]!!.first, pivotV = knuckles[2]!!.second,
                tipU = tips[2]!!.first, tipV = tips[2]!!.second
            ) { u, v ->
                val botFade = 1f - smoothStep(0.416f, 0.460f, v)
                val rightFade = 1f - smoothStep(0.456f, 0.469f, u)
                val leftFade = if (v > 0.39f) smoothStep(0.345f, 0.362f, u) else 1f
                botFade * rightFade * leftFade
            }

            // Finger 3: Middle
            val middleSprite = cropWeightedPart(
                uMin = 0.458f, uMax = 0.568f, vMin = 0.095f, vMax = 0.452f,
                pivotU = knuckles[3]!!.first, pivotV = knuckles[3]!!.second,
                tipU = tips[3]!!.first, tipV = tips[3]!!.second
            ) { u, v ->
                val botFade = 1f - smoothStep(0.400f, 0.444f, v)
                val leftFade = smoothStep(0.459f, 0.471f, u)
                val rightFade = 1f - smoothStep(0.556f, 0.567f, u)
                botFade * leftFade * rightFade
            }

            // Finger 4: Ring
            val ringSprite = cropWeightedPart(
                uMin = 0.556f, uMax = 0.664f, vMin = 0.140f, vMax = 0.462f,
                pivotU = knuckles[4]!!.first, pivotV = knuckles[4]!!.second,
                tipU = tips[4]!!.first, tipV = tips[4]!!.second
            ) { u, v ->
                val botFade = 1f - smoothStep(0.408f, 0.452f, v)
                val leftFade = smoothStep(0.557f, 0.568f, u)
                val sepX = lineXAtY(0.658f, 0.35f, 0.646f, 0.45f, v)
                val rightFade = 1f - smoothStep(sepX - 0.010f, sepX + 0.008f, u)
                botFade * leftFade * rightFade
            }

            // Finger 5: Pinky
            val pinkySprite = cropWeightedPart(
                uMin = 0.640f, uMax = 0.760f, vMin = 0.240f, vMax = 0.515f,
                pivotU = knuckles[5]!!.first, pivotV = knuckles[5]!!.second,
                tipU = tips[5]!!.first, tipV = tips[5]!!.second
            ) { u, v ->
                val botFade = 1f - smoothStep(0.452f, 0.504f, v)
                val sepX = lineXAtY(0.658f, 0.35f, 0.646f, 0.45f, v)
                val leftFade = smoothStep(sepX - 0.008f, sepX + 0.010f, u)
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
                knuckleAnchorInFull = knuckles,
                palmUMin = palmUMin,
                palmUMax = palmUMax,
                palmVMin = palmVMin,
                palmVMax = palmVMax
            )
        }.getOrNull()
    }
}
