package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.audio.HandPlaybackMode
import com.example.audio.PlaybackEngine
import com.example.audio.PlaybackState
import com.example.audio.SampleLoadState
import com.example.data.repository.LoadedScoreContent
import com.example.music.model.*
import com.example.ui.components.ConcertPedalConsole
import com.example.ui.piano.KeyRect
import com.example.ui.piano.KeyboardRangePreset
import com.example.ui.piano.PianoKeyboardGeometry
import com.example.ui.theme.*
import kotlinx.coroutines.isActive
import kotlin.math.abs

@Composable
fun PianoPlayerScreen(
    activeContent: LoadedScoreContent?,
    playbackState: PlaybackState,
    playbackEngine: PlaybackEngine,
    sampleLoadState: SampleLoadState = SampleLoadState.Idle,
    connectedMidiDevices: List<String> = emptyList(),
    onRetrySamples: () -> Unit = {},
    onOpenLoopDialog: () -> Unit,
    onNavigateToScore: () -> Unit
) {
    val score = (activeContent as? LoadedScoreContent.Notation)?.score
    var rangePreset by remember { mutableStateOf(KeyboardRangePreset.CENTER_61) }
    var showKeyLabels by remember { mutableStateOf(true) }
    var showAudioSettings by remember { mutableStateOf(false) }

    LaunchedEffect(score?.id) {
        val evs = score?.playbackEvents ?: return@LaunchedEffect
        val minM = evs.minOfOrNull { it.midiNumber } ?: 48
        val maxM = evs.maxOfOrNull { it.midiNumber } ?: 84
        rangePreset = if (minM < KeyboardRangePreset.CENTER_61.minMidi || maxM > KeyboardRangePreset.CENTER_61.maxMidi) {
            KeyboardRangePreset.FULL_88
        } else {
            KeyboardRangePreset.CENTER_61
        }
    }

    val keys = remember(rangePreset) {
        PianoKeyboardGeometry.buildKeys(rangePreset.minMidi, rangePreset.maxMidi)
    }
    val beatProvider: () -> Double = remember(playbackEngine) {
        { playbackEngine.interpolatedBeat() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioBg)
    ) {
        // Ultra-compact Floating HUD Header to maximize Waterfall + Keyboard stage area
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(StudioSurface)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val dotColor = when (sampleLoadState) {
                        is SampleLoadState.Ready -> StudioSuccess
                        is SampleLoadState.Error -> ChampagneGold
                        is SampleLoadState.Loading -> ChampagneGoldBright
                        SampleLoadState.Idle -> StudioTextMuted
                    }
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                            .let {
                                if (sampleLoadState is SampleLoadState.Error) it.clickable { onRetrySamples() } else it
                            }
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = score?.title ?: "Concert Grand Free Play",
                            style = MaterialTheme.typography.titleSmall,
                            color = StudioTextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val meta = when {
                            sampleLoadState is SampleLoadState.Loading ->
                                "Loading Grand ${sampleLoadState.loadedCount}/${sampleLoadState.totalCount}"
                            sampleLoadState is SampleLoadState.Error ->
                                "Acoustic Grand · Tap to sync studio samples"
                            connectedMidiDevices.isNotEmpty() ->
                                "MIDI: ${connectedMidiDevices.first()} · ${playbackState.effectiveBpm} BPM"
                            score != null ->
                                "M.${playbackState.currentMeasureIndex + 1}/${playbackState.measureCount} · ${playbackState.effectiveBpm} BPM"
                            else -> "88-key Concert Grand · Multi-touch ready"
                        }
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (sampleLoadState is SampleLoadState.Error) ChampagneGoldBright else StudioTextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (sampleLoadState is SampleLoadState.Error) Modifier.clickable { onRetrySamples() } else Modifier
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = if (showAudioSettings) MuseBlue.copy(alpha = 0.20f) else StudioSurfaceElevated,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable { showAudioSettings = !showAudioSettings }
                            .testTag("audio_settings_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Outlined.Tune,
                                contentDescription = "Audio settings",
                                tint = if (showAudioSettings) MuseBlueBright else StudioTextPrimary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                "Audio",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (showAudioSettings) MuseBlueBright else StudioTextPrimary
                            )
                        }
                    }

                    Surface(
                        color = StudioSurfaceElevated,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable(onClick = onNavigateToScore)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Outlined.Article,
                                contentDescription = "Open sheet score",
                                tint = StudioTextSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text("Score", style = MaterialTheme.typography.labelSmall, color = StudioTextSecondary)
                        }
                    }
                }
            }

            if (sampleLoadState is SampleLoadState.Loading && sampleLoadState.totalCount > 0) {
                LinearProgressIndicator(
                    progress = { (sampleLoadState.loadedCount.toFloat() / sampleLoadState.totalCount).coerceIn(0f, 1f) },
                    color = ChampagneGoldBright,
                    trackColor = StudioBg,
                    modifier = Modifier.fillMaxWidth().height(2.dp)
                )
            }

            // Expandable Pro Audio & Engine Drawer
            AnimatedVisibility(
                visible = showAudioSettings,
                enter = expandVertically(
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
                ) + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Surface(
                    color = StudioSurfaceElevated,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .heightIn(max = 270.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Voicing:", style = MaterialTheme.typography.labelSmall, color = StudioTextSecondary)
                            FilterChip(
                                selected = abs(playbackState.pianoTone + 0.10f) < 0.08f,
                                onClick = {
                                    playbackEngine.setPianoTone(-0.10f)
                                    playbackEngine.setReverbAmount(0.18f)
                                    playbackEngine.setStereoWidth(0.08f)
                                },
                                shape = RoundedCornerShape(50),
                                label = { Text("Concert Grand", style = MaterialTheme.typography.labelSmall) }
                            )
                            FilterChip(
                                selected = playbackState.pianoTone < -0.25f,
                                onClick = {
                                    playbackEngine.setPianoTone(-0.40f)
                                    playbackEngine.setReverbAmount(0.12f)
                                    playbackEngine.setStereoWidth(0.04f)
                                },
                                shape = RoundedCornerShape(50),
                                label = { Text("Warm Felt", style = MaterialTheme.typography.labelSmall) }
                            )
                            FilterChip(
                                selected = playbackState.pianoTone > 0.08f,
                                onClick = {
                                    playbackEngine.setPianoTone(0.15f)
                                    playbackEngine.setReverbAmount(0.26f)
                                    playbackEngine.setStereoWidth(0.20f)
                                },
                                shape = RoundedCornerShape(50),
                                label = { Text("Recital Hall", style = MaterialTheme.typography.labelSmall) }
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StepperPill(
                                label = "BPM",
                                value = "${playbackState.bpmOverride ?: playbackState.baseBpm}",
                                onMinus = {
                                    val cur = playbackState.bpmOverride ?: playbackState.baseBpm
                                    playbackEngine.setBpmOverride(cur - 5)
                                },
                                onPlus = {
                                    val cur = playbackState.bpmOverride ?: playbackState.baseBpm
                                    playbackEngine.setBpmOverride(cur + 5)
                                }
                            )
                            StepperPill(
                                label = "Transpose",
                                value = "${if (playbackState.transposeSemitones > 0) "+" else ""}${playbackState.transposeSemitones}",
                                onMinus = { playbackEngine.setTranspose(playbackState.transposeSemitones - 1) },
                                onPlus = { playbackEngine.setTranspose(playbackState.transposeSemitones + 1) }
                            )
                            StepperPill(
                                label = "Octave",
                                value = "${if (playbackState.octaveShift > 0) "+" else ""}${playbackState.octaveShift}",
                                onMinus = { playbackEngine.setOctaveShift(playbackState.octaveShift - 1) },
                                onPlus = { playbackEngine.setOctaveShift(playbackState.octaveShift + 1) }
                            )
                            StepperPill(
                                label = "Fall",
                                value = "${"%.1f".format(playbackState.waterfallSpeed)}x",
                                onMinus = { playbackEngine.setWaterfallSpeed(playbackState.waterfallSpeed - 0.25f) },
                                onPlus = { playbackEngine.setWaterfallSpeed(playbackState.waterfallSpeed + 0.25f) }
                            )
                            FilterChip(
                                selected = showKeyLabels,
                                onClick = { showKeyLabels = !showKeyLabels },
                                shape = RoundedCornerShape(50),
                                label = { Text("Key Labels", style = MaterialTheme.typography.labelSmall) }
                            )
                        }

                        AudioSliderRow(
                            label = "Master Volume",
                            valueLabel = "${(playbackState.volume * 100).toInt()}%",
                            value = playbackState.volume,
                            valueRange = 0f..1f,
                            onValueChange = { playbackEngine.setVolume(it) }
                        )

                        val toneLabel = when {
                            playbackState.pianoTone < -0.15f -> "Warm ${(-playbackState.pianoTone * 100).toInt()}%"
                            playbackState.pianoTone > 0.15f -> "Bright +${(playbackState.pianoTone * 100).toInt()}%"
                            else -> "Balanced"
                        }
                        AudioSliderRow(
                            label = "Piano Tone",
                            valueLabel = toneLabel,
                            value = playbackState.pianoTone,
                            valueRange = -1f..1f,
                            onValueChange = { playbackEngine.setPianoTone(it) }
                        )

                        AudioSliderRow(
                            label = "Concert Reverb",
                            valueLabel = "${(playbackState.reverbAmount * 100).toInt()}%",
                            value = playbackState.reverbAmount,
                            valueRange = 0f..1f,
                            onValueChange = { playbackEngine.setReverbAmount(it) }
                        )

                        AudioSliderRow(
                            label = "Stereo Width",
                            valueLabel = if (playbackState.stereoWidth <= 0.02f) "0% (Mono Safe)" else "${(playbackState.stereoWidth * 100).toInt()}% Stereo",
                            value = playbackState.stereoWidth,
                            valueRange = 0f..1f,
                            onValueChange = { playbackEngine.setStereoWidth(it) }
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Velocity:", style = MaterialTheme.typography.labelSmall, color = StudioTextSecondary)
                            listOf(0.6f to "Soft", 1.0f to "Normal", 1.4f to "Concert").forEach { (sens, label) ->
                                FilterChip(
                                    selected = abs(playbackState.velocitySensitivity - sens) < 0.15f,
                                    onClick = { playbackEngine.setVelocitySensitivity(sens) },
                                    shape = RoundedCornerShape(50),
                                    label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            Text("Polyphony:", style = MaterialTheme.typography.labelSmall, color = StudioTextSecondary)
                            listOf(32, 64, 128).forEach { count ->
                                FilterChip(
                                    selected = playbackState.maxPolyphony == count,
                                    onClick = { playbackEngine.setMaxPolyphony(count) },
                                    shape = RoundedCornerShape(50),
                                    label = { Text("$count", style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }
                }
            }

            // Sleek Compact Stage Bar (Hand Legend + Range Pills + Hand Filter + Metronome)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0A0D14))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LegendDot("RH", RightHandGold)
                LegendDot("LH", LeftHandBlue)

                VerticalDivider(modifier = Modifier.height(14.dp), color = StudioBorder)

                KeyboardRangePreset.entries.forEach { preset ->
                    val selected = rangePreset == preset
                    Surface(
                        color = if (selected) MuseBlue.copy(alpha = 0.22f) else StudioSurfaceElevated,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable { rangePreset = preset }
                    ) {
                        Text(
                            text = preset.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) MuseBlueBright else StudioTextSecondary,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }

                VerticalDivider(modifier = Modifier.height(14.dp), color = StudioBorder)

                HandPlaybackMode.entries.forEach { mode ->
                    val selected = playbackState.handMode == mode
                    Surface(
                        color = if (selected) ChampagneGoldContainer else StudioSurfaceElevated,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable { playbackEngine.setHandMode(mode) }
                    ) {
                        Text(
                            text = when (mode) {
                                HandPlaybackMode.BOTH -> "Both"
                                HandPlaybackMode.RIGHT_ONLY -> "RH"
                                HandPlaybackMode.LEFT_ONLY -> "LH"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) ChampagneGoldBright else StudioTextSecondary,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }

                Surface(
                    color = if (playbackState.metronomeEnabled) ChampagneGoldContainer else StudioSurfaceElevated,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { playbackEngine.setMetronomeEnabled(!playbackState.metronomeEnabled) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Timer,
                            contentDescription = "Metronome",
                            tint = if (playbackState.metronomeEnabled) ChampagneGoldBright else StudioTextMuted,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            "Click",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (playbackState.metronomeEnabled) ChampagneGoldBright else StudioTextMuted
                        )
                    }
                }
            }
        }

        // Pro Waterfall Stage + Crimson Velvet Felt + 3D Shaded Keybed
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            WaterfallCanvas(
                score = score,
                keys = keys,
                playbackState = playbackState,
                beatProvider = beatProvider,
                modifier = Modifier
                    .weight(0.64f)
                    .fillMaxWidth()
                    .testTag("waterfall_canvas")
            )

            // Concert Grand Crimson Velvet Felt Strip with Subtle Gold Pin-Stripe
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color(0xFF7B1520),
                                Color(0xFF4B0A11),
                                Color(0xFF1F0407)
                            )
                        )
                    )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.8.dp)
                        .align(Alignment.TopCenter)
                        .background(ChampagneGold.copy(alpha = 0.42f))
                )
            }

            InteractivePianoKeyboard(
                keys = keys,
                activeMidiHands = playbackState.activeMidiHands,
                manualMidiKeys = playbackState.manualMidiKeys,
                showLabels = showKeyLabels,
                onKeyDown = { midi -> playbackEngine.triggerManualKeyDown(midi) },
                onKeyUp = { midi -> playbackEngine.triggerManualKeyUp(midi) },
                modifier = Modifier
                    .weight(0.36f)
                    .fillMaxWidth()
                    .testTag("piano_keyboard_canvas")
            )
        }

        // Sleek 3-Pedal Console + Transport Footer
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
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )

        WaterfallTransportFooter(
            playbackState = playbackState,
            playbackEngine = playbackEngine,
            onOpenLoopDialog = onOpenLoopDialog
        )
    }
}

