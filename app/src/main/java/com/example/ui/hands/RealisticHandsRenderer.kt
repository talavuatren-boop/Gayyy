package com.example.ui.hands

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import com.example.audio.HandPlaybackMode
import com.example.music.model.Hand
import com.example.music.model.MeasureTimeline
import com.example.music.model.PlaybackNoteEvent
import com.example.music.model.midiNoteName
import com.example.ui.piano.KeyRect
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.LeftHandBlue
import com.example.ui.theme.LeftHandBlueHighlight
import com.example.ui.theme.MuseBlueBright
import com.example.ui.theme.RightHandGold
import com.example.ui.theme.RightHandGoldHighlight
import com.example.ui.theme.StudioBg
import com.example.ui.theme.StudioMonoFont
import kotlin.math.*

enum class HandViewMode(val label: String) {
    MODE_3D("3D Stage"),
    MODE_2D("2D Top")
}

enum class HandSkinPreset(
    val label: String,
    val alpha: Float,
    val highlightColor: Color,
    val midColor: Color,
    val shadowColor: Color,
    val nailColor: Color
) {
    WARM_NATURAL(
        label = "Natural",
        alpha = 0.98f,
        highlightColor = Color(0xFFFCE2CF),
        midColor = Color(0xFFEBC0A4),
        shadowColor = Color(0xFFC89172),
        nailColor = Color(0xFFFFEFE6)
    ),
    FAIR_IVORY(
        label = "Porcelain",
        alpha = 0.98f,
        highlightColor = Color(0xFFFFEFE6),
        midColor = Color(0xFFF6D6C3),
        shadowColor = Color(0xFFD6AA92),
        nailColor = Color(0xFFFFF8F4)
    ),
    DEEP_BRONZE(
        label = "Bronze",
        alpha = 0.98f,
        highlightColor = Color(0xFFD29A76),
        midColor = Color(0xFFAE7451),
        shadowColor = Color(0xFF825135),
        nailColor = Color(0xFFE6BEAA)
    ),
    STUDIO_GHOST(
        label = "Glass",
        alpha = 0.62f,
        highlightColor = Color(0xFFCADBF7),
        midColor = Color(0xFF7D98C4),
        shadowColor = Color(0xFF3E5278),
        nailColor = Color(0xFFEAF3FF)
    )
}

class SmoothedHandPose(initialCenterMidi: Float) {
    var centerXNorm: Float = 0.5f
    var initialized: Boolean = false
    val fingerPress = FloatArray(6) // 1..5
    val fingerTargetX = FloatArray(6)
    val fingerTargetIsBlack = BooleanArray(6)
    var fallbackCenterMidi: Float = initialCenterMidi
}

private class StageProjection(
    val width: Float,
    val height: Float,
    val viewMode: HandViewMode,
    cameraPitchDeg: Float,
    val showWaterfall: Boolean = true
) {
    val tiltNorm: Float = if (viewMode == HandViewMode.MODE_2D) {
        1.0f
    } else {
        cameraPitchDeg.coerceIn(26f, 82f) / 82f
    }
    private val perspStrength: Float = if (viewMode == HandViewMode.MODE_3D) {
        (0.24f * (1.12f - tiltNorm * 0.65f)).coerceIn(0.08f, 0.24f)
    } else {
        0f
    }
    val topY: Float = if (showWaterfall) {
        height * (0.41f - 0.14f * tiltNorm)
    } else {
        height * (0.28f - 0.17f * tiltNorm)
    }
    val frontY: Float = if (showWaterfall) {
        height * (0.77f - 0.05f * tiltNorm)
    } else {
        height * (0.64f - 0.04f * tiltNorm)
    }
    val elevPx: Float = height * (0.22f * (1f - 0.60f * tiltNorm) + 0.04f)
    val usableWidth: Float = width * 0.96f

    fun scaleAtZ(depthZ: Float): Float {
        return (1f - perspStrength * (1f - depthZ)).coerceIn(0.65f, 1.35f)
    }

    fun project(xNorm: Float, depthZ: Float, heightY: Float): Offset {
        val s = scaleAtZ(depthZ)
        val sx = width * 0.5f + (xNorm - 0.5f) * usableWidth * s
        val sy = topY + (frontY - topY) * depthZ - heightY * elevPx
        return Offset(sx, sy)
    }

    fun feltHorizonY(): Float = topY - 0.008f * elevPx

    fun waterfallPoint(xNorm: Float, tFrac: Float): Offset {
        val clampedT = tFrac.coerceIn(0f, 1.05f)
        val feltY = feltHorizonY()
        val y = feltY * (1f - clampedT)
        val baseScale = scaleAtZ(0f)
        val topScale = if (viewMode == HandViewMode.MODE_3D) (baseScale * 0.80f) else baseScale
        val s = lerp(baseScale, topScale, clampedT)
        val sx = width * 0.5f + (xNorm - 0.5f) * usableWidth * s
        return Offset(sx, y)
    }

    fun unprojectKeyPlane(sx: Float, sy: Float): Pair<Float, Float>? {
        val keyHeight = (frontY - topY).coerceAtLeast(1f)
        val depthZ = (sy - topY) / keyHeight
        if (depthZ < -0.05f || depthZ > 1.08f) return null
        val s = scaleAtZ(depthZ)
        val xNorm = 0.5f + (sx - width * 0.5f) / (usableWidth * s)
        if (xNorm < 0f || xNorm > 1f) return null
        return xNorm to depthZ
    }
}

fun hitTestPerspectiveKeyboard(
    keys: List<KeyRect>,
    sx: Float,
    sy: Float,
    width: Float,
    height: Float,
    viewMode: HandViewMode,
    cameraPitchDeg: Float,
    showWaterfall: Boolean = true
): Int? {
    if (width <= 0f || height <= 0f) return null
    val proj = StageProjection(width, height, viewMode, cameraPitchDeg, showWaterfall)
    val hit = proj.unprojectKeyPlane(sx, sy) ?: return null
    val (xNorm, depthZ) = hit
    if (depthZ <= 0.64f) {
        val black = keys.firstOrNull {
            it.isBlack && xNorm >= it.xFraction && xNorm <= (it.xFraction + it.widthFraction)
        }
        if (black != null) return black.midi
    }
    return keys.firstOrNull {
        !it.isBlack && xNorm >= it.xFraction && xNorm <= (it.xFraction + it.widthFraction)
    }?.midi
}

