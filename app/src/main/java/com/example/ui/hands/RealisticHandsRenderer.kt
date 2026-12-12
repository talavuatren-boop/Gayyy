package com.example.ui.hands

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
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
import com.example.ui.theme.ChampagneGoldBright
import com.example.ui.theme.LeftHandBlue
import com.example.ui.theme.LeftHandBlueHighlight
import com.example.ui.theme.MuseBlueBright
import com.example.ui.theme.RightHandGold
import com.example.ui.theme.RightHandGoldHighlight
import com.example.ui.theme.StudioBg
import com.example.ui.theme.StudioMonoFont
import kotlin.math.*

enum class HandViewMode(val label: String) {
    MODE_3D("3D Pianist"),
    MODE_2D("2D Top")
}

enum class HandSkinPreset(
    val label: String,
    val alpha: Float,
    val brightnessOffset: Float,
    val contrastScale: Float
) {
    WARM_NATURAL("Natural", 1.0f, 0f, 1.0f),
    FAIR_IVORY("Fair", 1.0f, 22f, 0.96f),
    DEEP_BRONZE("Bronze", 1.0f, -38f, 1.06f),
    STUDIO_GHOST("Translucent", 0.68f, 4f, 0.98f);

    fun toColorFilter(): ColorFilter? {
        if (brightnessOffset == 0f && contrastScale == 1.0f) return null
        val s = contrastScale
        val b = brightnessOffset
        val matrix = ColorMatrix(
            floatArrayOf(
                s, 0f, 0f, 0f, b,
                0f, s, 0f, 0f, b * 0.92f,
                0f, 0f, s, 0f, b * 0.85f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        return ColorFilter.colorMatrix(matrix)
    }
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
        height * (0.39f - 0.14f * tiltNorm)
    } else {
        height * (0.28f - 0.17f * tiltNorm)
    }
    val frontY: Float = if (showWaterfall) {
        height * (0.76f - 0.05f * tiltNorm)
    } else {
        height * (0.64f - 0.04f * tiltNorm)
    }
    val elevPx: Float = height * (0.23f * (1f - 0.60f * tiltNorm) + 0.04f)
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
    handRig: RealHandBitmapRig?,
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
    if (w <= 8f || h <= 8f) return

    val proj = StageProjection(w, h, viewMode, cameraPitchDeg, showWaterfall)

    // 1. Concert Obsidian Stage Backdrop
    drawRect(
        brush = Brush.verticalGradient(
            listOf(Color(0xFF04060B), Color(0xFF0A0F1A), Color(0xFF090B11))
        )
    )

    // 2. Piano Fallboard + Crimson Felt Horizon (and sustain pedal resonance aura)
    drawPianoFallboard(proj, sustainPedalDown)

    // 3. Synchronized Perspective Waterfall Falling Notes cascading onto the Crimson Felt Line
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

    // 4. Perspective 3D White & Black Piano Keys with depression animation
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

    // 5. Photorealistic Articulated Human Hands over the keys
    val whiteKeyNormW = keys.firstOrNull { !it.isBlack }?.widthFraction ?: (1f / 28f)
    if (handRig != null) {
        drawPhotorealisticRiggedHand(
            proj = proj,
            rig = handRig,
            hand = Hand.LEFT,
            pose = leftPose,
            pressedFingerToMidi = leftFingerMidis,
            whiteKeyNormW = whiteKeyNormW,
            skin = skinPreset,
            accent = LeftHandBlue,
            showFingerNumbers = showFingerNumbers,
            textMeasurer = textMeasurer
        )
        drawPhotorealisticRiggedHand(
            proj = proj,
            rig = handRig,
            hand = Hand.RIGHT,
            pose = rightPose,
            pressedFingerToMidi = rightFingerMidis,
            whiteKeyNormW = whiteKeyNormW,
            skin = skinPreset,
            accent = RightHandGold,
            showFingerNumbers = showFingerNumbers,
            textMeasurer = textMeasurer
        )
    }

    // 6. Smooth Forearm Vignette along bottom edge so wrist/forearm boundary melts seamlessly into console
    val vigH = (h * 0.11f).coerceIn(14f, 44f)
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(Color.Transparent, Color(0xFF090B10).copy(alpha = 0.88f)),
            startY = h - vigH,
            endY = h
        ),
        topLeft = Offset(0f, h - vigH),
        size = Size(w, vigH)
    )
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
    if (feltY <= 14f) return

    val lookaheadBeats = (6.8 / waterfallSpeed.coerceIn(0.5f, 2.0f))

    // Subtle dark glass waterfall corridor matching piano perspective edges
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
            colors = listOf(Color(0xFF04060B), Color(0xFF0B1222).copy(alpha = 0.90f)),
            startY = 0f,
            endY = feltY
        )
    )

    // Perspective key lanes (black key shadows & C-octave guide rails + golden C4 guide)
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
            drawPath(lane, color = Color(0xFF030509).copy(alpha = 0.45f))
        } else if (key.midi % 12 == 0) {
            val topPt = proj.waterfallPoint(key.xFraction, 1f)
            val botPt = proj.waterfallPoint(key.xFraction, 0f)
            val isC4 = key.midi == 60
            drawLine(
                color = if (isC4) ChampagneGold.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.11f),
                start = topPt,
                end = botPt,
                strokeWidth = if (isC4) 1.4f else 0.9f
            )
        }
    }

    // Measure & Beat Grid lines in perspective
    measureTimelines.forEach { tl ->
        val mEnd = tl.startBeatGlobal + tl.durationBeats
        if (mEnd < nowBeat - 0.4 || tl.startBeatGlobal > nowBeat + lookaheadBeats + 0.4) return@forEach

        val t = ((tl.startBeatGlobal - nowBeat) / lookaheadBeats).toFloat()
        if (t in 0f..1f) {
            val lPt = proj.waterfallPoint(0f, t)
            val rPt = proj.waterfallPoint(1f, t)
            drawLine(
                color = MuseBlueBright.copy(alpha = 0.20f),
                start = lPt,
                end = rPt,
                strokeWidth = 1.1f
            )
            if (lPt.y in 12f..(feltY - 8f) && size.width > 48f) {
                drawText(
                    textMeasurer = textMeasurer,
                    text = "M.${tl.measureNumber}",
                    style = TextStyle(
                        fontFamily = StudioMonoFont,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White.copy(alpha = 0.44f)
                    ),
                    topLeft = Offset((lPt.x + 6f).coerceIn(0f, size.width - 28f), (lPt.y - 11f).coerceAtLeast(1f))
                )
            }
        }
    }

    // Perspective falling note capsules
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

        val padNorm = keyRect.widthFraction * if (keyRect.isBlack) 0.08f else 0.10f
        val xLNorm = keyRect.xFraction + padNorm
        val xRNorm = keyRect.xFraction + keyRect.widthFraction - padNorm
        val effTopT = max(tTop, tBot + 0.032f).coerceAtMost(1f)

        val pTL = proj.waterfallPoint(xLNorm, effTopT)
        val pTR = proj.waterfallPoint(xRNorm, effTopT)
        val pBL = proj.waterfallPoint(xLNorm, tBot)
        val pBR = proj.waterfallPoint(xRNorm, tBot)

        val isStriking = ev.startBeatGlobal <= nowBeat && evEnd > nowBeat
        val baseColor = if (ev.hand == Hand.RIGHT) RightHandGold else LeftHandBlue
        val highlightColor = if (ev.hand == Hand.RIGHT) RightHandGoldHighlight else LeftHandBlueHighlight
        val deepShade = if (ev.hand == Hand.RIGHT) Color(0xFF93671D) else Color(0xFF174EA8)

        if (isStriking) {
            val hitCenter = Offset((pBL.x + pBR.x) * 0.5f, pBL.y)
            val bloomR = ((pBR.x - pBL.x) * 1.85f).coerceAtLeast(18f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.52f), highlightColor.copy(alpha = 0.55f), Color.Transparent),
                    center = hitCenter,
                    radius = bloomR
                ),
                radius = bloomR,
                center = hitCenter
            )
        }

        val notePath = Path().apply {
            moveTo(pTL.x, pTL.y)
            lineTo(pTR.x, pTR.y)
            lineTo(pBR.x, pBR.y)
            lineTo(pBL.x, pBL.y)
            close()
        }
        drawPath(
            path = notePath,
            brush = Brush.horizontalGradient(
                colors = if (isStriking) {
                    listOf(highlightColor, Color.White.copy(alpha = 0.85f), baseColor)
                } else {
                    listOf(highlightColor.copy(alpha = 0.92f), baseColor, deepShade)
                },
                startX = pBL.x,
                endX = pBR.x
            )
        )
        drawPath(
            path = notePath,
            color = highlightColor.copy(alpha = if (isStriking) 0.98f else 0.50f),
            style = Stroke(width = if (isStriking) 1.4f else 0.85f)
        )
        // Luminous leading edge contacting keys
        drawLine(
            color = (if (isStriking) Color.White else highlightColor).copy(alpha = 0.92f),
            start = Offset(pBL.x + 1f, pBL.y),
            end = Offset(pBR.x - 1f, pBR.y),
            strokeWidth = if (isStriking) 2.8f else 1.8f
        )
    }

    // Sustain shimmer band along the crimson felt horizon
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