@Composable
private fun AudioSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = StudioTextSecondary,
            modifier = Modifier.width(96.dp)
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(thumbColor = MuseBlueBright, activeTrackColor = MuseBlue),
            modifier = Modifier.weight(1f).height(24.dp)
        )
        Text(
            text = valueLabel,
            style = MaterialTheme.typography.labelSmall,
            color = ChampagneGoldBright,
            modifier = Modifier.width(86.dp)
        )
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .background(color, CircleShape)
        )
        Text(label, style = MaterialTheme.typography.labelSmall, color = StudioTextSecondary)
    }
}

@Composable
private fun StepperPill(
    label: String,
    value: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit
) {
    Surface(
        color = StudioSurface,
        shape = RoundedCornerShape(50)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = StudioTextMuted)
            IconButton(onClick = onMinus, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Default.Remove, contentDescription = "Decrease $label", modifier = Modifier.size(13.dp))
            }
            Text(value, style = MaterialTheme.typography.labelMedium, color = ChampagneGoldBright)
            IconButton(onClick = onPlus, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Default.Add, contentDescription = "Increase $label", modifier = Modifier.size(13.dp))
            }
        }
    }
}

@Composable
fun WaterfallCanvas(
    score: ScoreDocument?,
    keys: List<KeyRect>,
    playbackState: PlaybackState,
    beatProvider: () -> Double = { playbackState.currentBeat },
    modifier: Modifier = Modifier
) {
    val textMeasurer = rememberTextMeasurer()
    val keyMap = remember(keys) { keys.associateBy { it.midi } }
    val events = remember(score) { score?.playbackEvents ?: emptyList() }
    val measureTimelines = remember(score) { score?.measureTimelines ?: emptyList() }

    val latestState by rememberUpdatedState(playbackState)
    val liveBeatState = remember(playbackState.scoreId) { mutableDoubleStateOf(playbackState.currentBeat) }
    LaunchedEffect(playbackState.currentBeat, playbackState.isPlaying) {
        if (!playbackState.isPlaying) {
            liveBeatState.doubleValue = playbackState.currentBeat
        }
    }
    LaunchedEffect(playbackState.scoreId, playbackState.isPlaying) {
        if (!playbackState.isPlaying) return@LaunchedEffect
        while (isActive) {
            withFrameNanos {
                liveBeatState.doubleValue = beatProvider()
            }
        }
    }

    Canvas(
        modifier = modifier.background(
            Brush.verticalGradient(
                listOf(Color(0xFF04060B), Color(0xFF080D18), Color(0xFF0E1627))
            )
        )
    ) {
        val w = size.width
        val h = size.height
        if (w <= 8f || h <= 8f) return@Canvas

        val st = latestState
        val lookaheadBeats = (7.5 / st.waterfallSpeed.coerceIn(0.5f, 2.0f))
        val nowBeat = liveBeatState.doubleValue
        val pitchOffset = st.transposeSemitones + st.octaveShift * 12

        // 1. Concert Piano Key-Lane Backdrop (ebony channels + octave rails + golden C4 guide)
        keys.forEach { key ->
            val x = key.xFraction * w
            val kw = key.widthFraction * w
            if (key.isBlack) {
                drawRect(
                    color = Color(0xFF030408).copy(alpha = 0.42f),
                    topLeft = Offset(x, 0f),
                    size = Size(kw, h)
                )
            } else {
                val isMiddleC = key.midi == 60
                val isOctaveC = key.midi % 12 == 0
                drawLine(
                    color = when {
                        isMiddleC -> ChampagneGold.copy(alpha = 0.24f)
                        isOctaveC -> Color.White.copy(alpha = 0.12f)
                        else -> Color.White.copy(alpha = 0.03f)
                    },
                    start = Offset(x, 0f),
                    end = Offset(x, h),
                    strokeWidth = when {
                        isMiddleC -> 1.5f
                        isOctaveC -> 1.1f
                        else -> 0.65f
                    }
                )
                if (isOctaveC && kw >= 11f && w > 40f && h > 24f) {
                    val ox = (x + 3f).coerceIn(0f, (w - 22f).coerceAtLeast(0f))
                    drawText(
                        textMeasurer = textMeasurer,
                        text = midiNoteName(key.midi),
                        style = TextStyle(
                            fontFamily = StudioMonoFont,
                            fontSize = 8.sp,
                            fontWeight = if (isMiddleC) FontWeight.Bold else FontWeight.Medium,
                            color = if (isMiddleC) ChampagneGold.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.26f)
                        ),
                        topLeft = Offset(ox, 5f)
                    )
                }
            }
        }

        // 2. Measure Grid Lines + Subtle Beat Subdivision Lines
        measureTimelines.forEach { tl ->
            val mEnd = tl.startBeatGlobal + tl.durationBeats
            if (mEnd < nowBeat - 0.5 || tl.startBeatGlobal > nowBeat + lookaheadBeats + 0.5) return@forEach

            val beatStep = tl.timeSignature.metronomeStepQuarterBeats.coerceAtLeast(0.5)
            var b = tl.startBeatGlobal + beatStep
            while (b < mEnd - 0.05) {
                val subY = h * (1f - ((b - nowBeat) / lookaheadBeats).toFloat())
                if (subY in 0f..h) {
                    drawLine(
                        color = Color.White.copy(alpha = 0.045f),
                        start = Offset(0f, subY),
                        end = Offset(w, subY),
                        strokeWidth = 0.7f
                    )
                }
                b += beatStep
            }

            val startY = h * (1f - ((tl.startBeatGlobal - nowBeat) / lookaheadBeats).toFloat())
            if (startY in -18f..(h + 18f)) {
                drawLine(
                    color = MuseBlueBright.copy(alpha = 0.16f),
                    start = Offset(0f, startY),
                    end = Offset(w, startY),
                    strokeWidth = 1.1f
                )
                val labelY = (startY - 13f).coerceAtLeast(2f)
                if (w > 40f && labelY <= h - 14f) {
                    drawText(
                        textMeasurer = textMeasurer,
                        text = "M.${tl.measureNumber}",
                        style = TextStyle(
                            fontFamily = StudioMonoFont,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.45f)
                        ),
                        topLeft = Offset(8f, labelY)
                    )
                }
            }
        }

        // 3. Glossy 3D Sculpted Falling Note Capsules + Keybed Strike Shafts
        for (ev in events) {
            val allowed = when (st.handMode) {
                HandPlaybackMode.BOTH -> true
                HandPlaybackMode.RIGHT_ONLY -> ev.hand == Hand.RIGHT
                HandPlaybackMode.LEFT_ONLY -> ev.hand == Hand.LEFT
            }
            if (!allowed) continue

            val evEnd = ev.startBeatGlobal + ev.durationBeats
            if (evEnd < nowBeat || ev.startBeatGlobal > nowBeat + lookaheadBeats) continue

            val shiftedMidi = (ev.midiNumber + pitchOffset).coerceIn(21, 108)
            val keyRect = keyMap[shiftedMidi] ?: continue

            val bottomFrac = ((ev.startBeatGlobal - nowBeat) / lookaheadBeats).toFloat()
            val topFrac = ((evEnd - nowBeat) / lookaheadBeats).toFloat()

            val barBottomY = (h * (1f - bottomFrac)).coerceAtMost(h)
            val barTopY = (h * (1f - topFrac)).coerceAtLeast(0f)
            val barHeight = (barBottomY - barTopY).coerceAtLeast(8f)

            val pad = if (keyRect.isBlack) 0.8f else 1.6f
            val x = keyRect.xFraction * w + pad
            val barW = (keyRect.widthFraction * w - pad * 2f).coerceAtLeast(4f)
            val isStriking = ev.startBeatGlobal <= nowBeat && evEnd > nowBeat

            val baseColor = if (ev.hand == Hand.RIGHT) RightHandGold else LeftHandBlue
            val highlightColor = if (ev.hand == Hand.RIGHT) RightHandGoldHighlight else LeftHandBlueHighlight
            val deepShade = if (ev.hand == Hand.RIGHT) Color(0xFF8E6319) else Color(0xFF154AA3)
            val radius = (barW * 0.34f).coerceIn(4.5f, 11f)
            val barRadius = CornerRadius(radius, radius)

            if (isStriking) {
                // Soft vertical atmospheric shaft rising from the struck key
                val shaftTop = (barTopY - h * 0.14f).coerceAtLeast(0f)
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color.Transparent, highlightColor.copy(alpha = 0.22f)),
                        startY = shaftTop,
                        endY = h
                    ),
                    topLeft = Offset(x - 1f, shaftTop),
                    size = Size(barW + 2f, h - shaftTop)
                )

                val cx = x + barW * 0.5f
                val cy = (barBottomY - 2f).coerceIn(2f, h - 2f)
                val bloomR = (barW * 1.9f).coerceAtLeast(22f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.White.copy(alpha = 0.45f), highlightColor.copy(alpha = 0.52f), Color.Transparent),
                        center = Offset(cx, cy),
                        radius = bloomR
                    ),
                    radius = bloomR,
                    center = Offset(cx, cy)
                )
            }

            // Sculpted rounded pill body with horizontal depth shading
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    colors = if (isStriking) {
                        listOf(highlightColor, Color.White.copy(alpha = 0.85f), baseColor)
                    } else {
                        listOf(highlightColor.copy(alpha = 0.92f), baseColor, deepShade)
                    },
                    startX = x,
                    endX = x + barW
                ),
                topLeft = Offset(x, barTopY),
                size = Size(barW, barHeight),
                cornerRadius = barRadius
            )

            // Vertical glossy inner sheen stripe along left edge
            if (barW >= 6f && barHeight >= 10f) {
                val sheenW = (barW * 0.26f).coerceIn(1.5f, 4.5f)
                drawRoundRect(
                    color = Color.White.copy(alpha = if (isStriking) 0.46f else 0.24f),
                    topLeft = Offset(x + 1.5f, barTopY + 2f),
                    size = Size(sheenW, (barHeight - 4f).coerceAtLeast(2f)),
                    cornerRadius = CornerRadius(sheenW * 0.5f, sheenW * 0.5f)
                )
            }

            // Crisp luminous border rim
            drawRoundRect(
                color = highlightColor.copy(alpha = if (isStriking) 0.98f else 0.48f),
                topLeft = Offset(x, barTopY),
                size = Size(barW, barHeight),
                cornerRadius = barRadius,
                style = Stroke(width = if (isStriking) 1.5f else 0.9f)
            )

            // Bottom key-impact cap highlight
            drawRoundRect(
                color = (if (isStriking) Color.White else highlightColor).copy(alpha = if (isStriking) 0.95f else 0.65f),
                topLeft = Offset(x + 1.5f, (barTopY + barHeight - 4.5f).coerceAtLeast(barTopY)),
                size = Size((barW - 3f).coerceAtLeast(2f), 4.5f.coerceAtMost(barHeight)),
                cornerRadius = CornerRadius(4f, 4f)
            )

            if (barW >= 18f && barHeight >= 18f && w > 24f && h > 20f) {
                val noteLabelX = x + 3f
                val noteLabelY = (barTopY + barHeight - 15f).coerceAtLeast(barTopY + 1f)
                if (noteLabelX in 0f..(w - 16f) && noteLabelY in 0f..(h - 14f)) {
                    drawText(
                        textMeasurer = textMeasurer,
                        text = midiNoteName(shiftedMidi),
                        style = TextStyle(
                            fontFamily = StudioMonoFont,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF0A0C12)
                        ),
                        topLeft = Offset(noteLabelX, noteLabelY)
                    )
                }
            }
        }

        // 4. Sustain / Sostenuto Pedal Horizon Shimmer above Crimson Felt Strip
        if (st.sustainPedal || st.sostenutoPedal) {
            val shimmerH = (h * 0.08f).coerceIn(10f, 22f)
            val shimmerColor = if (st.sustainPedal) ChampagneGold else MuseBlueBright
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.Transparent, shimmerColor.copy(alpha = 0.28f)),
                    startY = h - shimmerH,
                    endY = h
                ),
                topLeft = Offset(0f, h - shimmerH),
                size = Size(w, shimmerH)
            )
        }
    }
}