fun updateSmoothedHandPose(
    pose: SmoothedHandPose,
    hand: Hand,
    targetCenterMidi: Int,
    pressedFingerToMidi: Map<Int, Int>,
    keyMap: Map<Int, KeyRect>,
    minMidi: Int,
    maxMidi: Int,
    dtSec: Float
) {
    val anchorKey = keyMap[targetCenterMidi.coerceIn(minMidi, maxMidi)]
        ?: keyMap[(minMidi + maxMidi) / 2]
        ?: return
    val targetCenterX = anchorKey.xFraction + anchorKey.widthFraction * 0.5f
    val moveAlpha = (1f - exp(-11.0 * dtSec)).toFloat().coerceIn(0.08f, 1f)

    if (!pose.initialized) {
        pose.centerXNorm = targetCenterX
        pose.initialized = true
    } else {
        pose.centerXNorm += (targetCenterX - pose.centerXNorm) * moveAlpha
    }

    val whiteKeySpan = keyMap.values.firstOrNull { !it.isBlack }?.widthFraction ?: (1f / 28f)
    val fingerOrder = if (hand == Hand.LEFT) listOf(5, 4, 3, 2, 1) else listOf(1, 2, 3, 4, 5)
    val pressAlpha = (1f - exp(-22.0 * dtSec)).toFloat().coerceIn(0.14f, 1f)
    val releaseAlpha = (1f - exp(-14.0 * dtSec)).toFloat().coerceIn(0.10f, 1f)

    fingerOrder.forEachIndexed { idx, f ->
        val restOffset = (idx - 2) * (whiteKeySpan * 0.98f)
        val restX = (pose.centerXNorm + restOffset).coerceIn(0.02f, 0.98f)
        val pressedMidi = pressedFingerToMidi[f]
        val keyRect = if (pressedMidi != null) keyMap[pressedMidi.coerceIn(minMidi, maxMidi)] else null

        val desiredX = if (keyRect != null) keyRect.xFraction + keyRect.widthFraction * 0.5f else restX
        val desiredPress = if (keyRect != null) 1f else 0f

        if (pose.fingerTargetX[f] == 0f) {
            pose.fingerTargetX[f] = desiredX
        } else {
            pose.fingerTargetX[f] += (desiredX - pose.fingerTargetX[f]) * (if (keyRect != null) pressAlpha else moveAlpha)
        }
        pose.fingerTargetIsBlack[f] = keyRect?.isBlack ?: false
        val pAlpha = if (desiredPress > pose.fingerPress[f]) pressAlpha else releaseAlpha
        pose.fingerPress[f] += (desiredPress - pose.fingerPress[f]) * pAlpha
    }
}

fun DrawScope.drawRealisticPianoAndHandsStage(
    keys: List<KeyRect>,
    keyMap: Map<Int, KeyRect>,
    activeMidiHands: Map<Int, Hand>,
    manualMidiKeys: Set<Int>,
    nextLeftMidis: Set<Int>,
    nextRightMidis: Set<Int>,
    leftPose: SmoothedHandPose,
    rightPose: SmoothedHandPose,
    leftFingerMidis: Map<Int, Int>,
    rightFingerMidis: Map<Int, Int>,
    handRig: RealHandBitmapRig? = null,
    viewMode: HandViewMode,
    cameraPitchDeg: Float,
    skinPreset: HandSkinPreset,
    showFingerNumbers: Boolean,
    showKeyNames: Boolean,
    textMeasurer: TextMeasurer,
    showWaterfall: Boolean = true,
    waterfallEvents: List<PlaybackNoteEvent> = emptyList(),
    measureTimelines: List<MeasureTimeline> = emptyList(),
    currentBeat: Double = 0.0,
    waterfallSpeed: Float = 1.0f,
    handMode: HandPlaybackMode = HandPlaybackMode.BOTH,
    transposeOffset: Int = 0,
    sustainPedalDown: Boolean = false
) {
    val w = size.width
    val h = size.height
    if (w <= 24f || h <= 24f) return

    val proj = StageProjection(w, h, viewMode, cameraPitchDeg, showWaterfall)

    // 1. Concert Obsidian Backdrop
    drawRect(
        brush = Brush.verticalGradient(
            listOf(Color(0xFF04070F), Color(0xFF09101E), Color(0xFF080B12))
        )
    )

    // 2. Fallboard + Crimson Velvet Horizon
    drawPianoFallboard(proj, sustainPedalDown)

    // 3. Perspective Luminous Glass Waterfall
    if (showWaterfall) {
        drawPerspectiveWaterfallStage(
            proj = proj,
            keys = keys,
            keyMap = keyMap,
            events = waterfallEvents,
            measureTimelines = measureTimelines,
            nowBeat = currentBeat,
            waterfallSpeed = waterfallSpeed,
            handMode = handMode,
            transposeOffset = transposeOffset,
            sustainPedalDown = sustainPedalDown,
            textMeasurer = textMeasurer
        )
    }

    // 4. Sleek Perspective 3D Keybed
    drawPerspectiveKeyboard(
        proj = proj,
        keys = keys,
        activeMidiHands = activeMidiHands,
        manualMidiKeys = manualMidiKeys,
        nextLeftMidis = nextLeftMidis,
        nextRightMidis = nextRightMidis,
        showKeyNames = showKeyNames,
        textMeasurer = textMeasurer
    )

    // 5. Real Photorealistic Vein-Free Articulated Hands (with smooth fallback while decoding)
    val whiteKeyNormW = keys.firstOrNull { !it.isBlack }?.widthFraction ?: (1f / 28f)
    if (handMode != HandPlaybackMode.RIGHT_ONLY) {
        if (handRig != null) {
            drawPhotoRigHand(
                rig = handRig,
                proj = proj,
                hand = Hand.LEFT,
                pose = leftPose,
                pressedFingerToMidi = leftFingerMidis,
                whiteKeyNormW = whiteKeyNormW,
                skin = skinPreset,
                accent = LeftHandBlue,
                accentHighlight = LeftHandBlueHighlight,
                showFingerNumbers = showFingerNumbers,
                textMeasurer = textMeasurer
            )
        } else {
            drawSculptedStudioHand(
                proj = proj,
                hand = Hand.LEFT,
                pose = leftPose,
                pressedFingerToMidi = leftFingerMidis,
                whiteKeyNormW = whiteKeyNormW,
                skin = skinPreset,
                accent = LeftHandBlue,
                accentHighlight = LeftHandBlueHighlight,
                showFingerNumbers = showFingerNumbers,
                textMeasurer = textMeasurer
            )
        }
    }
    if (handMode != HandPlaybackMode.LEFT_ONLY) {
        if (handRig != null) {
            drawPhotoRigHand(
                rig = handRig,
                proj = proj,
                hand = Hand.RIGHT,
                pose = rightPose,
                pressedFingerToMidi = rightFingerMidis,
                whiteKeyNormW = whiteKeyNormW,
                skin = skinPreset,
                accent = RightHandGold,
                accentHighlight = RightHandGoldHighlight,
                showFingerNumbers = showFingerNumbers,
                textMeasurer = textMeasurer
            )
        } else {
            drawSculptedStudioHand(
                proj = proj,
                hand = Hand.RIGHT,
                pose = rightPose,
                pressedFingerToMidi = rightFingerMidis,
                whiteKeyNormW = whiteKeyNormW,
                skin = skinPreset,
                accent = RightHandGold,
                accentHighlight = RightHandGoldHighlight,
                showFingerNumbers = showFingerNumbers,
                textMeasurer = textMeasurer
            )
        }
    }

    // 6. Seamless Forearm Bottom Fade
    val vigH = (h * 0.10f).coerceIn(14f, 40f)
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(Color.Transparent, Color(0xFF080A10).copy(alpha = 0.85f)),
            startY = h - vigH,
            endY = h
        ),
        topLeft = Offset(0f, h - vigH),
        size = Size(w, vigH)
    )
}