private fun DrawScope.drawPhotorealisticRiggedHand(
    proj: StageProjection,
    rig: RealHandBitmapRig,
    hand: Hand,
    pose: SmoothedHandPose,
    pressedFingerToMidi: Map<Int, Int>,
    whiteKeyNormW: Float,
    skin: HandSkinPreset,
    accent: Color,
    showFingerNumbers: Boolean,
    textMeasurer: TextMeasurer
) {
    if (proj.width <= 8f || proj.height <= 8f) return
    val isLeft = hand == Hand.LEFT
    val mirrorSign = if (isLeft) -1f else 1f
    val cx = pose.centerXNorm

    val pLeftKey = proj.project(cx - whiteKeyNormW * 2.5f, 1.15f, 0.14f)
    val pRightKey = proj.project(cx + whiteKeyNormW * 2.5f, 1.15f, 0.14f)
    val fiveKeysPx = abs(pRightKey.x - pLeftKey.x).coerceAtLeast(64f)

    val fullW = (fiveKeysPx / 0.583f)
    val wristPos = proj.project(cx, 1.56f, 0.13f)
    val knucklePos = proj.project(cx, 1.16f, 0.19f)
    val wristToKnucklePx = abs(wristPos.y - knucklePos.y).coerceAtLeast(30f)
    val fullH = (wristToKnucklePx / 0.322f).coerceIn(fullW * 0.72f, (fullW / rig.fullAspect) * 1.15f)

    val skinFilter = skin.toColorFilter()
    val shadowFilter = ColorFilter.tint(Color.Black.copy(alpha = 0.34f * skin.alpha))

    val palmW = fullW * rig.palm.widthRatioToFull
    val palmH = fullH * rig.palm.heightRatioToFull
    val palmOriginX = knucklePos.x - palmW * rig.palm.tipXFrac
    val palmOriginY = knucklePos.y - palmH * rig.palm.tipYFrac

    fun fullUvToScreen(u: Float, v: Float): Offset {
        val dxFromCenter = (u - 0.505f) * fullW * mirrorSign
        val dyFromKnuckle = (v - 0.398f) * fullH
        return Offset(knucklePos.x + dxFromCenter, knucklePos.y + dyFromKnuckle)
    }

    // 1. Cast drop shadow of Palm + Wrist onto keys/desk
    withTransform({
        translate(left = 8f, top = 12f)
        if (isLeft) scale(scaleX = -1f, scaleY = 1f, pivot = Offset(knucklePos.x, knucklePos.y))
    }) {
        drawImage(
            image = rig.palm.image,
            dstOffset = IntOffset(palmOriginX.roundToInt(), palmOriginY.roundToInt()),
            dstSize = IntSize(palmW.roundToInt().coerceAtLeast(1), palmH.roundToInt().coerceAtLeast(1)),
            alpha = 0.35f * skin.alpha,
            colorFilter = shadowFilter
        )
    }

    fun drawArticulatedFingerSprite(fingerNum: Int) {
        val sprite = rig.fingerParts[fingerNum] ?: return
        val uv = rig.knuckleAnchorInFull[fingerNum] ?: return
        val knuckleScreen = fullUvToScreen(uv.first, uv.second)

        val fW = fullW * sprite.widthRatioToFull
        val fH = fullH * sprite.heightRatioToFull
        val pivotLocalX = fW * sprite.pivotXFrac
        val pivotLocalY = fH * sprite.pivotYFrac
        val tipLocalX = fW * sprite.tipXFrac
        val tipLocalY = fH * sprite.tipYFrac

        val natDx = (tipLocalX - pivotLocalX) * mirrorSign
        val natDy = tipLocalY - pivotLocalY
        val natLen = hypot(natDx.toDouble(), natDy.toDouble()).toFloat().coerceAtLeast(8f)
        val natAngleRad = atan2(natDy.toDouble(), natDx.toDouble()).toFloat()

        val press = pose.fingerPress[fingerNum].coerceIn(0f, 1f)
        val isActivelyPressed = pressedFingerToMidi.containsKey(fingerNum)
        val targetXNorm = if (pose.fingerTargetX[fingerNum] > 0f) pose.fingerTargetX[fingerNum] else cx
        val isBlack = pose.fingerTargetIsBlack[fingerNum]

        val activeDepthZ = when {
            fingerNum == 1 && isBlack -> 0.54f
            fingerNum == 1 -> 0.88f
            isBlack -> 0.43f
            fingerNum == 5 -> 0.83f
            else -> 0.76f
        }
        val hoverDepthZ = activeDepthZ + 0.04f
        val targetZ = lerp(hoverDepthZ, activeDepthZ, press)
        val targetY = lerp(0.11f, if (isBlack) 0.022f else -0.028f, press)
        val projectedTarget = proj.project(targetXNorm, targetZ, targetY)

        val restTip = Offset(knuckleScreen.x + natDx, knuckleScreen.y + natDy)
        val desiredTip = Offset(
            lerp(restTip.x, projectedTarget.x, 0.55f + 0.45f * press),
            lerp(restTip.y, projectedTarget.y, 0.35f + 0.65f * press)
        )

        val tgtDx = desiredTip.x - knuckleScreen.x
        val tgtDy = desiredTip.y - knuckleScreen.y
        val tgtLen = hypot(tgtDx.toDouble(), tgtDy.toDouble()).toFloat().coerceAtLeast(8f)
        val tgtAngleRad = atan2(tgtDy.toDouble(), tgtDx.toDouble()).toFloat()

        var deltaAngleDeg = ((tgtAngleRad - natAngleRad) * 180.0 / PI).toFloat()
        while (deltaAngleDeg > 180f) deltaAngleDeg -= 360f
        while (deltaAngleDeg < -180f) deltaAngleDeg += 360f
        deltaAngleDeg = deltaAngleDeg.coerceIn(-28f, 28f)

        val lengthScale = ((tgtLen / natLen) * (1f - 0.11f * press)).coerceIn(0.68f, 1.24f)
        val shadowLift = 4f + (1f - press) * 11f

        withTransform({
            translate(left = shadowLift * 0.65f, top = shadowLift)
            rotate(degrees = deltaAngleDeg, pivot = knuckleScreen)
            scale(
                scaleX = mirrorSign,
                scaleY = lengthScale,
                pivot = knuckleScreen
            )
        }) {
            val drawLeft = knuckleScreen.x - pivotLocalX
            val drawTop = knuckleScreen.y - pivotLocalY
            drawImage(
                image = sprite.image,
                dstOffset = IntOffset(drawLeft.roundToInt(), drawTop.roundToInt()),
                dstSize = IntSize(fW.roundToInt().coerceAtLeast(1), fH.roundToInt().coerceAtLeast(1)),
                alpha = (0.36f - 0.08f * press) * skin.alpha,
                colorFilter = shadowFilter
            )
        }

        withTransform({
            rotate(degrees = deltaAngleDeg, pivot = knuckleScreen)
            scale(
                scaleX = mirrorSign,
                scaleY = lengthScale,
                pivot = knuckleScreen
            )
        }) {
            val drawLeft = knuckleScreen.x - pivotLocalX
            val drawTop = knuckleScreen.y - pivotLocalY
            drawImage(
                image = sprite.image,
                dstOffset = IntOffset(drawLeft.roundToInt(), drawTop.roundToInt()),
                dstSize = IntSize(fW.roundToInt().coerceAtLeast(1), fH.roundToInt().coerceAtLeast(1)),
                alpha = skin.alpha,
                colorFilter = skinFilter
            )
        }

        if (isActivelyPressed) {
            val bloomR = (fullW * 0.065f).coerceIn(12f, 22f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.45f), accent.copy(alpha = 0.42f), Color.Transparent),
                    center = desiredTip,
                    radius = bloomR
                ),
                radius = bloomR,
                center = desiredTip
            )
        }
        if (showFingerNumbers || isActivelyPressed) {
            val badgePos = Offset(
                lerp(knuckleScreen.x, desiredTip.x, 0.56f),
                lerp(knuckleScreen.y, desiredTip.y, 0.56f)
            )
            val r = (fullW * 0.032f).coerceIn(6.5f, 10.5f)
            drawCircle(
                color = if (isActivelyPressed) accent else Color(0xC211141C),
                radius = r,
                center = badgePos
            )
            drawCircle(
                color = if (isActivelyPressed) Color.White.copy(alpha = 0.90f) else accent.copy(alpha = 0.85f),
                radius = r,
                center = badgePos,
                style = Stroke(width = 1.2f)
            )
            if (showFingerNumbers && size.width >= 24f && size.height >= 24f) {
                val tx = badgePos.x - 3.1f
                val ty = badgePos.y - 5.8f
                if (tx in 0f..(size.width - 14f) && ty in 0f..(size.height - 14f)) {
                    drawText(
                        textMeasurer = textMeasurer,
                        text = "$fingerNum",
                        style = TextStyle(
                            fontFamily = StudioMonoFont,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isActivelyPressed) StudioBg else Color(0xFFF6F4EE)
                        ),
                        topLeft = Offset(tx, ty)
                    )
                }
            }
        }
    }

    // 2. Thumb underneath palm edge
    drawArticulatedFingerSprite(1)

    // 3. Sculpted photorealistic Palm + Wrist + Forearm
    withTransform({
        if (isLeft) scale(scaleX = -1f, scaleY = 1f, pivot = Offset(knucklePos.x, knucklePos.y))
    }) {
        drawImage(
            image = rig.palm.image,
            dstOffset = IntOffset(palmOriginX.roundToInt(), palmOriginY.roundToInt()),
            dstSize = IntSize(palmW.roundToInt().coerceAtLeast(1), palmH.roundToInt().coerceAtLeast(1)),
            alpha = skin.alpha,
            colorFilter = skinFilter
        )
    }

    // Sleek rounded capsule wrist badge pill
    val cuffPos = fullUvToScreen(0.515f, 0.72f)
    val cuffW = (fullW * 0.16f).coerceIn(20f, 38f)
    val cuffH = 6.5f
    if (cuffPos.y < size.height - 4f) {
        drawRoundRect(
            color = Color(0xCC0D1018),
            topLeft = Offset(cuffPos.x - cuffW * 0.5f - 1.5f, cuffPos.y - cuffH * 0.5f - 1.5f),
            size = Size(cuffW + 3f, cuffH + 3f),
            cornerRadius = CornerRadius(6f, 6f)
        )
        drawRoundRect(
            color = accent.copy(alpha = 0.92f),
            topLeft = Offset(cuffPos.x - cuffW * 0.5f, cuffPos.y - cuffH * 0.5f),
            size = Size(cuffW, cuffH),
            cornerRadius = CornerRadius(4f, 4f)
        )
    }

    // 4. Fingers 2..5 smoothly seated onto the MCP knuckles
    for (f in 2..5) {
        drawArticulatedFingerSprite(f)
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
            colors = listOf(Color(0xFF0B0D13), Color(0xFF171A24), Color(0xFF0E1017)),
            startY = tl.y,
            endY = bl.y
        )
    )
    // Champagne Gold concert brass pinstripe on fallboard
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
        val drop = if (isPressed) -0.042f else 0f

        val x0 = key.xFraction + key.widthFraction * 0.02f
        val x1 = key.xFraction + key.widthFraction * 0.98f

        val topL = proj.project(x0, 0.01f, drop)
        val topR = proj.project(x1, 0.01f, drop)
        val frontL = proj.project(x0, 1.0f, drop)
        val frontR = proj.project(x1, 1.0f, drop)

        val topColorStart = when {
            hand == Hand.RIGHT || isManual -> Color(0xFFF6E2B3)
            hand == Hand.LEFT -> Color(0xFFC7E0FF)
            else -> Color(0xFFECE9E0)
        }
        val topColorEnd = when {
            hand == Hand.RIGHT || isManual -> RightHandGold
            hand == Hand.LEFT -> LeftHandBlue
            else -> Color(0xFFFAF8F2)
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
        drawPath(keyFace, color = Color(0xFF2B2E3A), style = Stroke(width = 1f))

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
                hand == Hand.RIGHT || isManual -> Color(0xFFA8833D)
                hand == Hand.LEFT -> Color(0xFF2B67B0)
                else -> Color(0xFFC4BFB4)
            }
        )
        drawPath(lipPath, color = Color(0xFF22242E), style = Stroke(width = 0.8f))

        val isNextR = key.midi in nextRightMidis
        val isNextL = key.midi in nextLeftMidis
        if ((isNextR || isNextL) && !isPressed) {
            val glowColor = if (isNextR) RightHandGold else LeftHandBlue
            val c = proj.project((x0 + x1) * 0.5f, 0.85f, 0.002f)
            drawCircle(color = glowColor.copy(alpha = 0.30f), radius = 10f, center = c)
            drawCircle(color = glowColor, radius = 4.5f, center = c)
        }

        if (showKeyNames && key.midi % 12 == 0) {
            val labelPos = proj.project((x0 + x1) * 0.5f, 0.91f, drop)
            val keyPx = abs(frontR.x - frontL.x)
            val lx = labelPos.x - 8f
            val ly = labelPos.y - 10f
            if (keyPx >= 14f && lx in 0f..(size.width - 16f) && ly in 0f..(size.height - 12f)) {
                drawText(
                    textMeasurer = textMeasurer,
                    text = midiNoteName(key.midi),
                    style = TextStyle(
                        fontFamily = StudioMonoFont,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isPressed) StudioBg else Color(0xFF6B6E7A)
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
        drawPath(basePath, color = Color(0xFF0A0B0F))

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
                else -> Color(0xFF1A1C24)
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
            hand == Hand.RIGHT || isManual -> Brush.verticalGradient(listOf(Color(0xFFDFBE76), RightHandGold))
            hand == Hand.LEFT -> Brush.verticalGradient(listOf(Color(0xFF8CC2FF), LeftHandBlue))
            else -> Brush.verticalGradient(listOf(Color(0xFF333642), Color(0xFF181A22)))
        }
        drawPath(path = topPath, brush = topFill)
        drawPath(path = topPath, color = Color.White.copy(alpha = if (isPressed) 0.30f else 0.09f), style = Stroke(width = 0.8f))

        val isNextR = key.midi in nextRightMidis
        val isNextL = key.midi in nextLeftMidis
        if ((isNextR || isNextL) && !isPressed) {
            val glowColor = if (isNextR) RightHandGold else LeftHandBlue
            val c = proj.project((x0 + x1) * 0.5f, 0.45f, topH + 0.004f)
            drawCircle(color = glowColor.copy(alpha = 0.35f), radius = 8f, center = c)
            drawCircle(color = glowColor, radius = 3.8f, center = c)
        }
    }
}

private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
