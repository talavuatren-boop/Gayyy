package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audio.HandPlaybackMode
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VirtualHandsScreen(
    activeContent: LoadedScoreContent?,
    playbackState: PlaybackState,
    playbackEngine: PlaybackEngine
) {
    val score = (activeContent as? LoadedScoreContent.Notation)?.score
    val context = LocalContext.current
    val handRig by produceState<RealHandBitmapRig?>(initialValue = null, context) {
        value = withContext(Dispatchers.Default) {
            RealHandBitmapRig.loadOrGet(context)
        }
    }

    var viewMode by remember { mutableStateOf(HandViewMode.MODE_3D) }
    var cameraPitchDeg by remember { mutableFloatStateOf(46f) }
    var skinPreset by remember { mutableStateOf(HandSkinPreset.WARM_NATURAL) }
    var rangePreset by remember { mutableStateOf(KeyboardRangePreset.CENTER_61) }
    var showFingerNumbers by remember { mutableStateOf(true) }
    var showWaterfall by remember { mutableStateOf(true) }
    var showSettingsSheet by remember { mutableStateOf(false) }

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

    val activeChipEvents = remember(playbackState.activeNoteIds, eventById) {
        playbackState.activeNoteIds.mapNotNull { eventById[it] }.sortedBy { it.midiNumber }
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

    // Smooth 60-120fps VSync kinematics & waterfall updater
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
        // Slim Modern Floating Bar: Live LH / RH Notes + Settings Button
        Surface(
            color = StudioSurface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HandLiveNotePill(
                        label = "LH",
                        notes = activeChipEvents.filter { it.hand == Hand.LEFT }.joinToString(" ") {
                            midiNoteName(it.midiNumber)
                        }.ifEmpty { "—" },
                        accent = LeftHandBlue,
                        modifier = Modifier.weight(1f)
                    )
                    HandLiveNotePill(
                        label = "RH",
                        notes = activeChipEvents.filter { it.hand == Hand.RIGHT }.joinToString(" ") {
                            midiNoteName(it.midiNumber)
                        }.ifEmpty { "—" },
                        accent = RightHandGold,
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        color = if (showSettingsSheet) MuseBlue.copy(alpha = 0.22f) else StudioSurfaceElevated,
                        border = BorderStroke(
                            1.dp,
                            if (showSettingsSheet) MuseBlue.copy(alpha = 0.6f) else StudioBorder.copy(alpha = 0.6f)
                        ),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable { showSettingsSheet = true }
                            .testTag("hands_settings_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                Icons.Outlined.Settings,
                                contentDescription = "Hands settings",
                                tint = if (showSettingsSheet) MuseBlueBright else StudioTextPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                "Settings",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (showSettingsSheet) MuseBlueBright else StudioTextPrimary
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = 0.6.dp, color = StudioBorder.copy(alpha = 0.55f))
            }
        }

        // Spacious Sculpted Hands + Perspective Waterfall + Keybed Stage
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

        Canvas(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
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
                sustainPedalDown = st.sustainPedal || st.fullPedalPiece
            )
        }

        // Sleek Minimal Bottom Transport Bar
        Surface(
            color = StudioSurface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(thickness = 0.6.dp, color = StudioBorder.copy(alpha = 0.55f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
                        onClick = {
                            val cur = playbackEngine.interpolatedBeat()
                            val prev = events.lastOrNull { it.startBeatGlobal < cur - 0.05 }
                            playbackEngine.seekToBeat(prev?.startBeatGlobal ?: 0.0)
                        },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = StudioSurfaceElevated,
                            contentColor = StudioTextPrimary
                        ),
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("hands_prev_note")
                    ) {
                        Icon(Icons.Default.SkipPrevious, null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Prev", style = MaterialTheme.typography.labelMedium)
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalIconButton(
                            onClick = { playbackEngine.rewind() },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = StudioSurfaceElevated,
                                contentColor = StudioTextPrimary
                            ),
                            modifier = Modifier.size(38.dp)
                        ) {
                            Icon(Icons.Default.Replay, "Rewind", modifier = Modifier.size(18.dp))
                        }
                        FilledIconButton(
                            onClick = { playbackEngine.togglePlayPause() },
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MuseBlue,
                                contentColor = StudioTextPrimary
                            ),
                            modifier = Modifier
                                .size(44.dp)
                                .testTag("hands_play_pause")
                        ) {
                            Icon(
                                if (playbackState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                "Play or Pause",
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    FilledTonalButton(
                        onClick = {
                            val cur = playbackEngine.interpolatedBeat()
                            val next = events.firstOrNull { it.startBeatGlobal > cur + 0.05 }
                            if (next != null) playbackEngine.seekToBeat(next.startBeatGlobal)
                        },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = StudioSurfaceElevated,
                            contentColor = StudioTextPrimary
                        ),
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("hands_next_note")
                    ) {
                        Text("Next", style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Default.SkipNext, null, modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
    }

    if (showSettingsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSettingsSheet = false },
            containerColor = StudioSurface,
            contentColor = StudioTextPrimary,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = { BottomSheetDefaults.DragHandle(color = StudioBorder) }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "Hands & Stage Settings",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = StudioTextPrimary
                )

                SettingsSectionCard(title = "Stage & Camera") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Falling Note Waterfall", style = MaterialTheme.typography.bodyMedium, color = StudioTextPrimary)
                        Switch(
                            checked = showWaterfall,
                            onCheckedChange = { showWaterfall = it },
                            modifier = Modifier.testTag("hands_waterfall_toggle")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("1–5 Finger Numbers", style = MaterialTheme.typography.bodyMedium, color = StudioTextPrimary)
                        Switch(
                            checked = showFingerNumbers,
                            onCheckedChange = { showFingerNumbers = it }
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HandViewMode.entries.forEach { mode ->
                            FilterChip(
                                selected = viewMode == mode,
                                onClick = { viewMode = mode },
                                shape = RoundedCornerShape(50),
                                label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("hands_mode_${mode.name.lowercase()}")
                            )
                        }
                    }

                    if (viewMode == HandViewMode.MODE_3D) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Pitch ${cameraPitchDeg.toInt()}°",
                                style = MaterialTheme.typography.labelSmall,
                                color = StudioTextSecondary
                            )
                            Slider(
                                value = cameraPitchDeg,
                                onValueChange = { cameraPitchDeg = it },
                                valueRange = 28f..78f,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(26.dp)
                                    .testTag("hands_camera_angle_slider"),
                                colors = SliderDefaults.colors(
                                    thumbColor = MuseBlueBright,
                                    activeTrackColor = MuseBlue
                                )
                            )
                        }
                    }
                }

                SettingsSectionCard(title = "Hand Style & Keyboard") {
                    Text("Hand Finish", style = MaterialTheme.typography.labelSmall, color = StudioTextSecondary)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        HandSkinPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = skinPreset == preset,
                                onClick = { skinPreset = preset },
                                shape = RoundedCornerShape(50),
                                label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("hands_skin_${preset.name.lowercase()}")
                            )
                        }
                    }

                    Text("Keyboard Range", style = MaterialTheme.typography.labelSmall, color = StudioTextSecondary)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        KeyboardRangePreset.entries.forEach { rp ->
                            FilterChip(
                                selected = rangePreset == rp,
                                onClick = { rangePreset = rp },
                                shape = RoundedCornerShape(50),
                                label = { Text(rp.label, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }

                    Text("Hand Mode & Speed", style = MaterialTheme.typography.labelSmall, color = StudioTextSecondary)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        HandPlaybackMode.entries.forEach { mode ->
                            FilterChip(
                                selected = playbackState.handMode == mode,
                                onClick = { playbackEngine.setHandMode(mode) },
                                shape = RoundedCornerShape(50),
                                label = {
                                    Text(
                                        when (mode) {
                                            HandPlaybackMode.BOTH -> "Both"
                                            HandPlaybackMode.RIGHT_ONLY -> "RH Only"
                                            HandPlaybackMode.LEFT_ONLY -> "LH Only"
                                        },
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            )
                        }
                        listOf(0.5f, 0.75f, 1.0f).forEach { spd ->
                            FilterChip(
                                selected = abs(playbackState.speedMultiplier - spd) < 0.02f,
                                onClick = { playbackEngine.setSpeed(spd) },
                                shape = RoundedCornerShape(50),
                                label = { Text("${(spd * 100).toInt()}%", style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }

                SettingsSectionCard(title = "Pedal Lyre") {
                    ConcertPedalConsole(
                        softDown = playbackState.softPedal,
                        sostenutoDown = playbackState.sostenutoPedal,
                        sustainDown = playbackState.sustainPedal,
                        fullPedalPiece = playbackState.fullPedalPiece,
                        onToggleSoft = { playbackEngine.setSoftPedal(!playbackState.softPedal) },
                        onToggleSostenuto = { playbackEngine.setSostenutoPedal(!playbackState.sostenutoPedal) },
                        onToggleSustain = { playbackEngine.setSustainPedal(!playbackState.sustainPedal) },
                        onToggleFullPedalPiece = { playbackEngine.setFullPedalPiece(!playbackState.fullPedalPiece) },
                        compact = false
                    )
                }
            }
        }
    }
}

@Composable
private fun HandLiveNotePill(
    label: String,
    notes: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = StudioSurfaceElevated,
        border = BorderStroke(0.8.dp, accent.copy(alpha = 0.40f)),
        shape = RoundedCornerShape(50)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = accent)
            Text(
                text = notes,
                style = MaterialTheme.typography.labelMedium,
                color = StudioTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