private fun colorFilterForPreset(skin: HandSkinPreset): ColorFilter? = when (skin) {
    HandSkinPreset.WARM_NATURAL -> null
    HandSkinPreset.FAIR_IVORY -> ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                1.04f, 0f, 0f, 0f, 12f,
                0f, 1.03f, 0f, 0f, 10f,
                0f, 0f, 1.06f, 0f, 14f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )
    HandSkinPreset.DEEP_BRONZE -> ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                0.76f, 0f, 0f, 0f, 4f,
                0f, 0.58f, 0f, 0f, 0f,
                0f, 0f, 0.46f, 0f, -4f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )
    HandSkinPreset.STUDIO_GHOST -> ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                0.70f, 0f, 0f, 0f, 12f,
                0f, 0.85f, 0f, 0f, 24f,
                0f, 0f, 1.15f, 0f, 48f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )
}

/**
 * Draws an articulated, vein-free photorealistic human hand assembled from [RealHandBitmapRig].
 * Pivots each finger cleanly at its calibrated MCP knuckle so tips strike the exact piano keys.
 */
private fun DrawScope.drawPhotoRigHand(
    rig: RealHandBitmapRig,
    proj: StageProjection,
    hand: Hand,
    pose: SmoothedHandPose,
    pressedFingerToMidi: Map<Int, Int>,
    whiteKeyNormW: Float,
    skin: HandSkinPreset,
    accent: Color,
    accentHighlight: Color,
    showFingerNumbers: Boolean,
    textMeasurer: TextMeasurer
) {
    if (proj.width <= 24f || proj.height <= 24f) return
    val isLeft = hand == Hand.LEFT
    val mirrorSign = if (isLeft) -1f else 1f
    val cx = pose.centerXNorm

    // Span between Index MCP (0.412) and Pinky MCP (0.686) in normalized photo units = 0.274
    val pLeft = proj.project(cx - whiteKeyNormW * 1.32f, 1.04f, 0.10f)
    val pRight = proj.project(cx + whiteKeyNormW * 1.32f, 1.04f, 0.10f)
    val knuckleSpanPx = abs(pRight.x - pLeft.x).coerceIn(38f, proj.width * 0.28f)

    val k2U = rig.knuckleAnchorInFull[2]?.first ?: 0.412f
    val k5U = rig.knuckleAnchorInFull[5]?.first ?: 0.686f
    val mcpSpanU = (k5U - k2U).coerceAtLeast(0.18f)

    val fullHandW = knuckleSpanPx / mcpSpanU
    val fullHandH = fullHandW / rig.fullAspect
    val palmVertScale = lerp(0.84f, 1.0f, proj.tiltNorm)

    // Anchor palm at its calibrated dorsal center (0.530, 0.435)
    val palmAnchorU = 0.530f
    val palmAnchorV = 0.435f
    val palmPivotScreen = proj.project(cx + mirrorSign * whiteKeyNormW * 0.10f, 1.06f, 0.145f)

    // Subtle organic wrist pitch rotation toward active fingers
    val activeTargets = (1..5).filter { pressedFingerToMidi.containsKey(it) }
    val avgTargetOffset = if (activeTargets.isNotEmpty()) {
        activeTargets.map { pose.fingerTargetX[it] - cx }.average().toFloat()
    } else {
        0f
    }
    val palmTiltDeg = (avgTargetOffset / (whiteKeyNormW * 4f).coerceAtLeast(0.02f) * 6f).coerceIn(-7f, 7f)
    val palmTiltRad = Math.toRadians(palmTiltDeg.toDouble())
    val cosT = cos(palmTiltRad).toFloat()
    val sinT = sin(palmTiltRad).toFloat()

    fun palmLocalToScreen(u: Float, v: Float): Offset {
        val dx = (if (isLeft) (palmAnchorU - u) else (u - palmAnchorU)) * fullHandW
        val dy = (v - palmAnchorV) * fullHandH * palmVertScale
        return Offset(
            palmPivotScreen.x + dx * cosT - dy * sinT,
            palmPivotScreen.y + dx * sinT + dy * cosT
        )
    }

    val colorFilter = colorFilterForPreset(skin)

    // 1. Soft Ambient Cast Shadow beneath Palm & Wrist
    val wristCenter = palmLocalToScreen(0.53f, 0.80f)
    val palmMid = palmLocalToScreen(0.52f, 0.58f)
    val shadowOff = Offset(6f * mirrorSign, 11f)
    drawOval(
        brush = Brush.radialGradient(
            colors = listOf(Color.Black.copy(alpha = 0.34f * skin.alpha), Color.Transparent),
            center = palmMid + shadowOff,
            radius = fullHandW * 0.32f
        ),
        topLeft = palmMid + shadowOff - Offset(fullHandW * 0.28f, fullHandH * 0.24f),
        size = Size(fullHandW * 0.56f, fullHandH * 0.48f)
    )

    // Precompute finger targets so we can draw cast shadows & articulated sprites cleanly
    data class FingerRenderTarget(
        val num: Int,
        val knuckle: Offset,
        val tipPos: Offset,
        val press: Float,
        val isPressed: Boolean
    )

    val fingerTargets = (1..5).mapNotNull { f ->
        val kv = rig.knuckleAnchorInFull[f] ?: return@mapNotNull null
        val knuckle = palmLocalToScreen(kv.first, kv.second)
        val press = pose.fingerPress[f].coerceIn(0f, 1f)
        val isPressed = pressedFingerToMidi.containsKey(f)
        val targetXNorm = if (pose.fingerTargetX[f] > 0f) pose.fingerTargetX[f] else cx
        val isBlack = pose.fingerTargetIsBlack[f]

        val activeDepthZ = when {
            f == 1 && isBlack -> 0.56f
            f == 1 -> 0.88f
            isBlack -> 0.45f
            f == 5 -> 0.82f
            else -> 0.74f
        }
        val hoverDepthZ = activeDepthZ + 0.03f
        val targetZ = lerp(hoverDepthZ, activeDepthZ, press)
        val targetY = lerp(0.085f, if (isBlack) 0.025f else -0.022f, press)
        val keyTarget = proj.project(targetXNorm, targetZ, targetY)

        val reachWeight = 0.54f + 0.46f * press
        val tipPos = Offset(
            lerp(knuckle.x + (keyTarget.x - knuckle.x) * 0.74f, keyTarget.x, reachWeight),
            lerp(knuckle.y - (knuckle.y - keyTarget.y) * 0.80f, keyTarget.y, reachWeight)
        )
        FingerRenderTarget(f, knuckle, tipPos, press, isPressed)
    }.associateBy { it.num }

    fun drawFingerShadowAndSprite(ft: FingerRenderTarget) {
        val sprite = rig.fingerParts[ft.num] ?: return
        val dxTarget = ft.tipPos.x - ft.knuckle.x
        val dyTarget = ft.tipPos.y - ft.knuckle.y
        val targetLen = hypot(dxTarget.toDouble(), dyTarget.toDouble()).toFloat().coerceAtLeast(8f)

        // Cast shadow onto keys beneath finger
        val lift = 3.5f + (1f - ft.press) * 9.5f
        val sOff = Offset(lift * 0.48f * mirrorSign, lift)
        drawLine(
            color = Color.Black.copy(alpha = (0.30f - 0.08f * ft.press) * skin.alpha),
            start = ft.knuckle + sOff,
            end = ft.tipPos + sOff,
            strokeWidth = (knuckleSpanPx * (if (ft.num == 1) 0.24f else 0.19f)).coerceIn(8f, 22f),
            cap = StrokeCap.Round
        )

        val rawW = sprite.widthRatioToFull * fullHandW
        val rawH = sprite.heightRatioToFull * fullHandH
        val baseVx = (sprite.tipXFrac - sprite.pivotXFrac) * rawW
        val baseVy = (sprite.tipYFrac - sprite.pivotYFrac) * rawH
        val naturalLen = hypot(baseVx.toDouble(), baseVy.toDouble()).toFloat().coerceAtLeast(10f)

        val lenScale = (targetLen / naturalLen).coerceIn(0.70f, 1.36f)
        val drawW = rawW * lerp(1.0f, 1.03f, ft.press)
        val drawH = rawH * lenScale

        val vxMirrored = mirrorSign * (sprite.tipXFrac - sprite.pivotXFrac) * drawW
        val vyLocal = (sprite.tipYFrac - sprite.pivotYFrac) * drawH
        val angleNatural = atan2(vyLocal.toDouble(), vxMirrored.toDouble())
        val angleTarget = atan2(dyTarget.toDouble(), dxTarget.toDouble())
        val rotDeg = Math.toDegrees(angleTarget - angleNatural).toFloat()

        val pivotPxX = sprite.pivotXFrac * drawW
        val pivotPxY = sprite.pivotYFrac * drawH

        withTransform({
            translate(ft.knuckle.x, ft.knuckle.y)
            rotate(rotDeg, pivot = Offset.Zero)
            scale(mirrorSign, 1f, pivot = Offset.Zero)
        }) {
            drawImage(
                image = sprite.image,
                dstOffset = IntOffset((-pivotPxX).roundToInt(), (-pivotPxY).roundToInt()),
                dstSize = IntSize(drawW.roundToInt().coerceAtLeast(1), drawH.roundToInt().coerceAtLeast(1)),
                alpha = skin.alpha,
                colorFilter = colorFilter
            )
        }

        // Key-strike bloom at fingertip
        if (ft.isPressed) {
            val bloomR = (knuckleSpanPx * 0.24f).coerceIn(12f, 24f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.50f), accent.copy(alpha = 0.44f), Color.Transparent),
                    center = ft.tipPos,
                    radius = bloomR
                ),
                radius = bloomR,
                center = ft.tipPos
            )
        }

        // Clean 1–5 finger badge
        if (showFingerNumbers || ft.isPressed) {
            val badgePos = Offset(
                lerp(ft.knuckle.x, ft.tipPos.x, 0.56f),
                lerp(ft.knuckle.y, ft.tipPos.y, 0.56f)
            )
            val r = (knuckleSpanPx * 0.115f).coerceIn(6.5f, 10.5f)
            drawCircle(
                color = if (ft.isPressed) accent else Color(0xCC111520),
                radius = r,
                center = badgePos
            )
            drawCircle(
                color = if (ft.isPressed) Color.White.copy(alpha = 0.90f) else accentHighlight.copy(alpha = 0.80f),
                radius = r,
                center = badgePos,
                style = Stroke(width = 1.1f)
            )
            if (showFingerNumbers && size.width >= 24f && size.height >= 24f) {
                val tx = badgePos.x - 3.0f
                val ty = badgePos.y - 5.6f
                if (tx in 0f..(size.width - 14f) && ty in 0f..(size.height - 14f)) {
                    drawText(
                        textMeasurer = textMeasurer,
                        text = "${ft.num}",
                        style = TextStyle(
                            fontFamily = StudioMonoFont,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (ft.isPressed) StudioBg else Color(0xFFF6F4EE)
                        ),
                        topLeft = Offset(tx, ty)
                    )
                }
            }
        }
    }

    // 2. Thumb beneath palm edge
    fingerTargets[1]?.let { drawFingerShadowAndSprite(it) }

    // 3. Palm + Wrist + Forearm photo sprite
    val palmW = rig.palm.widthRatioToFull * fullHandW
    val palmH = rig.palm.heightRatioToFull * fullHandH * palmVertScale
    val palmPivotPxX = rig.palm.pivotXFrac * palmW
    val palmPivotPxY = rig.palm.pivotYFrac * palmH
    withTransform({
        translate(palmPivotScreen.x, palmPivotScreen.y)
        rotate(palmTiltDeg, pivot = Offset.Zero)
        scale(mirrorSign, 1f, pivot = Offset.Zero)
    }) {
        drawImage(
            image = rig.palm.image,
            dstOffset = IntOffset((-palmPivotPxX).roundToInt(), (-palmPivotPxY).roundToInt()),
            dstSize = IntSize(palmW.roundToInt().coerceAtLeast(1), palmH.roundToInt().coerceAtLeast(1)),
            alpha = skin.alpha,
            colorFilter = colorFilter
        )
    }

    // Subtle L/R indicator wristband
    val cuffW = (knuckleSpanPx * 0.44f).coerceIn(20f, 38f)
    val cuffH = 5.5f
    if (wristCenter.y < size.height - 6f) {
        drawRoundRect(
            color = Color(0xCC0D1018),
            topLeft = Offset(wristCenter.x - cuffW * 0.5f - 1.5f, wristCenter.y - cuffH * 0.5f - 1.5f),
            size = Size(cuffW + 3f, cuffH + 3f),
            cornerRadius = CornerRadius(6f, 6f)
        )
        drawRoundRect(
            color = accent.copy(alpha = 0.90f),
            topLeft = Offset(wristCenter.x - cuffW * 0.5f, wristCenter.y - cuffH * 0.5f),
            size = Size(cuffW, cuffH),
            cornerRadius = CornerRadius(4f, 4f)
        )
    }

    // 4. Articulated Fingers 2..5 seamlessly overlapping MCP knuckles
    for (f in 2..5) {
        fingerTargets[f]?.let { drawFingerShadowAndSprite(it) }
    }
}

