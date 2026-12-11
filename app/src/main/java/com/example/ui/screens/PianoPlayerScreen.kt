package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import com.example.ui.piano.KeyRect
import com.example.ui.piano.KeyboardRangePreset
import com.example.ui.piano.PianoKeyboardGeometry
import com.example.ui.theme.*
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

    val keys = remember(rangePreset) {
        PianoKeyboardGeometry.buildKeys(rangePreset.minMidi, rangePreset.maxMidi)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioBg)
    ) {
        // Top Waterfall & Acoustic Piano Settings Header
        Surface(
            color = StudioSurface,
            border = BorderStroke(1.dp, StudioBorder)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = score?.title ?: "Free Play Piano",
                            style = MaterialTheme.typography.titleMedium,
                            color = StudioTextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (score != null) {
                                "M.${playbackState.currentMeasureIndex + 1}/${playbackState.measureCount} · ${playbackState.effectiveBpm} BPM · Shift ${playbackState.transposeSemitones}st"
                            } else {
                                "Tap multi-touch keys, use QWERTY (Z-M / Q-P), or plug USB/BT MIDI"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioTextSecondary
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalButton(
                            onClick = { showAudioSettings = !showAudioSettings },
                            shape = RoundedCornerShape(6.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = if (showAudioSettings) MuseBlueContainer else StudioSurfaceElevated,
                                contentColor = if (showAudioSettings) MuseBlueBright else StudioTextPrimary
                            ),
                            modifier = Modifier.testTag("audio_settings_button")
                        ) {
                            Icon(Icons.Outlined.Tune, contentDescription = "Audio settings", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Audio", style = MaterialTheme.typography.labelSmall)
                        }
                        FilledTonalButton(onClick = onNavigateToScore, shape = RoundedCornerShape(6.dp)) {
                            Icon(Icons.AutoMirrored.Outlined.Article, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Score", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                // Sample Status / Loading / Error / Hardware MIDI Indicator
                SampleAndMidiStatusBar(
                    sampleLoadState = sampleLoadState,
                    connectedMidiDevices = connectedMidiDevices,
                    onRetrySamples = onRetrySamples
                )

                // Primary Player Chips Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    KeyboardRangePreset.entries.forEach { preset ->
                        FilterChip(
                            selected = rangePreset == preset,
                            onClick = { rangePreset = preset },
                            label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }

                    FilterChip(
                        selected = playbackState.metronomeEnabled,
                        onClick = { playbackEngine.setMetronomeEnabled(!playbackState.metronomeEnabled) },
                        leadingIcon = { Icon(Icons.Outlined.Timer, null, modifier = Modifier.size(14.dp)) },
                        label = { Text("Metronome", style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ChampagneGoldContainer,
                            selectedLabelColor = ChampagneGoldBright
                        )
                    )

                    FilterChip(
                        selected = playbackState.sustainPedal,
                        onClick = { playbackEngine.setSustainPedal(!playbackState.sustainPedal) },
                        label = { Text("Sustain Pedal", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("sustain_pedal_chip")
                    )

                    HandPlaybackMode.entries.forEach { mode ->
                        FilterChip(
                            selected = playbackState.handMode == mode,
                            onClick = { playbackEngine.setHandMode(mode) },
                            label = {
                                Text(
                                    when (mode) {
                                        HandPlaybackMode.BOTH -> "Both Hands"
                                        HandPlaybackMode.RIGHT_ONLY -> "RH Only"
                                        HandPlaybackMode.LEFT_ONLY -> "LH Only"
                                    },
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MuseBlueContainer,
                                selectedLabelColor = MuseBlueBright
                            )
                        )
                    }
                }

                // Functional Acoustic Piano Audio & Engine Settings Drawer
                if (showAudioSettings) {
                    Surface(
                        color = StudioSurfaceElevated,
                        border = BorderStroke(1.dp, StudioBorder),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                                    label = "Fall Speed",
                                    value = "${"%.1f".format(playbackState.waterfallSpeed)}x",
                                    onMinus = { playbackEngine.setWaterfallSpeed(playbackState.waterfallSpeed - 0.25f) },
                                    onPlus = { playbackEngine.setWaterfallSpeed(playbackState.waterfallSpeed + 0.25f) }
                                )
                                FilterChip(
                                    selected = showKeyLabels,
                                    onClick = { showKeyLabels = !showKeyLabels },
                                    label = { Text("Key Labels") }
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

                            // Velocity Sensitivity & Polyphony Presets
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Velocity:", style = MaterialTheme.typography.labelSmall, color = StudioTextSecondary)
                                listOf(
                                    0.6f to "Soft",
                                    1.0f to "Normal",
                                    1.4f to "Concert"
                                ).forEach { (sens, label) ->
                                    FilterChip(
                                        selected = abs(playbackState.velocitySensitivity - sens) < 0.15f,
                                        onClick = { playbackEngine.setVelocitySensitivity(sens) },
                                        label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }

                                Spacer(Modifier.width(4.dp))
                                Text("Polyphony:", style = MaterialTheme.typography.labelSmall, color = StudioTextSecondary)
                                listOf(32, 64, 128).forEach { count ->
                                    FilterChip(
                                        selected = playbackState.maxPolyphony == count,
                                        onClick = { playbackEngine.setMaxPolyphony(count) },
                                        label = { Text("$count", style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Waterfall Falling Notes + Multi-Touch Keyboard Stack
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0C0D11))
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    LegendDot("Right Hand", RightHandGold)
                    LegendDot("Left Hand", LeftHandPurple)
                }
                Text(
                    text = if (playbackState.sustainPedal) "Sustain ON · Multi-touch chords ready" else "Multi-touch chords & QWERTY ready",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (playbackState.sustainPedal) ChampagneGoldBright else StudioTextMuted
                )
            }

            WaterfallCanvas(
                score = score,
                keys = keys,
                playbackState = playbackState,
                modifier = Modifier
                    .weight(0.62f)
                    .fillMaxWidth()
                    .testTag("waterfall_canvas")
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(StudioBorder, ChampagneGold, StudioBorder)
                        )
                    )
            )

            InteractivePianoKeyboard(
                keys = keys,
                activeMidiHands = playbackState.activeMidiHands,
                manualMidiKeys = playbackState.manualMidiKeys,
                showLabels = showKeyLabels,
                onKeyDown = { midi -> playbackEngine.triggerManualKeyDown(midi) },
                onKeyUp = { midi -> playbackEngine.triggerManualKeyUp(midi) },
                modifier = Modifier
                    .weight(0.38f)
                    .fillMaxWidth()
                    .testTag("piano_keyboard_canvas")
            )
        }

        WaterfallTransportFooter(
            playbackState = playbackState,
            playbackEngine = playbackEngine,
            onOpenLoopDialog = onOpenLoopDialog
        )
    }
}

@Composable
private fun SampleAndMidiStatusBar(
    sampleLoadState: SampleLoadState,
    connectedMidiDevices: List<String>,
    onRetrySamples: () -> Unit
) {
    val showBanner = sampleLoadState is SampleLoadState.Loading ||
        sampleLoadState is SampleLoadState.Error ||
        connectedMidiDevices.isNotEmpty()
    if (!showBanner && sampleLoadState !is SampleLoadState.Ready) return

    Surface(
        color = StudioSurfaceElevated,
        border = BorderStroke(
            1.dp,
            when (sampleLoadState) {
                is SampleLoadState.Error -> StudioError.copy(alpha = 0.6f)
                is SampleLoadState.Ready -> StudioSuccess.copy(alpha = 0.35f)
                else -> StudioBorder
            }
        ),
        shape = RoundedCornerShape(6.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val (statusText, statusColor) = when (sampleLoadState) {
                    is SampleLoadState.Idle -> "Initializing Concert Grand Library..." to StudioTextSecondary
                    is SampleLoadState.Loading ->
                        "Loading Concert Grand samples (${sampleLoadState.loadedCount}/${sampleLoadState.totalCount}) · ${sampleLoadState.currentLabel}" to ChampagneGoldBright
                    is SampleLoadState.Ready ->
                        "${sampleLoadState.libraryName} · All 88 keys calibrated" to StudioSuccess
                    is SampleLoadState.Error ->
                        sampleLoadState.message to StudioError
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                if (sampleLoadState is SampleLoadState.Error) {
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = onRetrySamples,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Text("Retry", style = MaterialTheme.typography.labelSmall, color = ChampagneGoldBright)
                    }
                } else if (connectedMidiDevices.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "MIDI: ${connectedMidiDevices.first()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MuseBlueBright
                    )
                }
            }
            if (sampleLoadState is SampleLoadState.Loading && sampleLoadState.totalCount > 0) {
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { (sampleLoadState.loadedCount.toFloat() / sampleLoadState.totalCount).coerceIn(0f, 1f) },
                    color = ChampagneGoldBright,
                    trackColor = StudioBg,
                    modifier = Modifier.fillMaxWidth().height(3.dp)
                )
            }
        }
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
            colors = SliderDefaults.colors(
                thumbColor = MuseBlueBright,
                activeTrackColor = MuseBlue
            ),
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
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(color, RoundedCornerShape(2.dp))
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
        border = BorderStroke(1.dp, StudioBorder),
        shape = RoundedCornerShape(10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = StudioTextMuted)
            IconButton(onClick = onMinus, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Default.Remove, contentDescription = "Decrease $label", modifier = Modifier.size(14.dp))
            }
            Text(value, style = MaterialTheme.typography.labelMedium, color = ChampagneGoldBright)
            IconButton(onClick = onPlus, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Default.Add, contentDescription = "Increase $label", modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
fun WaterfallCanvas(
    score: ScoreDocument?,
    keys: List<KeyRect>,
    playbackState: PlaybackState,
    modifier: Modifier = Modifier
) {
    val textMeasurer = rememberTextMeasurer()
    val keyMap = remember(keys) { keys.associateBy { it.midi } }
    val events = remember(score) { score?.playbackEvents ?: emptyList() }
    val measureTimelines = remember(score) { score?.measureTimelines ?: emptyList() }

    Canvas(
        modifier = modifier.background(
            Brush.verticalGradient(
                listOf(Color(0xFF0A0B0F), Color(0xFF13151D))
            )
        )
    ) {
        val w = size.width
        val h = size.height
        val lookaheadBeats = (8.0 / playbackState.waterfallSpeed.coerceIn(0.5f, 2.0f))
        val nowBeat = playbackState.currentBeat
        val pitchOffset = playbackState.transposeSemitones + playbackState.octaveShift * 12

        keys.filter { !it.isBlack && it.midi % 12 == 0 }.forEach { cKey ->
            val x = cKey.xFraction * w
            drawLine(
                color = Color.White.copy(alpha = 0.06f),
                start = Offset(x, 0f),
                end = Offset(x, h),
                strokeWidth = 1f
            )
        }

        measureTimelines.forEach { tl ->
            val startY = h * (1f - ((tl.startBeatGlobal - nowBeat) / lookaheadBeats).toFloat())
            if (startY in -20f..(h + 20f)) {
                drawLine(
                    color = Color.White.copy(alpha = 0.14f),
                    start = Offset(0f, startY),
                    end = Offset(w, startY),
                    strokeWidth = 1.4f
                )
                drawText(
                    textMeasurer = textMeasurer,
                    text = "M.${tl.measureNumber}",
                    style = TextStyle(fontFamily = StudioMonoFont, fontSize = 9.sp, color = StudioTextMuted),
                    topLeft = Offset(8f, (startY - 14f).coerceAtLeast(2f))
                )
            }
        }

        for (ev in events) {
            val allowed = when (playbackState.handMode) {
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
            val barHeight = (barBottomY - barTopY).coerceAtLeast(6f)

            val x = keyRect.xFraction * w + 1.5f
            val barW = (keyRect.widthFraction * w - 3f).coerceAtLeast(4f)
            val isStriking = ev.startBeatGlobal <= nowBeat && evEnd > nowBeat

            val baseColor = if (ev.hand == Hand.RIGHT) RightHandGold else LeftHandPurple
            val highlightColor = if (ev.hand == Hand.RIGHT) RightHandGoldHighlight else LeftHandPurpleHighlight

            if (isStriking) {
                drawRoundRect(
                    color = highlightColor.copy(alpha = 0.28f),
                    topLeft = Offset(x - 3f, barTopY - 3f),
                    size = Size(barW + 6f, barHeight + 6f),
                    cornerRadius = CornerRadius(7f, 7f)
                )
            }

            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = if (isStriking) listOf(highlightColor, baseColor) else listOf(baseColor, baseColor.copy(alpha = 0.78f)),
                    startY = barTopY,
                    endY = barTopY + barHeight
                ),
                topLeft = Offset(x, barTopY),
                size = Size(barW, barHeight),
                cornerRadius = CornerRadius(5f, 5f)
            )

            drawRoundRect(
                color = highlightColor,
                topLeft = Offset(x, (barTopY + barHeight - 4f).coerceAtLeast(barTopY)),
                size = Size(barW, 4f.coerceAtMost(barHeight)),
                cornerRadius = CornerRadius(3f, 3f)
            )

            if (barW >= 18f && barHeight >= 18f) {
                drawText(
                    textMeasurer = textMeasurer,
                    text = midiNoteName(shiftedMidi),
                    style = TextStyle(
                        fontFamily = StudioMonoFont,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        color = StudioBg
                    ),
                    topLeft = Offset(x + 2f, (barTopY + barHeight - 14f).coerceAtLeast(barTopY + 1f))
                )
            }
        }
    }
}

/**
 * Full multi-touch piano keyboard allowing simultaneous fingers, chords, and glissandos
 * without cutting off previously held notes.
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

    DisposableEffect(Unit) {
        onDispose {
            val remaining = pointerToMidi.values.distinct()
            pointerToMidi.clear()
            remaining.forEach { onKeyUp(it) }
        }
    }

    Canvas(
        modifier = modifier
            .background(Color(0xFF0A0B0F))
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

        keys.filter { !it.isBlack }.forEach { key ->
            val x = key.xFraction * w
            val kw = key.widthFraction * w
            val hand = activeMidiHands[key.midi]
            val isManual = key.midi in manualMidiKeys
            val isLit = hand != null || isManual

            val fillBrush = when {
                hand == Hand.RIGHT || isManual -> Brush.verticalGradient(listOf(Color(0xFFF6E3B6), RightHandGold))
                hand == Hand.LEFT -> Brush.verticalGradient(listOf(Color(0xFFD0C9FF), LeftHandPurple))
                else -> Brush.verticalGradient(listOf(Color(0xFFEDEAE2), Color(0xFFFAF8F2)))
            }

            drawRoundRect(
                brush = fillBrush,
                topLeft = Offset(x + 0.7f, 0f),
                size = Size((kw - 1.4f).coerceAtLeast(2f), h - 2f),
                cornerRadius = CornerRadius(4f, 4f)
            )
            drawRoundRect(
                color = Color(0xFF282B36),
                topLeft = Offset(x + 0.7f, 0f),
                size = Size((kw - 1.4f).coerceAtLeast(2f), h - 2f),
                cornerRadius = CornerRadius(4f, 4f),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1f)
            )

            if (showLabels && (key.midi % 12 == 0 || isLit) && kw >= 12f) {
                drawText(
                    textMeasurer = textMeasurer,
                    text = midiNoteName(key.midi),
                    style = TextStyle(
                        fontFamily = StudioMonoFont,
                        fontSize = if (kw >= 22f) 9.sp else 7.sp,
                        fontWeight = if (key.midi == 60) FontWeight.Bold else FontWeight.Normal,
                        color = if (key.midi == 60 && !isLit) MidnightPurple else Color(0xFF333642)
                    ),
                    topLeft = Offset(x + 2f, h - 18f)
                )
            }
        }

        val blackH = h * 0.62f
        keys.filter { it.isBlack }.forEach { key ->
            val x = key.xFraction * w
            val kw = key.widthFraction * w
            val hand = activeMidiHands[key.midi]
            val isManual = key.midi in manualMidiKeys

            val color = when {
                hand == Hand.RIGHT || isManual -> RightHandGold
                hand == Hand.LEFT -> LeftHandPurple
                else -> Color(0xFF1A1C23)
            }

            drawRoundRect(
                color = color,
                topLeft = Offset(x, 0f),
                size = Size(kw.coerceAtLeast(2f), blackH),
                cornerRadius = CornerRadius(3f, 3f)
            )
            if (hand == null && !isManual) {
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.14f),
                    topLeft = Offset(x + 1.5f, 2f),
                    size = Size((kw - 3f).coerceAtLeast(1f), blackH * 0.85f),
                    cornerRadius = CornerRadius(2f, 2f)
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
    Surface(
        color = StudioSurface,
        border = BorderStroke(1.dp, StudioBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Slider(
                value = playbackState.currentBeat.toFloat().coerceIn(0f, playbackState.totalBeats.toFloat().coerceAtLeast(1f)),
                onValueChange = { playbackEngine.seekToBeat(it.toDouble()) },
                valueRange = 0f..playbackState.totalBeats.toFloat().coerceAtLeast(1f),
                colors = SliderDefaults.colors(thumbColor = ChampagneGold, activeTrackColor = ChampagneGold),
                modifier = Modifier.fillMaxWidth().height(22.dp)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(onClick = { playbackEngine.rewind() }) {
                    Icon(Icons.Filled.FastRewind, "Rewind")
                }
                FilledIconButton(
                    onClick = { playbackEngine.togglePlayPause() },
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = ChampagneGold, contentColor = StudioBg),
                    modifier = Modifier.testTag("waterfall_play_pause_button")
                ) {
                    Icon(if (playbackState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play or Pause")
                }
                IconButton(onClick = { playbackEngine.stop() }) {
                    Icon(Icons.Filled.Stop, "Stop")
                }
                listOf(0.25f, 0.50f, 0.75f, 1.0f, 1.25f).forEach { spd ->
                    FilterChip(
                        selected = abs(playbackState.speedMultiplier - spd) < 0.02f,
                        onClick = { playbackEngine.setSpeed(spd) },
                        label = { Text("${(spd * 100).toInt()}%", style = MaterialTheme.typography.labelSmall) }
                    )
                }
                FilterChip(
                    selected = playbackState.loopEnabled,
                    onClick = onOpenLoopDialog,
                    label = {
                        Text(
                            if (playbackState.loopEnabled) "Loop ${playbackState.loopStartMeasure + 1}-${playbackState.loopEndMeasure + 1}" else "Loop",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                )
            }
        }
    }
}
