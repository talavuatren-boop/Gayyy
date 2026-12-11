package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.example.audio.PlaybackEngine
import com.example.audio.PlaybackState
import com.example.data.repository.LoadedScoreContent
import com.example.music.model.Hand
import com.example.music.model.midiNoteName
import com.example.ui.hands.HandSkinPreset
import com.example.ui.hands.HandViewMode
import com.example.ui.hands.RealHandBitmapRig
import com.example.ui.hands.SmoothedHandPose
import com.example.ui.hands.drawRealisticPianoAndHandsStage
import com.example.ui.hands.hitTestPerspectiveKeyboard
import com.example.ui.hands.updateSmoothedHandPose
import com.example.ui.piano.KeyboardRangePreset
import com.example.ui.piano.PianoKeyboardGeometry
import com.example.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

@Composable
fun VirtualHandsScreen(
    activeContent: LoadedScoreContent?,
    playbackState: PlaybackState,
    playbackEngine: PlaybackEngine
) {
    val context = LocalContext.current
    val score = (activeContent as? LoadedScoreContent.Notation)?.score

    var handRig by remember { mutableStateOf<RealHandBitmapRig?>(null) }
    LaunchedEffect(context) {
        handRig = withContext(Dispatchers.Default) {
            RealHandBitmapRig.loadOrGet(context)
        }
    }

    var viewMode by remember { mutableStateOf(HandViewMode.MODE_3D) }
    var cameraPitchDeg by remember { mutableFloatStateOf(46f) }
    var skinPreset by remember { mutableStateOf(HandSkinPreset.WARM_NATURAL) }
    var rangePreset by remember { mutableStateOf(KeyboardRangePreset.COMPACT_49) }
    var showFingerNumbers by remember { mutableStateOf(true) }

    val keys = remember(rangePreset) {
        PianoKeyboardGeometry.buildKeys(rangePreset.minMidi, rangePreset.maxMidi)
    }
    val keyMap = remember(keys) { keys.associateBy { it.midi } }

    val events = remember(score) { score?.playbackEvents ?: emptyList() }
    val activeEvents = remember(events, playbackState.currentBeat) {
        events.filter {
            it.startBeatGlobal <= playbackState.currentBeat &&
                it.startBeatGlobal + it.durationBeats > playbackState.currentBeat
        }
    }
    val nextEvents = remember(events, playbackState.currentBeat) {
        val nextBeat = events.firstOrNull { it.startBeatGlobal > playbackState.currentBeat + 0.02 }?.startBeatGlobal
        if (nextBeat == null) emptyList() else events.filter { abs(it.startBeatGlobal - nextBeat) < 0.02 }
    }

    val transposeOffset = playbackState.transposeSemitones + playbackState.octaveShift * 12

    val leftFingerMidis = remember(activeEvents, playbackState.activeFingers, transposeOffset, rangePreset) {
        activeEvents.filter { it.hand == Hand.LEFT }.associate {
            (playbackState.activeFingers[it.noteId] ?: 3) to
                (it.midiNumber + transposeOffset).coerceIn(rangePreset.minMidi, rangePreset.maxMidi)
        }
    }
    val rightFingerMidis = remember(activeEvents, playbackState.activeFingers, transposeOffset, rangePreset) {
        activeEvents.filter { it.hand == Hand.RIGHT }.associate {
            (playbackState.activeFingers[it.noteId] ?: 3) to
                (it.midiNumber + transposeOffset).coerceIn(rangePreset.minMidi, rangePreset.maxMidi)
        }
    }

    val leftAnchorNotes = activeEvents.filter { it.hand == Hand.LEFT }.ifEmpty {
        nextEvents.filter { it.hand == Hand.LEFT }
    }
    val rightAnchorNotes = activeEvents.filter { it.hand == Hand.RIGHT }.ifEmpty {
        nextEvents.filter { it.hand == Hand.RIGHT }
    }
    val leftCenterMidi = leftAnchorNotes.map { it.midiNumber + transposeOffset }
        .average().takeIf { !it.isNaN() }?.toInt()
        ?: 48
    val rightCenterMidi = rightAnchorNotes.map { it.midiNumber + transposeOffset }
        .average().takeIf { !it.isNaN() }?.toInt()
        ?: 67

    val nextLeftMidis = remember(nextEvents, transposeOffset, rangePreset) {
        nextEvents.filter { it.hand == Hand.LEFT }
            .map { (it.midiNumber + transposeOffset).coerceIn(rangePreset.minMidi, rangePreset.maxMidi) }
            .toSet()
    }
    val nextRightMidis = remember(nextEvents, transposeOffset, rangePreset) {
        nextEvents.filter { it.hand == Hand.RIGHT }
            .map { (it.midiNumber + transposeOffset).coerceIn(rangePreset.minMidi, rangePreset.maxMidi) }
            .toSet()
    }

    val leftPose = remember(rangePreset) { SmoothedHandPose(48f) }
    val rightPose = remember(rangePreset) { SmoothedHandPose(67f) }
    var animTick by remember { mutableLongStateOf(0L) }

    val currentLeftCenter by rememberUpdatedState(
        leftCenterMidi.coerceIn(rangePreset.minMidi + 2, (rangePreset.maxMidi - 4).coerceAtLeast(rangePreset.minMidi))
    )
    val currentRightCenter by rememberUpdatedState(
        rightCenterMidi.coerceIn((rangePreset.minMidi + 4).coerceAtMost(rangePreset.maxMidi), rangePreset.maxMidi - 2)
    )
    val currentLeftFingers by rememberUpdatedState(leftFingerMidis)
    val currentRightFingers by rememberUpdatedState(rightFingerMidis)

    LaunchedEffect(keyMap, rangePreset) {
        var lastFrameNs = System.nanoTime()
        while (true) {
            withFrameNanos { nowNs ->
                val dt = ((nowNs - lastFrameNs) / 1_000_000_000f).coerceIn(0.004f, 0.05f)
                lastFrameNs = nowNs
                updateSmoothedHandPose(
                    pose = leftPose,
                    hand = Hand.LEFT,
                    targetCenterMidi = currentLeftCenter,
                    pressedFingerToMidi = currentLeftFingers,
                    keyMap = keyMap,
                    minMidi = rangePreset.minMidi,
                    maxMidi = rangePreset.maxMidi,
                    dtSec = dt
                )
                updateSmoothedHandPose(
                    pose = rightPose,
                    hand = Hand.RIGHT,
                    targetCenterMidi = currentRightCenter,
                    pressedFingerToMidi = currentRightFingers,
                    keyMap = keyMap,
                    minMidi = rangePreset.minMidi,
                    maxMidi = rangePreset.maxMidi,
                    dtSec = dt
                )
                animTick = nowNs
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioBg)
    ) {
        // MuseScore-style Toolbar & Finger Readouts
        Surface(
            color = StudioSurface,
            border = BorderStroke(1.dp, StudioBorder)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Outlined.PanTool, contentDescription = null, tint = MuseBlueBright, modifier = Modifier.size(18.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Virtual Pianist Hands · ${score?.title ?: "Active Score"}",
                            style = MaterialTheme.typography.titleSmall,
                            color = StudioTextPrimary
                        )
                        Text(
                            text = "Photorealistic articulated 10-finger kinematics synchronized with playback.",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioTextSecondary
                        )
                    }
                    Surface(
                        color = MuseBlueContainer,
                        border = BorderStroke(1.dp, MuseBlue.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            "SIMULATED FINGERING",
                            style = MaterialTheme.typography.labelSmall,
                            color = MuseBlueBright,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }

                // Controls strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HandViewMode.entries.forEach { mode ->
                        FilterChip(
                            selected = viewMode == mode,
                            onClick = { viewMode = mode },
                            label = { Text(mode.label) },
                            leadingIcon = if (mode == HandViewMode.MODE_3D) {
                                { Icon(Icons.Outlined.ViewInAr, contentDescription = null, modifier = Modifier.size(15.dp)) }
                            } else null,
                            modifier = Modifier.testTag("hands_mode_${mode.name.lowercase()}")
                        )
                    }

                    VerticalDivider(modifier = Modifier.height(20.dp), color = StudioBorder)

                    HandSkinPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = skinPreset == preset,
                            onClick = { skinPreset = preset },
                            label = { Text(preset.label) },
                            modifier = Modifier.testTag("hands_skin_${preset.name.lowercase()}")
                        )
                    }

                    VerticalDivider(modifier = Modifier.height(20.dp), color = StudioBorder)

                    listOf(
                        KeyboardRangePreset.PRACTICE_37,
                        KeyboardRangePreset.COMPACT_49,
                        KeyboardRangePreset.CENTER_61
                    ).forEach { rp ->
                        FilterChip(
                            selected = rangePreset == rp,
                            onClick = { rangePreset = rp },
                            label = { Text(rp.label) }
                        )
                    }

                    FilterChip(
                        selected = showFingerNumbers,
                        onClick = { showFingerNumbers = !showFingerNumbers },
                        label = { Text("1–5 Numbers") }
                    )
                }

                if (viewMode == HandViewMode.MODE_3D) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Camera Pitch ${cameraPitchDeg.toInt()}°",
                            style = MaterialTheme.typography.labelSmall,
                            color = StudioTextSecondary
                        )
                        Slider(
                            value = cameraPitchDeg,
                            onValueChange = { cameraPitchDeg = it },
                            valueRange = 28f..78f,
                            modifier = Modifier
                                .weight(1f)
                                .height(24.dp)
                                .testTag("hands_camera_angle_slider"),
                            colors = SliderDefaults.colors(
                                thumbColor = MuseBlueBright,
                                activeTrackColor = MuseBlue
                            )
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GuidanceReadoutChip(
                        title = "Left Hand",
                        notesText = activeEvents.filter { it.hand == Hand.LEFT }.joinToString(", ") {
                            val f = playbackState.activeFingers[it.noteId] ?: 3
                            "${midiNoteName(it.midiNumber)} (#$f)"
                        }.ifEmpty { "Resting" },
                        nextText = nextEvents.filter { it.hand == Hand.LEFT }.joinToString(", ") {
                            midiNoteName(it.midiNumber)
                        }.ifEmpty { "—" },
                        accent = LeftHandPurple,
                        modifier = Modifier.weight(1f)
                    )
                    GuidanceReadoutChip(
                        title = "Right Hand",
                        notesText = activeEvents.filter { it.hand == Hand.RIGHT }.joinToString(", ") {
                            val f = playbackState.activeFingers[it.noteId] ?: 3
                            "${midiNoteName(it.midiNumber)} (#$f)"
                        }.ifEmpty { "Resting" },
                        nextText = nextEvents.filter { it.hand == Hand.RIGHT }.joinToString(", ") {
                            midiNoteName(it.midiNumber)
                        }.ifEmpty { "—" },
                        accent = RightHandGold,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Photorealistic Piano + Human Hands Stage
        val textMeasurer = rememberTextMeasurer()
        val pointerToMidi = remember { mutableMapOf<PointerId, Int>() }

        DisposableEffect(Unit) {
            onDispose {
                val remaining = pointerToMidi.values.distinct()
                pointerToMidi.clear()
                remaining.forEach { playbackEngine.triggerManualKeyUp(it) }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("virtual_hands_stage_canvas")
                    .pointerInput(keys, viewMode, cameraPitchDeg) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                for (change in event.changes) {
                                    val pid = change.id
                                    val oldMidi = pointerToMidi[pid]
                                    if (change.pressed) {
                                        val hit = hitTestPerspectiveKeyboard(
                                            keys = keys,
                                            sx = change.position.x,
                                            sy = change.position.y,
                                            width = size.width.toFloat(),
                                            height = size.height.toFloat(),
                                            viewMode = viewMode,
                                            cameraPitchDeg = cameraPitchDeg
                                        )
                                        if (hit != oldMidi) {
                                            if (oldMidi != null) {
                                                pointerToMidi.remove(pid)
                                                if (oldMidi !in pointerToMidi.values) {
                                                    playbackEngine.triggerManualKeyUp(oldMidi)
                                                }
                                            }
                                            if (hit != null) {
                                                val alreadyHeld = hit in pointerToMidi.values
                                                pointerToMidi[pid] = hit
                                                if (!alreadyHeld) {
                                                    playbackEngine.triggerManualKeyDown(hit)
                                                }
                                            }
                                        }
                                    } else if (oldMidi != null) {
                                        pointerToMidi.remove(pid)
                                        if (oldMidi !in pointerToMidi.values) {
                                            playbackEngine.triggerManualKeyUp(oldMidi)
                                        }
                                    }
                                }
                            }
                        }
                    }
            ) {
                @Suppress("UNUSED_EXPRESSION")
                animTick
                drawRealisticPianoAndHandsStage(
                    keys = keys,
                    keyMap = keyMap,
                    activeMidiHands = playbackState.activeMidiHands,
                    manualMidiKeys = playbackState.manualMidiKeys,
                    nextLeftMidis = nextLeftMidis,
                    nextRightMidis = nextRightMidis,
                    leftPose = leftPose,
                    rightPose = rightPose,
                    leftFingerMidis = leftFingerMidis,
                    rightFingerMidis = rightFingerMidis,
                    handRig = handRig,
                    viewMode = viewMode,
                    cameraPitchDeg = cameraPitchDeg,
                    skinPreset = skinPreset,
                    showFingerNumbers = showFingerNumbers,
                    showKeyNames = true,
                    textMeasurer = textMeasurer
                )
            }

            if (handRig == null) {
                CircularProgressIndicator(
                    color = MuseBlueBright,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }

        // Bottom Transport Status Strip
        Surface(
            color = StudioSurface,
            border = BorderStroke(1.dp, StudioBorder)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = {
                        val prev = events.lastOrNull { it.startBeatGlobal < playbackState.currentBeat - 0.05 }
                        playbackEngine.seekToBeat(prev?.startBeatGlobal ?: 0.0)
                    },
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.testTag("hands_prev_note")
                ) {
                    Icon(Icons.Default.SkipPrevious, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Prev Note")
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalIconButton(onClick = { playbackEngine.rewind() }) {
                        Icon(Icons.Default.Replay, "Rewind")
                    }
                    FilledIconButton(
                        onClick = { playbackEngine.togglePlayPause() },
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = MuseBlue, contentColor = StudioTextPrimary),
                        modifier = Modifier.testTag("hands_play_pause")
                    ) {
                        Icon(if (playbackState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play or Pause")
                    }
                }

                OutlinedButton(
                    onClick = {
                        val next = events.firstOrNull { it.startBeatGlobal > playbackState.currentBeat + 0.05 }
                        if (next != null) playbackEngine.seekToBeat(next.startBeatGlobal)
                    },
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.testTag("hands_next_note")
                ) {
                    Text("Next Note")
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Default.SkipNext, null, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun GuidanceReadoutChip(
    title: String,
    notesText: String,
    nextText: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = StudioSurfaceElevated,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(6.dp)
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = accent)
            Text(notesText, style = MaterialTheme.typography.titleSmall, color = StudioTextPrimary, maxLines = 1)
            Text("Next: $nextText", style = MaterialTheme.typography.labelSmall, color = StudioTextMuted, maxLines = 1)
        }
    }
}