private fun DrawScope.drawPerspectiveWaterfallStage(
    proj: StageProjection,
    keys: List<KeyRect>,
    keyMap: Map<Int, KeyRect>,
    events: List<PlaybackNoteEvent>,
    measureTimelines: List<MeasureTimeline>,
    nowBeat: Double,
    waterfallSpeed: Float,
    handMode: HandPlaybackMode,
    transposeOffset: Int,
    sustainPedalDown: Boolean,
    textMeasurer: TextMeasurer
) {
    val feltY = proj.feltHorizonY()
    if (feltY <= 18f || size.width <= 24f) return

    val lookaheadBeats = (6.8 / waterfallSpeed.coerceIn(0.5f, 2.0f))

    val skyTL = proj.waterfallPoint(0f, 1f)
    val skyTR = proj.waterfallPoint(1f, 1f)
    val skyBR = proj.waterfallPoint(1f, 0f)
    val skyBL = proj.waterfallPoint(0f, 0f)
    val skyPath = Path().apply {
        moveTo(skyTL.x, skyTL.y)
        lineTo(skyTR.x, skyTR.y)
        lineTo(skyBR.x, skyBR.y)
        lineTo(skyBL.x, skyBL.y)
        close()
    }
    drawPath(
        path = skyPath,
        brush = Brush.verticalGradient(
            colors = listOf(Color(0xFF04070F), Color(0xFF0A1324).copy(alpha = 0.92f)),
            startY = 0f,
            endY = feltY
        )
    )

    // Subtle key channels & C-octave guide rails
    keys.forEach { key ->
        if (key.isBlack) {
            val tl = proj.waterfallPoint(key.xFraction, 1f)
            val tr = proj.waterfallPoint(key.xFraction + key.widthFraction, 1f)
            val br = proj.waterfallPoint(key.xFraction + key.widthFraction, 0f)
            val bl = proj.waterfallPoint(key.xFraction, 0f)
            val lane = Path().apply {
                moveTo(tl.x, tl.y)
                lineTo(tr.x, tr.y)
                lineTo(br.x, br.y)
                lineTo(bl.x, bl.y)
                close()
            }
            drawPath(lane, color = Color(0xFF020408).copy(alpha = 0.44f))
        } else if (key.midi % 12 == 0) {
            val topPt = proj.waterfallPoint(key.xFraction, 1f)
            val botPt = proj.waterfallPoint(key.xFraction, 0f)
            val isC4 = key.midi == 60
            drawLine(
                color = if (isC4) ChampagneGold.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.09f),
                start = topPt,
                end = botPt,
                strokeWidth = if (isC4) 1.4f else 0.8f
            )
        }
    }

    // Measure grid lines
    measureTimelines.forEach { tl ->
        val mEnd = tl.startBeatGlobal + tl.durationBeats
        if (mEnd < nowBeat - 0.4 || tl.startBeatGlobal > nowBeat + lookaheadBeats + 0.4) return@forEach

        val t = ((tl.startBeatGlobal - nowBeat) / lookaheadBeats).toFloat()
        if (t in 0.01f..0.98f) {
            val lPt = proj.waterfallPoint(0f, t)
            val rPt = proj.waterfallPoint(1f, t)
            drawLine(
                color = MuseBlueBright.copy(alpha = 0.16f),
                start = lPt,
                end = rPt,
                strokeWidth = 1.0f
            )
            val labelX = (lPt.x + 6f).coerceIn(0f, (size.width - 30f).coerceAtLeast(0f))
            val labelY = (lPt.y - 12f).coerceIn(2f, (feltY - 14f).coerceAtLeast(2f))
            if (size.width > 56f && feltY > 24f) {
                drawText(
                    textMeasurer = textMeasurer,
                    text = "M.${tl.measureNumber}",
                    style = TextStyle(
                        fontFamily = StudioMonoFont,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White.copy(alpha = 0.36f)
                    ),
                    topLeft = Offset(labelX, labelY)
                )
            }
        }
    }

    // Perspective glossy glass notes
    for (ev in events) {
        val allowed = when (handMode) {
            HandPlaybackMode.BOTH -> true
            HandPlaybackMode.RIGHT_ONLY -> ev.hand == Hand.RIGHT
            HandPlaybackMode.LEFT_ONLY -> ev.hand == Hand.LEFT
        }
        if (!allowed) continue

        val evEnd = ev.startBeatGlobal + ev.durationBeats
        if (evEnd < nowBeat || ev.startBeatGlobal > nowBeat + lookaheadBeats) continue

        val shiftedMidi = (ev.midiNumber + transposeOffset).coerceIn(21, 108)
        val keyRect = keyMap[shiftedMidi] ?: continue

        val tBot = ((ev.startBeatGlobal - nowBeat) / lookaheadBeats).toFloat().coerceIn(0f, 1f)
        val tTop = ((evEnd - nowBeat) / lookaheadBeats).toFloat().coerceIn(0f, 1f)
        if (tTop <= tBot && tBot >= 1f) continue

        val padNorm = keyRect.widthFraction * if (keyRect.isBlack) 0.10f else 0.12f
        val xLNorm = keyRect.xFraction + padNorm
        val xRNorm = keyRect.xFraction + keyRect.widthFraction - padNorm
        val effTopT = max(tTop, tBot + 0.036f).coerceAtMost(1f)

        val pTL = proj.waterfallPoint(xLNorm, effTopT)
        val pTR = proj.waterfallPoint(xRNorm, effTopT)
        val pBL = proj.waterfallPoint(xLNorm, tBot)
        val pBR = proj.waterfallPoint(xRNorm, tBot)

        val isStriking = ev.startBeatGlobal <= nowBeat && evEnd > nowBeat
        val baseColor = if (ev.hand == Hand.RIGHT) RightHandGold else LeftHandBlue
        val highlightColor = if (ev.hand == Hand.RIGHT) RightHandGoldHighlight else LeftHandBlueHighlight
        val deepShade = if (ev.hand == Hand.RIGHT) Color(0xFF9F6B17) else Color(0xFF1751AE)

        if (isStriking) {
            val hitCenter = Offset((pBL.x + pBR.x) * 0.5f, pBL.y)
            val bloomR = ((pBR.x - pBL.x) * 2.0f).coerceAtLeast(20f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.50f), highlightColor.copy(alpha = 0.48f), Color.Transparent),
                    center = hitCenter,
                    radius = bloomR
                ),
                radius = bloomR,
                center = hitCenter
            )
        }

        val notePath = Path().apply {
            val topMidX = (pTL.x + pTR.x) * 0.5f
            val botMidX = (pBL.x + pBR.x) * 0.5f
            val rT = ((pTR.x - pTL.x) * 0.25f).coerceIn(2f, 6f)
            val rB = ((pBR.x - pBL.x) * 0.25f).coerceIn(2f, 6f)
            moveTo(pTL.x, pTL.y + rT)
            quadraticTo(pTL.x, pTL.y, (pTL.x + rT).coerceAtMost(topMidX), pTL.y)
            lineTo((pTR.x - rT).coerceAtLeast(topMidX), pTR.y)
            quadraticTo(pTR.x, pTR.y, pTR.x, pTR.y + rT)
            lineTo(pBR.x, (pBR.y - rB).coerceAtLeast(pTR.y + rT))
            quadraticTo(pBR.x, pBR.y, (pBR.x - rB).coerceAtLeast(botMidX), pBR.y)
            lineTo((pBL.x + rB).coerceAtMost(botMidX), pBL.y)
            quadraticTo(pBL.x, pBL.y, pBL.x, (pBL.y - rB).coerceAtLeast(pTL.y + rT))
            close()
        }

        drawPath(
            path = notePath,
            brush = Brush.verticalGradient(
                colors = if (isStriking) {
                    listOf(highlightColor, Color.White.copy(alpha = 0.88f), highlightColor)
                } else {
                    listOf(deepShade, baseColor, highlightColor.copy(alpha = 0.94f))
                },
                startY = pTL.y,
                endY = pBL.y
            )
        )
        drawPath(
            path = notePath,
            color = highlightColor.copy(alpha = if (isStriking) 0.98f else 0.52f),
            style = Stroke(width = if (isStriking) 1.4f else 0.85f)
        )
        drawLine(
            color = (if (isStriking) Color.White else highlightColor).copy(alpha = 0.92f),
            start = Offset(pBL.x + 2f, pBL.y),
            end = Offset(pBR.x - 2f, pBR.y),
            strokeWidth = if (isStriking) 2.8f else 1.8f,
            cap = StrokeCap.Round
        )
    }

    if (sustainPedalDown) {
        val shH = (feltY * 0.14f).coerceIn(8f, 18f)
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, ChampagneGold.copy(alpha = 0.28f)),
                startY = feltY - shH,
                endY = feltY
            ),
            topLeft = Offset(skyBL.x, feltY - shH),
            size = Size((skyBR.x - skyBL.x).coerceAtLeast(1f), shH)
        )
    }
}