/**
 * Photorealistic 3D-shaded Ivory/Ebony Multi-Touch Piano Keybed.
 */
@Composable
fun InteractivePianoKeyboard(
    keys: List<KeyRect>,
    activeMidiHands: Map<Int, Hand>,
    manualMidiKeys: Set<Int>,
    showLabels: Boolean,
    onKeyDown: (Int) -> Unit,
    onKeyUp: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val textMeasurer = rememberTextMeasurer()
    val pointerToMidi = remember { mutableMapOf<PointerId, Int>() }

    LaunchedEffect(keys) {
        if (pointerToMidi.isNotEmpty()) {
            val held = pointerToMidi.values.distinct()
            pointerToMidi.clear()
            held.forEach { onKeyUp(it) }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val remaining = pointerToMidi.values.distinct()
            pointerToMidi.clear()
            remaining.forEach { onKeyUp(it) }
        }
    }

    Canvas(
        modifier = modifier
            .background(Color(0xFF090B10))
            .pointerInput(keys) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        for (change in event.changes) {
                            val pid = change.id
                            val oldMidi = pointerToMidi[pid]
                            if (change.pressed) {
                                val hit = PianoKeyboardGeometry.findKeyAtPosition(
                                    keys, change.position.x, change.position.y,
                                    size.width.toFloat(), size.height.toFloat()
                                )
                                if (hit != oldMidi) {
                                    if (oldMidi != null) {
                                        pointerToMidi.remove(pid)
                                        if (oldMidi !in pointerToMidi.values) {
                                            onKeyUp(oldMidi)
                                        }
                                    }
                                    if (hit != null) {
                                        val alreadyHeld = hit in pointerToMidi.values
                                        pointerToMidi[pid] = hit
                                        if (!alreadyHeld) {
                                            onKeyDown(hit)
                                        }
                                    }
                                }
                            } else if (oldMidi != null) {
                                pointerToMidi.remove(pid)
                                if (oldMidi !in pointerToMidi.values) {
                                    onKeyUp(oldMidi)
                                }
                            }
                        }
                    }
                }
            }
    ) {
        val w = size.width
        val h = size.height
        if (w <= 8f || h <= 8f) return@Canvas

        // 1. 3D Sculpted Ivory White Keys
        keys.filter { !it.isBlack }.forEach { key ->
            val x = key.xFraction * w
            val kw = key.widthFraction * w
            val hand = activeMidiHands[key.midi]
            val isManual = key.midi in manualMidiKeys
            val isLit = hand != null || isManual
            val pressDip = if (isLit) 2.5f else 0f
            val lipHeight = if (isLit) (h * 0.055f).coerceAtLeast(3f) else (h * 0.09f).coerceAtLeast(4f)
            val keyW = (kw - 1.2f).coerceAtLeast(2f)
            val keyH = (h - 2f - pressDip).coerceAtLeast(4f)

            val faceBrush = when {
                hand == Hand.RIGHT || isManual -> Brush.verticalGradient(
                    listOf(Color(0xFFFFECC2), RightHandGold, Color(0xFFC29034))
                )
                hand == Hand.LEFT -> Brush.verticalGradient(
                    listOf(Color(0xFFD5E9FF), LeftHandBlue, Color(0xFF2872CE))
                )
                else -> Brush.verticalGradient(
                    listOf(Color(0xFFE7E4DC), Color(0xFFFDFBF6), Color(0xFFF2EFE7))
                )
            }

            drawRoundRect(
                brush = faceBrush,
                topLeft = Offset(x + 0.6f, pressDip),
                size = Size(keyW, keyH),
                cornerRadius = CornerRadius(5f, 5f)
            )

            // Front 3D ivory key-lip thickness at bottom
            val lipColor = when {
                hand == Hand.RIGHT || isManual -> Color(0xFF966B1F)
                hand == Hand.LEFT -> Color(0xFF1A529D)
                else -> Color(0xFFCAC4B6)
            }
            drawRoundRect(
                color = lipColor,
                topLeft = Offset(x + 0.6f, (pressDip + keyH - lipHeight).coerceAtLeast(pressDip)),
                size = Size(keyW, lipHeight),
                cornerRadius = CornerRadius(4f, 4f)
            )

            // Subtle felt shadow under crimson strip at top of keys
            drawRect(
                brush = Brush.verticalGradient(
                    listOf(Color.Black.copy(alpha = 0.28f), Color.Transparent),
                    startY = 0f,
                    endY = (h * 0.14f).coerceAtLeast(4f)
                ),
                topLeft = Offset(x + 0.6f, 0f),
                size = Size(keyW, (h * 0.14f).coerceAtLeast(4f))
            )

            // Side separator bevel
            drawRoundRect(
                color = Color(0xFF232734).copy(alpha = 0.8f),
                topLeft = Offset(x + 0.6f, pressDip),
                size = Size(keyW, keyH),
                cornerRadius = CornerRadius(5f, 5f),
                style = Stroke(width = 0.9f)
            )

            if (showLabels && h >= 32f && w >= 24f && (key.midi % 12 == 0 || isLit) && kw >= 12f) {
                val kx = x + 2.5f
                val ky = (h - lipHeight - 14f).coerceIn(2f, (h - 14f).coerceAtLeast(2f))
                if (kx in 0f..(w - 14f)) {
                    drawText(
                        textMeasurer = textMeasurer,
                        text = midiNoteName(key.midi),
                        style = TextStyle(
                            fontFamily = StudioMonoFont,
                            fontSize = if (kw >= 22f) 8.5.sp else 7.sp,
                            fontWeight = if (key.midi == 60) FontWeight.Bold else FontWeight.Medium,
                            color = when {
                                isLit -> Color(0xFF0A0D14)
                                key.midi == 60 -> MuseBlue
                                else -> Color(0xFF555A68)
                            }
                        ),
                        topLeft = Offset(kx, ky)
                    )
                }
            }
        }

        // 2. 3D Sculpted Ebony Black Keys with Drop Shadows & Top Chamfer
        val blackH = h * 0.62f
        keys.filter { it.isBlack }.forEach { key ->
            val x = key.xFraction * w
            val kw = key.widthFraction * w
            val hand = activeMidiHands[key.midi]
            val isManual = key.midi in manualMidiKeys
            val isLit = hand != null || isManual
            val dip = if (isLit) 2f else 0f

            // Drop shadow onto white keys beneath
            drawRoundRect(
                color = Color.Black.copy(alpha = 0.42f),
                topLeft = Offset(x + 1.5f, 1.5f),
                size = Size(kw.coerceAtLeast(2f), (blackH + 3.5f).coerceAtMost(h)),
                cornerRadius = CornerRadius(5f, 5f)
            )

            val bodyBrush = when {
                hand == Hand.RIGHT || isManual -> Brush.verticalGradient(
                    listOf(RightHandGoldHighlight, RightHandGold, Color(0xFF9C7224))
                )
                hand == Hand.LEFT -> Brush.verticalGradient(
                    listOf(LeftHandBlueHighlight, LeftHandBlue, Color(0xFF1B57A8))
                )
                else -> Brush.verticalGradient(
                    listOf(Color(0xFF282D3B), Color(0xFF141720), Color(0xFF090B0F))
                )
            }

            drawRoundRect(
                brush = bodyBrush,
                topLeft = Offset(x, dip),
                size = Size(kw.coerceAtLeast(2f), (blackH - dip).coerceAtLeast(4f)),
                cornerRadius = CornerRadius(4.5f, 4.5f)
            )

            // Chamfered top highlight face
            if (!isLit && kw >= 5f && blackH >= 14f) {
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.13f),
                    topLeft = Offset(x + 1.8f, 2f),
                    size = Size((kw - 3.6f).coerceAtLeast(1f), (blackH * 0.78f).coerceAtLeast(2f)),
                    cornerRadius = CornerRadius(3.5f, 3.5f)
                )
            }
        }
    }
}

