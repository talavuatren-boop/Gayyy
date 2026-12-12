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
import androidx.compose.material.icons.outlined.WaterfallChart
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
import com.example.ui.components.ConcertPedalConsole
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.abs

private class LiveHandsFrameState {
    var leftFingerMidis: Map<Int, Int> = emptyMap()
    var rightFingerMidis: Map<Int, Int> = emptyMap()
    var nextLeftMidis: Set<Int> = emptySet()
    var nextRightMidis: Set<Int> = emptySet()
}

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
    var rangePreset by remember { mutableStateOf(KeyboardRangePreset.CENTER_61) }
    var showFingerNumbers by remember { mutableStateOf(true) }
    var showWaterfall by remember { mutableStateOf(true) }

    LaunchedEffect(score?.id) {
        val evs = score?.playbackEvents ?: return@LaunchedEffect
        val minM = evs.minOfOrNull { it.midiNumber } ?: 48
        val maxM = evs.maxOfOrNull { it.midiNumber } ?: 84
        rangePreset = when {
            minM < KeyboardRangePreset.CENTER_61.minMidi || maxM > KeyboardRangePreset.CENTER_61.maxMidi ->
                KeyboardRangePreset.FULL_88
            minM < KeyboardRangePreset.COMPACT_49.minMidi ->
                KeyboardRangePreset.CENTER_61
            else -> KeyboardRangePreset.COMPACT_49
        }
    }

    val keys = remember(rangePreset) {
        PianoKeyboardGeometry.buildKeys(rangePreset.minMidi, rangePreset.maxMidi)
    }
    val keyMap = remember(keys) { keys.associateBy { it.midi } }

    val events = remember(score) { score?.playbackEvents ?: emptyList() }
    val measureTimelines = remember(score) { score?.measureTimelines ?: emptyList() }
    val eventById = remember(events) { events.associateBy { it.noteId } }

    val transposeOffset = playbackState.transposeSemitones + playbackState.octaveShift * 12

    // Discrete GuidanceReadoutChip readout updates only when activeNoteIds or currentMeasureIndex changes
    val activeChipEvents = remember(playbackState.activeNoteIds, eventById) {
        playbackState.activeNoteIds.mapNotNull { eventById[it] }.sortedBy { it.midiNumber }
    }
    val nextChipEvents = remember(events, playbackState.activeNoteIds, playbackState.currentMeasureIndex, score?.id) {
        val refBeat = activeChipEvents.maxOfOrNull { it.startBeatGlobal }
            ?: score?.measureTimelines?.getOrNull(playbackState.currentMeasureIndex)?.startBeatGlobal
            ?: 0.0
        val nextBeat = events.firstOrNull { it.startBeatGlobal > refBeat + 0.02 }?.startBeatGlobal
        if (nextBeat == null) emptyList() else events.filter { abs(it.startBeatGlobal - nextBeat) < 0.02 }
    }

    val leftPose = remember(rangePreset) { SmoothedHandPose(48f) }
    val rightPose = remember(rangePreset) { SmoothedHandPose(67f) }
    val frameHolder = remember(rangePreset) { LiveHandsFrameState() }
    val liveBeatState = remember(score?.id) { mutableDoubleStateOf(playbackState.currentBeat) }
    val animTickState = remember { mutableLongStateOf(0L) }

    val latestState by rememberUpdatedState(playbackState)
    val latestEvents by rememberUpdatedState(events)
    val latestTranspose by rememberUpdatedState(transposeOffset)
    val latestRange by rememberUpdatedState(rangePreset)
    val beatProvider: () -> Double = remember(playbackEngine) {
        { playbackEngine.interpolatedBeat() }
    }

    LaunchedEffect(playbackState.currentBeat, playbackState.isPlaying) {
        if (!playbackState.isPlaying) {
            liveBeatState.doubleValue = playbackState.currentBeat
        }
    }

    // Smooth 60-120fps VSync kinematics & waterfall updater (zero top-level recomposition!)
    LaunchedEffect(keyMap, rangePreset, score?.id) {
        var lastFrameNs = System.nanoTime()
        while (isActive) {
            withFrameNanos { nowNs ->
                val dt = ((nowNs - lastFrameNs) / 1_000_000_000f).coerceIn(0.004f, 0.05f)
                lastFrameNs = nowNs

                val st = latestState
                val nowBeat = if (st.isPlaying) beatProvider() else st.currentBeat
                liveBeatState.doubleValue = nowBeat

                val evList = latestEvents
                val tOff = latestTranspose
                val rp = latestRange

                val liveActive = evList.filter {
                    it.startBeatGlobal <= nowBeat && it.startBeatGlobal + it.durationBeats > nowBeat
                }
                val nextBeat = evList.firstOrNull { it.startBeatGlobal > nowBeat + 0.02 }?.startBeatGlobal
                val liveNext = if (nextBeat == null) emptyList() else {
                    evList.filter { abs(it.startBeatGlobal - nextBeat) < 0.02 }
                }

                val lFingers = HashMap<Int, Int>(4)
                val rFingers = HashMap<Int, Int>(4)
                liveActive.forEach { ev ->
                    val f = st.activeFingers[ev.noteId] ?: 3
                    val m = (ev.midiNumber + tOff).coerceIn(rp.minMidi, rp.maxMidi)
                    if (ev.hand == Hand.LEFT) lFingers[f] = m else rFingers[f] = m
                }
                frameHolder.leftFingerMidis = lFingers
                frameHolder.rightFingerMidis = rFingers
                frameHolder.nextLeftMidis = liveNext.filter { it.hand == Hand.LEFT }
                    .map { (it.midiNumber + tOff).coerceIn(rp.minMidi, rp.maxMidi) }
                    .toSet()
                frameHolder.nextRightMidis = liveNext.filter { it.hand == Hand.RIGHT }
                    .map { (it.midiNumber + tOff).coerceIn(rp.minMidi, rp.maxMidi) }
                    .toSet()

                val leftAnchors = liveActive.filter { it.hand == Hand.LEFT }.ifEmpty {
                    liveNext.filter { it.hand == Hand.LEFT }
                }
                val rightAnchors = liveActive.filter { it.hand == Hand.RIGHT }.ifEmpty {
                    liveNext.filter { it.hand == Hand.RIGHT }
                }
                val lCenterRaw = leftAnchors.map { it.midiNumber + tOff }.average().takeIf { !it.isNaN() }?.toInt() ?: 48
                val rCenterRaw = rightAnchors.map { it.midiNumber + tOff }.average().takeIf { !it.isNaN() }?.toInt() ?: 67

                val leftMinBound = (rp.minMidi + 2).coerceAtMost(rp.maxMidi)
                val leftMaxBound = (rp.maxMidi - 4).coerceAtLeast(leftMinBound)
                val rightMinBound = (rp.minMidi + 4).coerceAtMost(rp.maxMidi)
                val rightMaxBound = (rp.maxMidi - 2).coerceAtLeast(rightMinBound)

                updateSmoothedHandPose(
                    pose = leftPose,
                    hand = Hand.LEFT,
                    targetCenterMidi = lCenterRaw.coerceIn(leftMinBound, leftMaxBound),
                    pressedFingerToMidi = lFingers,
                    keyMap = keyMap,
                    minMidi = rp.minMidi,
                    maxMidi = rp.maxMidi,
                    dtSec = dt
                )
                updateSmoothedHandPose(
                    pose = rightPose,
                    hand = Hand.RIGHT,
                    targetCenterMidi = rCenterRaw.coerceIn(rightMinBound, rightMaxBound),
                    pressedFingerToMidi = rFingers,
                    keyMap = keyMap,
                    minMidi = rp.minMidi,
                    maxMidi = rp.maxMidi,
                    dtSec = dt
                )
                animTickState.longValue = nowNs
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioBg)
    ) {
        // Sleek Obsidian Hands Header & Finger Readouts
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(StudioSurface)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 7.dp),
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
                            text = "10-finger kinematics & synchronized falling-note guide.",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioTextSecondary
                        )
                    }
                    Surface(
                        color = MuseBlueContainer,
                        border = BorderStroke(1.dp, MuseBlue.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(50)
                    ) {
                        Text(
                            "FINGERING GUIDE",
                            style = MaterialTheme.typography.labelSmall,
                            color = MuseBlueBright,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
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
                    FilterChip(
                        selected = showWaterfall,
                        onClick = { showWaterfall = !showWaterfall },
                        label = { Text("Waterfall") },
                        leadingIcon = {
                            Icon(Icons.Outlined.WaterfallChart, contentDescription = null, modifier = Modifier.size(15.dp))
                        },
                        modifier = Modifier.testTag("hands_waterfall_toggle")
                    )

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
                        KeyboardRangePreset.CENTER_61,
                        KeyboardRangePreset.FULL_88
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
                        notesText = activeChipEvents.filter { it.hand == Hand.LEFT }.joinToString(", ") {
                            val f = playbackState.activeFingers[it.noteId] ?: 3
                            "${midiNoteName(it.midiNumber)} (#$f)"
                        }.ifEmpty { "Resting" },
                        nextText = nextChipEvents.filter { it.hand == Hand.LEFT }.joinToString(", ") {
                            midiNoteName(it.midiNumber)
                        }.ifEmpty { "—" },
                        accent = LeftHandBlue,
                        modifier = Modifier.weight(1f)
                    )
                    GuidanceReadoutChip(
                        title = "Right Hand",
                        notesText = activeChipEvents.filter { it.hand == Hand.RIGHT }.joinToString(", ") {
                            val f = playbackState.activeFingers[it.noteId] ?: 3
                            "${midiNoteName(it.midiNumber)} (#$f)"
                        }.ifEmpty { "Resting" },
                        nextText = nextChipEvents.filter { it.hand == Hand.RIGHT }.joinToString(", ") {
                            midiNoteName(it.midiNumber)
                        }.ifEmpty { "—" },
                        accent = RightHandGold,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            HorizontalDivider(thickness = 0.6.dp, color = StudioBorder.copy(alpha = 0.5f))
        }

        // Photorealistic Piano + Perspective Waterfall + Human Hands Stage
        val textMeasurer = rememberTextMeasurer()
        val pointerToMidi = remember { mutableMapOf<PointerId, Int>() }

        LaunchedEffect(keys, viewMode) {
            if (pointerToMidi.isNotEmpty()) {
                val held = pointerToMidi.values.distinct()
                pointerToMidi.clear()
                held.forEach { playbackEngine.triggerManualKeyUp(it) }
            }
        }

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
                    .pointerInput(keys, viewMode, cameraPitchDeg, showWaterfall) {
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
                                            cameraPitchDeg = cameraPitchDeg,
                                            showWaterfall = showWaterfall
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
                animTickState.longValue
                val liveBeat = liveBeatState.doubleValue
                val st = latestState
                drawRealisticPianoAndHandsStage(
                    keys = keys,
                    keyMap = keyMap,
                    activeMidiHands = st.activeMidiHands,
                    manualMidiKeys = st.manualMidiKeys,
                    nextLeftMidis = frameHolder.nextLeftMidis,
                    nextRightMidis = frameHolder.nextRightMidis,
                    leftPose = leftPose,
                    rightPose = rightPose,
                    leftFingerMidis = frameHolder.leftFingerMidis,
                    rightFingerMidis = frameHolder.rightFingerMidis,
                    handRig = handRig,
                    viewMode = viewMode,
                    cameraPitchDeg = cameraPitchDeg,
                    skinPreset = skinPreset,
                    showFingerNumbers = showFingerNumbers,
                    showKeyNames = true,
                    textMeasurer = textMeasurer,
                    showWaterfall = showWaterfall,
                    waterfallEvents = events,
                    measureTimelines = measureTimelines,
                    currentBeat = liveBeat,
                    waterfallSpeed = st.waterfallSpeed,
                    handMode = st.handMode,
                    transposeOffset = transposeOffset,
                    sustainPedalDown = st.sustainPedal
                )
            }

            if (handRig == null) {
                CircularProgressIndicator(
                    color = MuseBlueBright,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }

        ConcertPedalConsole(
            softDown = playbackState.softPedal,
            sostenutoDown = playbackState.sostenutoPedal,
            sustainDown = playbackState.sustainPedal,
            fullPedalPiece = playbackState.fullPedalPiece,
            onToggleSoft = { playbackEngine.setSoftPedal(!playbackState.softPedal) },
            onToggleSostenuto = { playbackEngine.setSostenutoPedal(!playbackState.sostenutoPedal) },
            onToggleSustain = { playbackEngine.setSustainPedal(!playbackState.sustainPedal) },
            onToggleFullPedalPiece = { playbackEngine.setFullPedalPiece(!playbackState.fullPedalPiece) },
            compact = true,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )

        // Sleek Bottom Transport Strip
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(StudioSurface)
        ) {
            HorizontalDivider(thickness = 0.6.dp, color = StudioBorder.copy(alpha = 0.5f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = {
                        val cur = playbackEngine.interpolatedBeat()
                        val prev = events.lastOrNull { it.startBeatGlobal < cur - 0.05 }
                        playbackEngine.seekToBeat(prev?.startBeatGlobal ?: 0.0)
                    },
                    shape = RoundedCornerShape(12.dp),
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
                        val cur = playbackEngine.interpolatedBeat()
                        val next = events.firstOrNull { it.startBeatGlobal > cur + 0.05 }
                        if (next != null) playbackEngine.seekToBeat(next.startBeatGlobal)
                    },
                    shape = RoundedCornerShape(12.dp),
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
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = accent)
            Text(notesText, style = MaterialTheme.typography.titleSmall, color = StudioTextPrimary, maxLines = 1)
            Text("Next: $nextText", style = MaterialTheme.typography.labelSmall, color = StudioTextMuted, maxLines = 1)
        }
    }
}