/**
 * Fallback smooth vector hand rendered briefly only while photographic bitmaps decode.
 */
private fun DrawScope.drawSculptedStudioHand(
    proj: StageProjection,
    hand: Hand,
    pose: SmoothedHandPose,
    pressedFingerToMidi: Map<Int, Int>,
    whiteKeyNormW: Float,
    skin: HandSkinPreset,
    accent: Color,
    accentHighlight: Color,
    showFingerNumbers: Boolean,
    textMeasurer: TextMeasurer
) {
    if (proj.width <= 24f || proj.height <= 24f) return
    val isLeft = hand == Hand.LEFT
    val mirrorSign = if (isLeft) -1f else 1f
    val cx = pose.centerXNorm

    val pLeftKey = proj.project(cx - whiteKeyNormW * 2.1f, 0.98f, 0.08f)
    val pRightKey = proj.project(cx + whiteKeyNormW * 2.1f, 0.98f, 0.08f)
    val palmSpanPx = abs(pRightKey.x - pLeftKey.x).coerceIn(48f, proj.width * 0.34f)
    val baseFingerW = (palmSpanPx * 0.19f).coerceIn(9f, 22f)

    val wristCenter = proj.project(cx + mirrorSign * whiteKeyNormW * 0.15f, 1.44f, 0.10f)
    val forearmEnd = proj.project(cx + mirrorSign * whiteKeyNormW * 0.22f, 1.92f, 0.08f)
    val palmCenter = proj.project(cx, 1.18f, 0.15f)

    val mcpCoords = mapOf(
        1 to (cx - mirrorSign * whiteKeyNormW * 1.45f to 1.24f),
        2 to (cx - mirrorSign * whiteKeyNormW * 1.05f to 1.04f),
        3 to (cx - mirrorSign * whiteKeyNormW * 0.25f to 1.01f),
        4 to (cx + mirrorSign * whiteKeyNormW * 0.58f to 1.04f),
        5 to (cx + mirrorSign * whiteKeyNormW * 1.38f to 1.09f)
    )
    val mcpScreen = mcpCoords.mapValues { (f, normPair) ->
        val hY = when (f) {
            1 -> 0.12f
            3 -> 0.175f
            2, 4 -> 0.165f
            else -> 0.145f
        }
        proj.project(normPair.first, normPair.second, hY)
    }

    val wristHalfW = palmSpanPx * 0.36f
    val forearmHalfW = palmSpanPx * 0.31f

    val shadowOffset = Offset(6f * mirrorSign, 10f)
    val shadowPalmPath = buildSmoothPalmPath(
        forearmEnd = forearmEnd + shadowOffset,
        wristCenter = wristCenter + shadowOffset,
        mcp2 = (mcpScreen[2] ?: palmCenter) + shadowOffset,
        mcp5 = (mcpScreen[5] ?: palmCenter) + shadowOffset,
        thumbBase = (mcpScreen[1] ?: palmCenter) + shadowOffset,
        wristHalfW = wristHalfW,
        forearmHalfW = forearmHalfW,
        mirrorSign = mirrorSign
    )
    drawPath(shadowPalmPath, color = Color.Black.copy(alpha = 0.26f * skin.alpha))

    fun drawSmoothFinger(fingerNum: Int, shadowOnly: Boolean) {
        val knuckle = mcpScreen[fingerNum] ?: return
        val press = pose.fingerPress[fingerNum].coerceIn(0f, 1f)
        val isPressed = pressedFingerToMidi.containsKey(fingerNum)
        val targetXNorm = if (pose.fingerTargetX[fingerNum] > 0f) pose.fingerTargetX[fingerNum] else cx
        val isBlack = pose.fingerTargetIsBlack[fingerNum]

        val activeDepthZ = when {
            fingerNum == 1 && isBlack -> 0.56f
            fingerNum == 1 -> 0.88f
            isBlack -> 0.45f
            fingerNum == 5 -> 0.82f
            else -> 0.74f
        }
        val hoverDepthZ = activeDepthZ + 0.03f
        val targetZ = lerp(hoverDepthZ, activeDepthZ, press)
        val targetY = lerp(0.085f, if (isBlack) 0.025f else -0.022f, press)
        val keyTarget = proj.project(targetXNorm, targetZ, targetY)

        val reachWeight = 0.52f + 0.48f * press
        val tipPos = Offset(
            lerp(knuckle.x + (keyTarget.x - knuckle.x) * 0.72f, keyTarget.x, reachWeight),
            lerp(knuckle.y - (knuckle.y - keyTarget.y) * 0.78f, keyTarget.y, reachWeight)
        )

        val archLift = (palmSpanPx * (0.14f - 0.05f * press)).coerceIn(5f, 18f)
        val midPos = Offset(
            lerp(knuckle.x, tipPos.x, 0.48f),
            lerp(knuckle.y, tipPos.y, 0.44f) - archLift
        )

        val fingerThickness = baseFingerW * when (fingerNum) {
            1 -> 1.12f
            3 -> 0.98f
            5 -> 0.84f
            else -> 0.94f
        }

        if (shadowOnly) {
            val lift = 4f + (1f - press) * 9f
            val sOff = Offset(lift * 0.55f, lift)
            val sPath = Path().apply {
                moveTo(knuckle.x + sOff.x, knuckle.y + sOff.y)
                quadraticTo(midPos.x + sOff.x, midPos.y + sOff.y, tipPos.x + sOff.x, tipPos.y + sOff.y)
            }
            drawPath(
                path = sPath,
                color = Color.Black.copy(alpha = (0.28f - 0.07f * press) * skin.alpha),
                style = Stroke(width = fingerThickness * 0.92f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            return
        }

        val fingerPath = buildTaperedFingerPath(
            base = knuckle,
            mid = midPos,
            tip = tipPos,
            baseRadius = fingerThickness * 0.55f,
            tipRadius = fingerThickness * 0.40f
        )

        val bodyBrush = Brush.linearGradient(
            colors = listOf(
                skin.highlightColor.copy(alpha = skin.alpha),
                skin.midColor.copy(alpha = skin.alpha),
                skin.shadowColor.copy(alpha = skin.alpha)
            ),
            start = midPos - Offset(fingerThickness * 0.45f, fingerThickness * 0.4f),
            end = tipPos + Offset(fingerThickness * 0.45f, fingerThickness * 0.4f)
        )
        drawPath(path = fingerPath, brush = bodyBrush)

        if (showFingerNumbers || isPressed) {
            val badgePos = Offset(
                lerp(knuckle.x, tipPos.x, 0.56f),
                lerp(knuckle.y, tipPos.y, 0.56f) - archLift * 0.45f
            )
            val r = (palmSpanPx * 0.088f).coerceIn(6.5f, 10.5f)
            drawCircle(
                color = if (isPressed) accent else Color(0xCC111520),
                radius = r,
                center = badgePos
            )
            if (showFingerNumbers && size.width >= 24f && size.height >= 24f) {
                val tx = badgePos.x - 3.0f
                val ty = badgePos.y - 5.6f
                if (tx in 0f..(size.width - 14f) && ty in 0f..(size.height - 14f)) {
                    drawText(
                        textMeasurer = textMeasurer,
                        text = "$fingerNum",
                        style = TextStyle(
                            fontFamily = StudioMonoFont,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isPressed) StudioBg else Color(0xFFF6F4EE)
                        ),
                        topLeft = Offset(tx, ty)
                    )
                }
            }
        }
    }

    drawSmoothFinger(1, shadowOnly = true)
    drawSmoothFinger(1, shadowOnly = false)

    val palmPath = buildSmoothPalmPath(
        forearmEnd = forearmEnd,
        wristCenter = wristCenter,
        mcp2 = mcpScreen[2] ?: palmCenter,
        mcp5 = mcpScreen[5] ?: palmCenter,
        thumbBase = mcpScreen[1] ?: palmCenter,
        wristHalfW = wristHalfW,
        forearmHalfW = forearmHalfW,
        mirrorSign = mirrorSign
    )

    val palmBrush = Brush.radialGradient(
        colors = listOf(
            skin.highlightColor.copy(alpha = skin.alpha),
            skin.midColor.copy(alpha = skin.alpha),
            skin.shadowColor.copy(alpha = skin.alpha)
        ),
        center = palmCenter - Offset(mirrorSign * palmSpanPx * 0.12f, palmSpanPx * 0.08f),
        radius = (palmSpanPx * 1.15f).coerceAtLeast(36f)
    )
    drawPath(path = palmPath, brush = palmBrush)

    for (f in 2..5) drawSmoothFinger(f, shadowOnly = true)
    for (f in 2..5) drawSmoothFinger(f, shadowOnly = false)
}

private fun buildSmoothPalmPath(
    forearmEnd: Offset,
    wristCenter: Offset,
    mcp2: Offset,
    mcp5: Offset,
    thumbBase: Offset,
    wristHalfW: Float,
    forearmHalfW: Float,
    mirrorSign: Float
): Path {
    val innerWrist = Offset(wristCenter.x - mirrorSign * wristHalfW, wristCenter.y)
    val outerWrist = Offset(wristCenter.x + mirrorSign * wristHalfW, wristCenter.y)
    val innerForearm = Offset(forearmEnd.x - mirrorSign * forearmHalfW, forearmEnd.y)
    val outerForearm = Offset(forearmEnd.x + mirrorSign * forearmHalfW, forearmEnd.y)

    val mcpMid = Offset(
        (mcp2.x + mcp5.x) * 0.5f,
        min(mcp2.y, mcp5.y) - 6f
    )
    val outerPalmEdge = Offset(
        mcp5.x + mirrorSign * 6f,
        lerp(mcp5.y, outerWrist.y, 0.38f)
    )
    val innerThumbWeb = Offset(
        lerp(thumbBase.x, mcp2.x, 0.45f),
        lerp(thumbBase.y, mcp2.y, 0.52f)
    )

    return Path().apply {
        moveTo(innerForearm.x, innerForearm.y)
        lineTo(innerWrist.x, innerWrist.y)
        quadraticTo(
            lerp(innerWrist.x, thumbBase.x, 0.72f),
            lerp(innerWrist.y, thumbBase.y, 0.55f),
            thumbBase.x,
            thumbBase.y
        )
        quadraticTo(innerThumbWeb.x, innerThumbWeb.y, mcp2.x, mcp2.y)
        quadraticTo(mcpMid.x, mcpMid.y, mcp5.x, mcp5.y)
        quadraticTo(outerPalmEdge.x, outerPalmEdge.y, outerWrist.x, outerWrist.y)
        lineTo(outerForearm.x, outerForearm.y)
        close()
    }
}

private fun buildTaperedFingerPath(
    base: Offset,
    mid: Offset,
    tip: Offset,
    baseRadius: Float,
    tipRadius: Float
): Path {
    val d1 = mid - base
    val len1 = hypot(d1.x.toDouble(), d1.y.toDouble()).toFloat().coerceAtLeast(1f)
    val n1 = Offset(-d1.y / len1, d1.x / len1)

    val d2 = tip - mid
    val len2 = hypot(d2.x.toDouble(), d2.y.toDouble()).toFloat().coerceAtLeast(1f)
    val n2 = Offset(-d2.y / len2, d2.x / len2)

    val midN = Offset((n1.x + n2.x) * 0.5f, (n1.y + n2.y) * 0.5f)
    val midNLen = hypot(midN.x.toDouble(), midN.y.toDouble()).toFloat().coerceAtLeast(0.01f)
    val nMid = Offset(midN.x / midNLen, midN.y / midNLen)
    val midRadius = (baseRadius + tipRadius) * 0.51f

    val dirTip = Offset(d2.x / len2, d2.y / len2)
    val tipCap = tip + dirTip * (tipRadius * 0.95f)

    val bL = base - n1 * baseRadius
    val bR = base + n1 * baseRadius
    val mL = mid - nMid * midRadius
    val mR = mid + nMid * midRadius
    val tL = tip - n2 * tipRadius
    val tR = tip + n2 * tipRadius

    return Path().apply {
        moveTo(bL.x, bL.y)
        quadraticTo(mL.x, mL.y, tL.x, tL.y)
        quadraticTo(tipCap.x - n2.x * tipRadius * 0.45f, tipCap.y - n2.y * tipRadius * 0.45f, tipCap.x, tipCap.y)
        quadraticTo(tipCap.x + n2.x * tipRadius * 0.45f, tipCap.y + n2.y * tipRadius * 0.45f, tR.x, tR.y)
        quadraticTo(mR.x, mR.y, bR.x, bR.y)
        quadraticTo(base.x - (d1.x / len1) * baseRadius * 0.4f, base.y - (d1.y / len1) * baseRadius * 0.4f, bL.x, bL.y)
        close()
    }
}

private fun DrawScope.drawPianoFallboard(proj: StageProjection, sustainPedalDown: Boolean) {
    val tl = proj.project(0f, -0.26f, 0.12f)
    val tr = proj.project(1f, -0.26f, 0.12f)
    val bl = proj.project(0f, 0.0f, 0.015f)
    val br = proj.project(1f, 0.0f, 0.015f)

    val fallboardPath = Path().apply {
        moveTo(tl.x, tl.y)
        lineTo(tr.x, tr.y)
        lineTo(br.x, br.y)
        lineTo(bl.x, bl.y)
        close()
    }
    drawPath(
        path = fallboardPath,
        brush = Brush.verticalGradient(
            colors = listOf(Color(0xFF0A0D14), Color(0xFF161A26), Color(0xFF0C0F16)),
            startY = tl.y,
            endY = bl.y
        )
    )
    val trimL = proj.project(0.015f, -0.04f, 0.042f)
    val trimR = proj.project(0.985f, -0.04f, 0.042f)
    drawLine(
        color = ChampagneGold.copy(alpha = if (sustainPedalDown) 0.85f else 0.45f),
        start = trimL,
        end = trimR,
        strokeWidth = if (sustainPedalDown) 2.0f else 1.4f
    )

    val feltBackL = proj.project(0f, -0.014f, 0.01f)
    val feltBackR = proj.project(1f, -0.014f, 0.01f)
    val feltFrontL = proj.project(0f, 0.014f, 0f)
    val feltFrontR = proj.project(1f, 0.014f, 0f)
    val feltPath = Path().apply {
        moveTo(feltBackL.x, feltBackL.y)
        lineTo(feltBackR.x, feltBackR.y)
        lineTo(feltFrontR.x, feltFrontR.y)
        lineTo(feltFrontL.x, feltFrontL.y)
        close()
    }
    drawPath(
        feltPath,
        color = if (sustainPedalDown) Color(0xFF8C1E2B) else Color(0xFF6B1822)
    )
}

private fun DrawScope.drawPerspectiveKeyboard(
    proj: StageProjection,
    keys: List<KeyRect>,
    activeMidiHands: Map<Int, Hand>,
    manualMidiKeys: Set<Int>,
    nextLeftMidis: Set<Int>,
    nextRightMidis: Set<Int>,
    showKeyNames: Boolean,
    textMeasurer: TextMeasurer
) {
    keys.filter { !it.isBlack }.forEach { key ->
        val hand = activeMidiHands[key.midi]
        val isManual = key.midi in manualMidiKeys
        val isPressed = hand != null || isManual
        val drop = if (isPressed) -0.044f else 0f

        val x0 = key.xFraction + key.widthFraction * 0.025f
        val x1 = key.xFraction + key.widthFraction * 0.975f

        val topL = proj.project(x0, 0.01f, drop)
        val topR = proj.project(x1, 0.01f, drop)
        val frontL = proj.project(x0, 1.0f, drop)
        val frontR = proj.project(x1, 1.0f, drop)

        val topColorStart = when {
            hand == Hand.RIGHT || isManual -> Color(0xFFFFF1CE)
            hand == Hand.LEFT -> Color(0xFFD9EEFF)
            else -> Color(0xFFEBE8E0)
        }
        val topColorEnd = when {
            hand == Hand.RIGHT || isManual -> RightHandGold
            hand == Hand.LEFT -> LeftHandBlue
            else -> Color(0xFFFCFBF8)
        }

        val keyFace = Path().apply {
            moveTo(topL.x, topL.y)
            lineTo(topR.x, topR.y)
            lineTo(frontR.x, frontR.y)
            lineTo(frontL.x, frontL.y)
            close()
        }
        drawPath(
            path = keyFace,
            brush = Brush.verticalGradient(
                colors = listOf(topColorStart, topColorEnd),
                startY = topL.y,
                endY = frontL.y
            )
        )
        drawPath(keyFace, color = Color(0xFF232735), style = Stroke(width = 0.95f))

        val lipHeight = if (isPressed) 0.032f else 0.068f
        val lipBotL = proj.project(x0, 1.0f, drop - lipHeight)
        val lipBotR = proj.project(x1, 1.0f, drop - lipHeight)
        val lipPath = Path().apply {
            moveTo(frontL.x, frontL.y)
            lineTo(frontR.x, frontR.y)
            lineTo(lipBotR.x, lipBotR.y)
            lineTo(lipBotL.x, lipBotL.y)
            close()
        }
        drawPath(
            path = lipPath,
            color = when {
                hand == Hand.RIGHT || isManual -> Color(0xFFA67C2E)
                hand == Hand.LEFT -> Color(0xFF235FA8)
                else -> Color(0xFFCCC7BA)
            }
        )
        drawPath(lipPath, color = Color(0xFF1F2330), style = Stroke(width = 0.8f))

        val isNextR = key.midi in nextRightMidis
        val isNextL = key.midi in nextLeftMidis
        if ((isNextR || isNextL) && !isPressed) {
            val glowColor = if (isNextR) RightHandGold else LeftHandBlue
            val c = proj.project((x0 + x1) * 0.5f, 0.85f, 0.002f)
            drawCircle(color = glowColor.copy(alpha = 0.28f), radius = 9f, center = c)
            drawCircle(color = glowColor, radius = 4.2f, center = c)
        }

        if (showKeyNames && key.midi % 12 == 0 && size.width >= 28f && size.height >= 28f) {
            val labelPos = proj.project((x0 + x1) * 0.5f, 0.91f, drop)
            val keyPx = abs(frontR.x - frontL.x)
            val lx = (labelPos.x - 8f).coerceIn(0f, (size.width - 18f).coerceAtLeast(0f))
            val ly = (labelPos.y - 10f).coerceIn(0f, (size.height - 14f).coerceAtLeast(0f))
            if (keyPx >= 14f) {
                drawText(
                    textMeasurer = textMeasurer,
                    text = midiNoteName(key.midi),
                    style = TextStyle(
                        fontFamily = StudioMonoFont,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isPressed) StudioBg else Color(0xFF636877)
                    ),
                    topLeft = Offset(lx, ly)
                )
            }
        }
    }

    keys.filter { it.isBlack }.forEach { key ->
        val hand = activeMidiHands[key.midi]
        val isManual = key.midi in manualMidiKeys
        val isPressed = hand != null || isManual
        val topH = if (isPressed) 0.015f else 0.052f
        val x0 = key.xFraction
        val x1 = key.xFraction + key.widthFraction
        val inset = key.widthFraction * 0.14f

        val baseBL = proj.project(x0, 0.01f, 0f)
        val baseBR = proj.project(x1, 0.01f, 0f)
        val baseFL = proj.project(x0, 0.62f, 0f)
        val baseFR = proj.project(x1, 0.62f, 0f)
        val basePath = Path().apply {
            moveTo(baseBL.x, baseBL.y)
            lineTo(baseBR.x, baseBR.y)
            lineTo(baseFR.x, baseFR.y)
            lineTo(baseFL.x, baseFL.y)
            close()
        }
        drawPath(basePath, color = Color(0xFF090B10))

        val topBL = proj.project(x0 + inset, 0.01f, topH)
        val topBR = proj.project(x1 - inset, 0.01f, topH)
        val topFL = proj.project(x0 + inset, 0.57f, topH)
        val topFR = proj.project(x1 - inset, 0.57f, topH)

        val bevelPath = Path().apply {
            moveTo(topFL.x, topFL.y)
            lineTo(topFR.x, topFR.y)
            lineTo(baseFR.x, baseFR.y)
            lineTo(baseFL.x, baseFL.y)
            close()
        }
        drawPath(
            path = bevelPath,
            color = when {
                hand == Hand.RIGHT || isManual -> Color(0xFF9F7A36)
                hand == Hand.LEFT -> Color(0xFF255C9E)
                else -> Color(0xFF1A1E28)
            }
        )

        val topPath = Path().apply {
            moveTo(topBL.x, topBL.y)
            lineTo(topBR.x, topBR.y)
            lineTo(topFR.x, topFR.y)
            lineTo(topFL.x, topFL.y)
            close()
        }
        val topFill = when {
            hand == Hand.RIGHT || isManual -> Brush.verticalGradient(listOf(RightHandGoldHighlight, RightHandGold))
            hand == Hand.LEFT -> Brush.verticalGradient(listOf(LeftHandBlueHighlight, LeftHandBlue))
            else -> Brush.verticalGradient(listOf(Color(0xFF343A4A), Color(0xFF171A24)))
        }
        drawPath(path = topPath, brush = topFill)
        drawPath(path = topPath, color = Color.White.copy(alpha = if (isPressed) 0.34f else 0.12f), style = Stroke(width = 0.8f))

        val isNextR = key.midi in nextRightMidis
        val isNextL = key.midi in nextLeftMidis
        if ((isNextR || isNextL) && !isPressed) {
            val glowColor = if (isNextR) RightHandGold else LeftHandBlue
            val c = proj.project((x0 + x1) * 0.5f, 0.45f, topH + 0.004f)
            drawCircle(color = glowColor.copy(alpha = 0.32f), radius = 7.5f, center = c)
            drawCircle(color = glowColor, radius = 3.5f, center = c)
        }
    }
}

private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