@Composable
private fun WaterfallTransportFooter(
    playbackState: PlaybackState,
    playbackEngine: PlaybackEngine,
    onOpenLoopDialog: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StudioSurface)
    ) {
        HorizontalDivider(thickness = 0.6.dp, color = StudioBorder.copy(alpha = 0.5f))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Slider(
                value = playbackState.currentBeat.toFloat().coerceIn(0f, playbackState.totalBeats.toFloat().coerceAtLeast(1f)),
                onValueChange = { playbackEngine.seekToBeat(it.toDouble()) },
                valueRange = 0f..playbackState.totalBeats.toFloat().coerceAtLeast(1f),
                colors = SliderDefaults.colors(
                    thumbColor = ChampagneGoldBright,
                    activeTrackColor = ChampagneGold,
                    inactiveTrackColor = StudioSurfaceHighest
                ),
                modifier = Modifier.fillMaxWidth().height(20.dp)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(onClick = { playbackEngine.rewind() }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.FastRewind, "Rewind", tint = StudioTextSecondary, modifier = Modifier.size(18.dp))
                }
                FilledIconButton(
                    onClick = { playbackEngine.togglePlayPause() },
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = ChampagneGold,
                        contentColor = StudioBg
                    ),
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("waterfall_play_pause_button")
                ) {
                    Icon(
                        if (playbackState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        "Play or Pause",
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(onClick = { playbackEngine.stop() }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Stop, "Stop", tint = StudioTextSecondary, modifier = Modifier.size(18.dp))
                }

                listOf(0.50f, 0.75f, 1.0f, 1.25f).forEach { spd ->
                    val selected = abs(playbackState.speedMultiplier - spd) < 0.02f
                    Surface(
                        color = if (selected) MuseBlue.copy(alpha = 0.22f) else StudioSurfaceElevated,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable { playbackEngine.setSpeed(spd) }
                    ) {
                        Text(
                            text = "${(spd * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) MuseBlueBright else StudioTextSecondary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }

                Surface(
                    color = if (playbackState.loopEnabled) MuseBlue.copy(alpha = 0.22f) else StudioSurfaceElevated,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onOpenLoopDialog)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Repeat,
                            contentDescription = "Loop",
                            tint = if (playbackState.loopEnabled) MuseBlueBright else StudioTextSecondary,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = if (playbackState.loopEnabled) "Loop ${playbackState.loopStartMeasure + 1}-${playbackState.loopEndMeasure + 1}" else "Loop",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (playbackState.loopEnabled) MuseBlueBright else StudioTextSecondary
                        )
                    }
                }
            }
        }
    }
}
