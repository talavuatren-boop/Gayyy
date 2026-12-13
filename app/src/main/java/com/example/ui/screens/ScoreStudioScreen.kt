package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audio.HandPlaybackMode
import com.example.audio.PlaybackEngine
import com.example.audio.PlaybackState
import com.example.data.repository.LoadedScoreContent
import com.example.music.model.*
import com.example.ui.components.ConcertPedalConsole
import com.example.ui.notation.NotationLayoutEngine
import com.example.ui.notation.ReferenceSheetViewer
import com.example.ui.notation.SheetMusicPageCanvas
import com.example.ui.theme.*
import com.example.ui.viewmodel.PianoStudioViewModel

enum class ScoreViewFitMode {
    FIT_WIDTH,
    FIT_PAGE,
    CUSTOM_ZOOM
}

@Composable
fun ScoreStudioScreen(
    activeContent: LoadedScoreContent?,
    playbackState: PlaybackState,
    playbackEngine: PlaybackEngine,
    viewModel: PianoStudioViewModel,
    onExportMusicXmlClick: (String) -> Unit,
    onExportMidiClick: (String) -> Unit,
    onExportPdfClick: (String) -> Unit,
    onNavigateToPlayer: () -> Unit,
    onNavigateToAiLab: () -> Unit,
    fullscreen: Boolean,
    onToggleFullscreen: (Boolean) -> Unit
) {
    if (fullscreen) {
        BackHandler { onToggleFullscreen(false) }
    }

    when (activeContent) {
        null -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(StudioBg),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = MuseBlueBright)
            }
        }
        is LoadedScoreContent.PdfReference -> {
            ReferenceSheetViewer(
                file = activeContent.file,
                title = activeContent.entity.title,
                isPdf = true,
                onNavigateToAiLab = onNavigateToAiLab
            )
        }
        is LoadedScoreContent.ImageReference -> {
            ReferenceSheetViewer(
                file = activeContent.file,
                title = activeContent.entity.title,
                isPdf = false,
                onNavigateToAiLab = onNavigateToAiLab
            )
        }
        is LoadedScoreContent.Notation -> {
            NotationScoreStudioContent(
                score = activeContent.score,
                playbackState = playbackState,
                playbackEngine = playbackEngine,
                viewModel = viewModel,
                onExportMusicXmlClick = { onExportMusicXmlClick(activeContent.score.title) },
                onExportMidiClick = { onExportMidiClick(activeContent.score.title) },
                onExportPdfClick = { onExportPdfClick(activeContent.score.title) },
                onNavigateToPlayer = onNavigateToPlayer,
                fullscreen = fullscreen,
                onToggleFullscreen = onToggleFullscreen
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotationScoreStudioContent(
    score: ScoreDocument,
    playbackState: PlaybackState,
    playbackEngine: PlaybackEngine,
    viewModel: PianoStudioViewModel,
    onExportMusicXmlClick: () -> Unit,
    onExportMidiClick: () -> Unit,
    onExportPdfClick: () -> Unit,
    onNavigateToPlayer: () -> Unit,
    fullscreen: Boolean,
    onToggleFullscreen: (Boolean) -> Unit
) {
    var zoomFactor by remember { mutableFloatStateOf(1.0f) }
    var fitMode by remember { mutableStateOf(ScoreViewFitMode.FIT_WIDTH) }
    var continuousScroll by remember { mutableStateOf(true) }
    var currentPageIndex by remember(score.id) { mutableIntStateOf(0) }
    var autoScroll by remember { mutableStateOf(true) }
    var showFingerings by remember { mutableStateOf(false) }
    var editMode by remember { mutableStateOf(false) }

    var selectedMeasureIndex by remember(score.id) { mutableIntStateOf(0) }
    var selectedNote by remember(score.id) { mutableStateOf<ScoreNote?>(null) }
    var targetBeatForAdd by remember { mutableDoubleStateOf(0.0) }
    var showMetadataDialog by remember { mutableStateOf(false) }
    var showLoopDialog by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }

    var editorHand by remember { mutableStateOf(Hand.RIGHT) }
    var editorNoteType by remember { mutableStateOf(NoteType.QUARTER) }
    var editorDotted by remember { mutableStateOf(false) }
    var editorPitchMidi by remember { mutableIntStateOf(60) }

    val pagePlan = remember(score) {
        NotationLayoutEngine.layout(score, measuresPerSystem = 4)
    }

    val listState = rememberLazyListState()
    val beatProvider: () -> Double = remember(playbackEngine) {
        { playbackEngine.interpolatedBeat() }
    }

    LaunchedEffect(playbackState.currentMeasureIndex, autoScroll) {
        if (autoScroll) {
            val targetPage = pagePlan.allMeasures
                .getOrNull(playbackState.currentMeasureIndex)
                ?.pageIndex
                ?.coerceIn(0, (pagePlan.pages.size - 1).coerceAtLeast(0))
                ?: return@LaunchedEffect
            if (currentPageIndex != targetPage) {
                currentPageIndex = targetPage
                if (continuousScroll) {
                    listState.animateScrollToItem(targetPage)
                }
            }
        }
    }

    val insertNoteAction: () -> Unit = {
        val pitch = Pitch.fromMidi(editorPitchMidi, preferFlat = score.keySignature.fifths < 0)
        val keyAlter = score.keySignature.keyAlterForStep(pitch.step)
        val acc = if (pitch.alter != keyAlter) {
            when (pitch.alter) {
                1 -> Accidental.SHARP
                -1 -> Accidental.FLAT
                0 -> Accidental.NATURAL
                else -> Accidental.NONE
            }
        } else Accidental.NONE
        viewModel.addNoteToMeasure(
            measureIndex = selectedMeasureIndex,
            hand = editorHand,
            pitch = pitch,
            noteType = editorNoteType,
            startBeatInMeasure = targetBeatForAdd,
            accidental = acc,
            dotted = editorDotted
        )
        val stepAdvance = if (editorDotted) editorNoteType.baseBeats * 1.5 else editorNoteType.baseBeats
        val nextB = targetBeatForAdd + stepAdvance
        if (nextB < score.timeSignature.measureQuarterBeats) {
            targetBeatForAdd = snapBeat(nextB)
        } else {
            targetBeatForAdd = 0.0
            if (selectedMeasureIndex < score.measures.lastIndex) selectedMeasureIndex++
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioBg)
    ) {
        val isWideWorkspace = maxWidth >= 720.dp

        Column(modifier = Modifier.fillMaxSize()) {
            // Slim Single-Row Score Studio Header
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = score.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = StudioTextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${score.keySignature.displayName} · ${score.timeSignature.displayName} · ${score.tempoBpm} BPM · ${score.measures.size} bars",
                                style = MaterialTheme.typography.labelSmall,
                                color = StudioTextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        FilterChip(
                            selected = editMode,
                            onClick = { editMode = !editMode },
                            shape = RoundedCornerShape(50),
                            leadingIcon = {
                                Icon(
                                    imageVector = if (editMode) Icons.Filled.Edit else Icons.Outlined.Edit,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            label = { Text("Edit", style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MuseBlueContainer,
                                selectedLabelColor = MuseBlueBright,
                                selectedLeadingIconColor = MuseBlueBright
                            ),
                            modifier = Modifier.testTag("toggle_edit_mode")
                        )

                        IconButton(
                            onClick = { onToggleFullscreen(!fullscreen) },
                            modifier = Modifier.size(34.dp).testTag("fullscreen_toggle_button")
                        ) {
                            Icon(
                                imageVector = if (fullscreen) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                                contentDescription = "Toggle fullscreen",
                                tint = StudioTextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }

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
                                .testTag("score_settings_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Settings,
                                    contentDescription = "Score settings",
                                    tint = if (showSettingsSheet) MuseBlueBright else StudioTextPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    "Settings",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (showSettingsSheet) MuseBlueBright else StudioTextPrimary
                                )
                            }
                        }
                    }
                    HorizontalDivider(thickness = 0.6.dp, color = StudioBorder.copy(alpha = 0.55f))
                }
            }

            // Compact Phone Editor Strip when Edit mode is toggled on
            if (!isWideWorkspace) {
                AnimatedVisibility(visible = editMode) {
                    NotationEditorToolbar(
                        measureIndex = selectedMeasureIndex,
                        measureCount = score.measures.size,
                        targetBeat = targetBeatForAdd,
                        selectedNote = selectedNote,
                        editorHand = editorHand,
                        editorNoteType = editorNoteType,
                        editorDotted = editorDotted,
                        editorPitchMidi = editorPitchMidi,
                        onHandChange = { editorHand = it },
                        onNoteTypeChange = { editorNoteType = it },
                        onToggleDot = { editorDotted = !editorDotted },
                        onPitchShift = { delta -> editorPitchMidi = (editorPitchMidi + delta).coerceIn(36, 96) },
                        onBeatShift = { delta ->
                            val maxB = score.timeSignature.measureQuarterBeats - 0.25
                            targetBeatForAdd = snapBeat((targetBeatForAdd + delta).coerceIn(0.0, maxB))
                        },
                        onInsertNote = insertNoteAction,
                        onInsertRest = {
                            viewModel.addNoteToMeasure(
                                measureIndex = selectedMeasureIndex,
                                hand = editorHand,
                                pitch = null,
                                noteType = editorNoteType,
                                startBeatInMeasure = targetBeatForAdd,
                                dotted = editorDotted
                            )
                        },
                        onTransposeSelected = { delta ->
                            val n = selectedNote ?: return@NotationEditorToolbar
                            viewModel.transposeNoteInMeasure(selectedMeasureIndex, n.id, delta)
                        },
                        onDeleteSelected = {
                            val n = selectedNote ?: return@NotationEditorToolbar
                            viewModel.deleteNoteFromMeasure(selectedMeasureIndex, n.id)
                            selectedNote = null
                        },
                        onAddMeasure = { viewModel.appendMeasure() },
                        onRemoveLastMeasure = {
                            viewModel.removeLastMeasure()
                            selectedMeasureIndex = selectedMeasureIndex.coerceAtMost((score.measures.size - 2).coerceAtLeast(0))
                        },
                        onStampPedal = { pType, isDown ->
                            viewModel.stampPedalOnMeasure(selectedMeasureIndex, targetBeatForAdd, pType, isDown)
                        },
                        onClearPedals = { viewModel.clearPedalsFromScore() }
                    )
                }
            }

            // Split Workspace: Docked Left Palettes (on wide screens) + Spacious Sheet Music Desk
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (isWideWorkspace && !fullscreen) {
                    MuseScorePalettesSidebar(
                        editMode = editMode,
                        measureIndex = selectedMeasureIndex,
                        measureCount = score.measures.size,
                        targetBeat = targetBeatForAdd,
                        selectedNote = selectedNote,
                        editorHand = editorHand,
                        editorNoteType = editorNoteType,
                        editorDotted = editorDotted,
                        editorPitchMidi = editorPitchMidi,
                        onToggleEditMode = { editMode = !editMode },
                        onHandChange = { editorHand = it },
                        onNoteTypeChange = { editorNoteType = it },
                        onToggleDot = { editorDotted = !editorDotted },
                        onPitchShift = { delta -> editorPitchMidi = (editorPitchMidi + delta).coerceIn(36, 96) },
                        onBeatShift = { delta ->
                            val maxB = score.timeSignature.measureQuarterBeats - 0.25
                            targetBeatForAdd = snapBeat((targetBeatForAdd + delta).coerceIn(0.0, maxB))
                        },
                        onInsertNote = insertNoteAction,
                        onInsertRest = {
                            viewModel.addNoteToMeasure(
                                measureIndex = selectedMeasureIndex,
                                hand = editorHand,
                                pitch = null,
                                noteType = editorNoteType,
                                startBeatInMeasure = targetBeatForAdd,
                                dotted = editorDotted
                            )
                        },
                        onTransposeSelected = { delta ->
                            val n = selectedNote ?: return@MuseScorePalettesSidebar
                            viewModel.transposeNoteInMeasure(selectedMeasureIndex, n.id, delta)
                        },
                        onDeleteSelected = {
                            val n = selectedNote ?: return@MuseScorePalettesSidebar
                            viewModel.deleteNoteFromMeasure(selectedMeasureIndex, n.id)
                            selectedNote = null
                        },
                        onAddMeasure = { viewModel.appendMeasure() },
                        onRemoveLastMeasure = {
                            viewModel.removeLastMeasure()
                            selectedMeasureIndex = selectedMeasureIndex.coerceAtMost((score.measures.size - 2).coerceAtLeast(0))
                        },
                        onStampPedal = { pType, isDown ->
                            viewModel.stampPedalOnMeasure(selectedMeasureIndex, targetBeatForAdd, pType, isDown)
                        },
                        onClearPedals = { viewModel.clearPedalsFromScore() }
                    )
                }

                // Sheet Music Paper Desk
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(StudioBg)
                ) {
                    val baseWidth = (maxWidth - 20.dp).coerceAtLeast(240.dp)
                    val pageRenderWidth = (baseWidth * zoomFactor).coerceAtLeast(260.dp)
                    val listWidth = maxOf(maxWidth, pageRenderWidth + 20.dp)
                    val hScroll = rememberScrollState()

                    if (continuousScroll) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .horizontalScroll(hScroll)
                        ) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .width(listWidth)
                                    .fillMaxHeight(),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                items(pagePlan.pages, key = { it.pageIndex }) { page ->
                                    SheetMusicPageCanvas(
                                        score = score,
                                        page = page,
                                        totalPages = pagePlan.pages.size,
                                        activeNoteIds = playbackState.activeNoteIds,
                                        selectedNoteId = selectedNote?.id,
                                        selectedMeasureIndex = selectedMeasureIndex,
                                        fingerMap = playbackState.activeFingers,
                                        showFingerings = showFingerings,
                                        editMode = editMode,
                                        isPlaying = playbackState.isPlaying,
                                        currentBeatSnapshot = playbackState.currentBeat,
                                        beatProvider = beatProvider,
                                        onNoteOrMeasureTapped = { mIdx, tappedNote, beat ->
                                            selectedMeasureIndex = mIdx
                                            selectedNote = tappedNote
                                            targetBeatForAdd = beat
                                            if (!editMode) {
                                                val tl = score.measureTimelines.getOrNull(mIdx)
                                                if (tl != null) {
                                                    playbackEngine.seekToBeat(tl.startBeatGlobal + beat)
                                                }
                                            } else if (tappedNote?.pitch != null) {
                                                editorPitchMidi = tappedNote.pitch.midiNumber
                                                editorHand = tappedNote.hand
                                            }
                                        },
                                        modifier = Modifier.width(pageRenderWidth)
                                    )
                                }
                            }
                        }
                    } else {
                        val page = pagePlan.pages.getOrNull(currentPageIndex.coerceIn(0, (pagePlan.pages.size - 1).coerceAtLeast(0)))
                        if (page != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .horizontalScroll(hScroll)
                                    .verticalScroll(rememberScrollState())
                                    .padding(10.dp),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                SheetMusicPageCanvas(
                                    score = score,
                                    page = page,
                                    totalPages = pagePlan.pages.size,
                                    activeNoteIds = playbackState.activeNoteIds,
                                    selectedNoteId = selectedNote?.id,
                                    selectedMeasureIndex = selectedMeasureIndex,
                                    fingerMap = playbackState.activeFingers,
                                    showFingerings = showFingerings,
                                    editMode = editMode,
                                    isPlaying = playbackState.isPlaying,
                                    currentBeatSnapshot = playbackState.currentBeat,
                                    beatProvider = beatProvider,
                                    onNoteOrMeasureTapped = { mIdx, tappedNote, beat ->
                                        selectedMeasureIndex = mIdx
                                        selectedNote = tappedNote
                                        targetBeatForAdd = beat
                                        if (!editMode) {
                                            val tl = score.measureTimelines.getOrNull(mIdx)
                                            if (tl != null) playbackEngine.seekToBeat(tl.startBeatGlobal + beat)
                                        } else if (tappedNote?.pitch != null) {
                                            editorPitchMidi = tappedNote.pitch.midiNumber
                                            editorHand = tappedNote.hand
                                        }
                                    },
                                    modifier = Modifier.width(pageRenderWidth)
                                )
                            }
                        }
                    }
                }
            }

            // Sleek Compact Bottom Scrubber & Transport
            ScoreTransportBar(
                playbackState = playbackState,
                playbackEngine = playbackEngine,
                onNavigateToPlayer = onNavigateToPlayer
            )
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
                    text = "Score View & Studio Settings",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = StudioTextPrimary
                )

                SettingsSectionCard(title = "Page & Zoom") {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = fitMode == ScoreViewFitMode.FIT_WIDTH,
                            onClick = {
                                fitMode = ScoreViewFitMode.FIT_WIDTH
                                zoomFactor = 1.0f
                            },
                            shape = RoundedCornerShape(50),
                            label = { Text("Fit Width", style = MaterialTheme.typography.labelSmall) }
                        )
                        FilterChip(
                            selected = fitMode == ScoreViewFitMode.FIT_PAGE,
                            onClick = {
                                fitMode = ScoreViewFitMode.FIT_PAGE
                                zoomFactor = 0.78f
                            },
                            shape = RoundedCornerShape(50),
                            label = { Text("Fit Page", style = MaterialTheme.typography.labelSmall) }
                        )
                        FilledTonalIconButton(
                            onClick = {
                                fitMode = ScoreViewFitMode.CUSTOM_ZOOM
                                zoomFactor = (zoomFactor - 0.15f).coerceAtLeast(0.55f)
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Outlined.ZoomOut, contentDescription = "Zoom out", modifier = Modifier.size(16.dp))
                        }
                        Text("${(zoomFactor * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = MuseBlueBright)
                        FilledTonalIconButton(
                            onClick = {
                                fitMode = ScoreViewFitMode.CUSTOM_ZOOM
                                zoomFactor = (zoomFactor + 0.15f).coerceAtMost(2.0f)
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Outlined.ZoomIn, contentDescription = "Zoom in", modifier = Modifier.size(16.dp))
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Auto-Scroll During Playback", style = MaterialTheme.typography.bodyMedium, color = StudioTextPrimary)
                        Switch(checked = autoScroll, onCheckedChange = { autoScroll = it })
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Show Fingerings (1–5)", style = MaterialTheme.typography.bodyMedium, color = StudioTextPrimary)
                        Switch(checked = showFingerings, onCheckedChange = { showFingerings = it })
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            if (continuousScroll) "Continuous Vertical Scroll" else "Single Page View",
                            style = MaterialTheme.typography.bodyMedium,
                            color = StudioTextPrimary
                        )
                        Switch(checked = continuousScroll, onCheckedChange = { continuousScroll = it })
                    }

                    if (pagePlan.pages.size > 1) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Jump to Page", style = MaterialTheme.typography.labelMedium, color = StudioTextSecondary)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                IconButton(
                                    onClick = { if (currentPageIndex > 0) currentPageIndex-- },
                                    enabled = currentPageIndex > 0,
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = "Prev page")
                                }
                                Text("Page ${currentPageIndex + 1}/${pagePlan.pages.size}", style = MaterialTheme.typography.labelMedium)
                                IconButton(
                                    onClick = { if (currentPageIndex < pagePlan.pages.lastIndex) currentPageIndex++ },
                                    enabled = currentPageIndex < pagePlan.pages.lastIndex,
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = "Next page")
                                }
                            }
                        }
                    }
                }

                SettingsSectionCard(title = "Playback & Practice") {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(0.25f, 0.50f, 0.75f, 1.0f, 1.25f).forEach { spd ->
                            FilterChip(
                                selected = kotlin.math.abs(playbackState.speedMultiplier - spd) < 0.02f,
                                onClick = { playbackEngine.setSpeed(spd) },
                                shape = RoundedCornerShape(50),
                                label = { Text("${(spd * 100).toInt()}%", style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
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
                                            HandPlaybackMode.RIGHT_ONLY -> "RH Solo"
                                            HandPlaybackMode.LEFT_ONLY -> "LH Solo"
                                        },
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            )
                        }
                        FilterChip(
                            selected = playbackState.loopEnabled,
                            onClick = {
                                showSettingsSheet = false
                                showLoopDialog = true
                            },
                            shape = RoundedCornerShape(50),
                            leadingIcon = { Icon(Icons.Outlined.Repeat, null, modifier = Modifier.size(14.dp)) },
                            label = {
                                Text(
                                    if (playbackState.loopEnabled) "Loop ${playbackState.loopStartMeasure + 1}-${playbackState.loopEndMeasure + 1}" else "Loop",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        )
                    }
                }

                SettingsSectionCard(title = "Pedal Lyre & Full Score Pedal") {
                    ConcertPedalConsole(
                        softDown = playbackState.softPedal,
                        sostenutoDown = playbackState.sostenutoPedal,
                        sustainDown = playbackState.sustainPedal,
                        fullPedalPiece = playbackState.fullPedalPiece,
                        onToggleSoft = { playbackEngine.setSoftPedal(!playbackState.softPedal) },
                        onToggleSostenuto = { playbackEngine.setSostenutoPedal(!playbackState.sostenutoPedal) },
                        onToggleSustain = { playbackEngine.setSustainPedal(!playbackState.sustainPedal) },
                        onToggleFullPedalPiece = { viewModel.applyFullPedalToWholeScore() },
                        compact = false
                    )
                }

                SettingsSectionCard(title = "Score Properties & Export") {
                    OutlinedButton(
                        onClick = {
                            showSettingsSheet = false
                            showMetadataDialog = true
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.Tune, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Edit Title, Key, Meter & Tempo")
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                showSettingsSheet = false
                                onExportPdfClick()
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("PDF", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = {
                                showSettingsSheet = false
                                onExportMusicXmlClick()
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("MusicXML", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = {
                                showSettingsSheet = false
                                onExportMidiClick()
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("MIDI", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }

    if (showMetadataDialog) {
        ScoreMetadataDialog(
            score = score,
            onDismiss = { showMetadataDialog = false },
            onConfirm = { title, composer, bpm, fifths, beats, beatType ->
                showMetadataDialog = false
                viewModel.updateScoreSettings(title, composer, bpm, fifths, beats, beatType)
            }
        )
    }

    if (showLoopDialog) {
        LoopMeasuresDialog(
            measureCount = score.measures.size,
            enabled = playbackState.loopEnabled,
            startMeasure = playbackState.loopStartMeasure,
            endMeasure = playbackState.loopEndMeasure,
            onDismiss = { showLoopDialog = false },
            onApply = { enabled, s, e ->
                showLoopDialog = false
                playbackEngine.setLoop(enabled, s, e)
            }
        )
    }
}

@Composable
private fun MuseScorePalettesSidebar(
    editMode: Boolean,
    measureIndex: Int,
    measureCount: Int,
    targetBeat: Double,
    selectedNote: ScoreNote?,
    editorHand: Hand,
    editorNoteType: NoteType,
    editorDotted: Boolean,
    editorPitchMidi: Int,
    onToggleEditMode: () -> Unit,
    onHandChange: (Hand) -> Unit,
    onNoteTypeChange: (NoteType) -> Unit,
    onToggleDot: () -> Unit,
    onPitchShift: (Int) -> Unit,
    onBeatShift: (Double) -> Unit,
    onInsertNote: () -> Unit,
    onInsertRest: () -> Unit,
    onTransposeSelected: (Int) -> Unit,
    onDeleteSelected: () -> Unit,
    onAddMeasure: () -> Unit,
    onRemoveLastMeasure: () -> Unit,
    onStampPedal: (PedalType, Boolean) -> Unit,
    onClearPedals: () -> Unit
) {
    Surface(
        color = StudioSurface,
        modifier = Modifier
            .width(236.dp)
            .fillMaxHeight()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "PALETTES & INPUT",
                    style = MaterialTheme.typography.labelSmall,
                    color = StudioTextMuted,
                    fontWeight = FontWeight.Bold
                )
                Switch(
                    checked = editMode,
                    onCheckedChange = { onToggleEditMode() }
                )
            }

            HorizontalDivider(color = StudioBorder)

            // Cursor / Measure section
            Surface(
                color = StudioSurfaceElevated,
                border = BorderStroke(1.dp, StudioBorder),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Measure M.${measureIndex + 1}/$measureCount", style = MaterialTheme.typography.labelMedium, color = MuseBlueBright)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(onClick = { onBeatShift(-0.5) }, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(28.dp)) {
                            Text("-0.5b", style = MaterialTheme.typography.labelSmall)
                        }
                        Text("Beat ${"%.2f".format(targetBeat)}", style = MaterialTheme.typography.labelSmall, color = StudioTextPrimary)
                        OutlinedButton(onClick = { onBeatShift(0.5) }, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(28.dp)) {
                            Text("+0.5b", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            // Staff / Hand
            Text("STAFF", style = MaterialTheme.typography.labelSmall, color = StudioTextMuted)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                FilterChip(
                    selected = editorHand == Hand.RIGHT,
                    onClick = { onHandChange(Hand.RIGHT) },
                    label = { Text("RH Treble", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = editorHand == Hand.LEFT,
                    onClick = { onHandChange(Hand.LEFT) },
                    label = { Text("LH Bass", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.weight(1f)
                )
            }

            // Duration Palette
            Text("NOTE DURATION", style = MaterialTheme.typography.labelSmall, color = StudioTextMuted)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                NoteType.entries.chunked(3).forEach { rowTypes ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                        rowTypes.forEach { nt ->
                            FilterChip(
                                selected = editorNoteType == nt,
                                onClick = { onNoteTypeChange(nt) },
                                label = { Text(nt.displayName, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                FilterChip(
                    selected = editorDotted,
                    onClick = onToggleDot,
                    label = { Text("Dotted (1.5x)", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Pitch & Insert
            Text("PITCH & INSERT", style = MaterialTheme.typography.labelSmall, color = StudioTextMuted)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = { onPitchShift(-1) }, modifier = Modifier.height(32.dp), contentPadding = PaddingValues(horizontal = 10.dp)) { Text("-1st") }
                Text(midiNoteName(editorPitchMidi), style = MaterialTheme.typography.titleSmall, color = ChampagneGoldBright)
                OutlinedButton(onClick = { onPitchShift(1) }, modifier = Modifier.height(32.dp), contentPadding = PaddingValues(horizontal = 10.dp)) { Text("+1st") }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onInsertNote,
                    colors = ButtonDefaults.buttonColors(containerColor = MuseBlue, contentColor = StudioTextPrimary),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.weight(1f).testTag("editor_insert_note_button")
                ) {
                    Text("+ Note", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = onInsertRest,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("+ Rest", style = MaterialTheme.typography.labelMedium)
                }
            }

            if (selectedNote != null) {
                HorizontalDivider(color = StudioBorder)
                Text("SELECTED NOTE", style = MaterialTheme.typography.labelSmall, color = MuseBlueBright)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { onTransposeSelected(1) }, modifier = Modifier.weight(1f).height(32.dp), contentPadding = PaddingValues(0.dp)) { Text("+1st") }
                    OutlinedButton(onClick = { onTransposeSelected(-1) }, modifier = Modifier.weight(1f).height(32.dp), contentPadding = PaddingValues(0.dp)) { Text("-1st") }
                    IconButton(onClick = onDeleteSelected, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.DeleteOutline, "Delete note", tint = StudioError, modifier = Modifier.size(18.dp))
                    }
                }
            }

            HorizontalDivider(color = StudioBorder)
            Text("MEASURES", style = MaterialTheme.typography.labelSmall, color = StudioTextMuted)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = onAddMeasure, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) { Text("+ Bar") }
                OutlinedButton(onClick = onRemoveLastMeasure, enabled = measureCount > 1, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) { Text("- Bar") }
            }

            HorizontalDivider(color = StudioBorder)
            Text("PEDALS (M.${measureIndex + 1})", style = MaterialTheme.typography.labelSmall, color = ChampagneGoldBright)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { onStampPedal(PedalType.SUSTAIN, true) },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    modifier = Modifier.weight(1f).height(32.dp)
                ) { Text("Ped.", style = MaterialTheme.typography.labelSmall) }
                OutlinedButton(
                    onClick = { onStampPedal(PedalType.SUSTAIN, false) },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    modifier = Modifier.weight(1f).height(32.dp)
                ) { Text("* Lift", style = MaterialTheme.typography.labelSmall) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { onStampPedal(PedalType.SOSTENUTO, true) },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    modifier = Modifier.weight(1f).height(32.dp)
                ) { Text("Sost.", style = MaterialTheme.typography.labelSmall) }
                OutlinedButton(
                    onClick = { onStampPedal(PedalType.UNA_CORDA, true) },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    modifier = Modifier.weight(1f).height(32.dp)
                ) { Text("una c.", style = MaterialTheme.typography.labelSmall) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { onStampPedal(PedalType.UNA_CORDA, false) },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    modifier = Modifier.weight(1f).height(32.dp)
                ) { Text("tre c.", style = MaterialTheme.typography.labelSmall) }
                OutlinedButton(
                    onClick = onClearPedals,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    modifier = Modifier.weight(1f).height(32.dp)
                ) { Text("Clear Ped", style = MaterialTheme.typography.labelSmall, color = StudioError) }
            }
        }
    }
}

@Composable
private fun NotationEditorToolbar(
    measureIndex: Int,
    measureCount: Int,
    targetBeat: Double,
    selectedNote: ScoreNote?,
    editorHand: Hand,
    editorNoteType: NoteType,
    editorDotted: Boolean,
    editorPitchMidi: Int,
    onHandChange: (Hand) -> Unit,
    onNoteTypeChange: (NoteType) -> Unit,
    onToggleDot: () -> Unit,
    onPitchShift: (Int) -> Unit,
    onBeatShift: (Double) -> Unit,
    onInsertNote: () -> Unit,
    onInsertRest: () -> Unit,
    onTransposeSelected: (Int) -> Unit,
    onDeleteSelected: () -> Unit,
    onAddMeasure: () -> Unit,
    onRemoveLastMeasure: () -> Unit,
    onStampPedal: (PedalType, Boolean) -> Unit,
    onClearPedals: () -> Unit
) {
    Surface(
        color = MuseBlueContainer.copy(alpha = 0.72f),
        shape = RoundedCornerShape(bottomStart = 14.dp, bottomEnd = 14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("M.${measureIndex + 1}/$measureCount", style = MaterialTheme.typography.labelSmall, color = MuseBlueBright)
                FilledTonalIconButton(onClick = { onBeatShift(-0.5) }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Beat -0.5", modifier = Modifier.size(16.dp))
                }
                Text("B.${"%.2f".format(targetBeat)}", style = MaterialTheme.typography.labelSmall, color = StudioTextPrimary)
                FilledTonalIconButton(onClick = { onBeatShift(0.5) }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Beat +0.5", modifier = Modifier.size(16.dp))
                }
                FilterChip(selected = editorHand == Hand.RIGHT, onClick = { onHandChange(Hand.RIGHT) }, shape = RoundedCornerShape(50), label = { Text("RH") })
                FilterChip(selected = editorHand == Hand.LEFT, onClick = { onHandChange(Hand.LEFT) }, shape = RoundedCornerShape(50), label = { Text("LH") })
                OutlinedButton(onClick = { onPitchShift(-1) }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(30.dp)) { Text("-1") }
                Text(midiNoteName(editorPitchMidi), style = MaterialTheme.typography.labelLarge, color = ChampagneGoldBright)
                OutlinedButton(onClick = { onPitchShift(1) }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(30.dp)) { Text("+1") }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                NoteType.entries.forEach { nt ->
                    FilterChip(
                        selected = editorNoteType == nt,
                        onClick = { onNoteTypeChange(nt) },
                        shape = RoundedCornerShape(50),
                        label = { Text(nt.displayName) }
                    )
                }
                FilterChip(selected = editorDotted, onClick = onToggleDot, shape = RoundedCornerShape(50), label = { Text("Dot •") })
                Button(
                    onClick = onInsertNote,
                    colors = ButtonDefaults.buttonColors(containerColor = MuseBlue, contentColor = StudioTextPrimary),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("editor_insert_note_button")
                ) {
                    Text("+ Note")
                }
                OutlinedButton(onClick = onInsertRest, shape = RoundedCornerShape(12.dp)) { Text("+ Rest") }
                if (selectedNote != null) {
                    OutlinedButton(onClick = { onTransposeSelected(1) }, shape = RoundedCornerShape(10.dp)) { Text("↑1") }
                    OutlinedButton(onClick = { onTransposeSelected(-1) }, shape = RoundedCornerShape(10.dp)) { Text("↓1") }
                    IconButton(onClick = onDeleteSelected) {
                        Icon(Icons.Outlined.DeleteOutline, "Delete note", tint = StudioError)
                    }
                }
                OutlinedButton(onClick = onAddMeasure, shape = RoundedCornerShape(10.dp)) { Text("+Bar") }
                OutlinedButton(onClick = onRemoveLastMeasure, enabled = measureCount > 1, shape = RoundedCornerShape(10.dp)) { Text("-Bar") }
                OutlinedButton(onClick = { onStampPedal(PedalType.SUSTAIN, true) }, shape = RoundedCornerShape(10.dp)) { Text("+Ped.") }
                OutlinedButton(onClick = { onStampPedal(PedalType.SUSTAIN, false) }, shape = RoundedCornerShape(10.dp)) { Text("+*") }
                OutlinedButton(onClick = { onStampPedal(PedalType.SOSTENUTO, true) }, shape = RoundedCornerShape(10.dp)) { Text("+Sost.") }
                OutlinedButton(onClick = { onStampPedal(PedalType.UNA_CORDA, true) }, shape = RoundedCornerShape(10.dp)) { Text("+una c.") }
                OutlinedButton(onClick = { onStampPedal(PedalType.UNA_CORDA, false) }, shape = RoundedCornerShape(10.dp)) { Text("+tre c.") }
                OutlinedButton(onClick = onClearPedals, shape = RoundedCornerShape(10.dp)) { Text("Clr Ped", color = StudioError) }
            }
        }
    }
}

@Composable
fun ScoreTransportBar(
    playbackState: PlaybackState,
    playbackEngine: PlaybackEngine,
    onNavigateToPlayer: () -> Unit
) {
    Surface(
        color = StudioSurface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(thickness = 0.6.dp, color = StudioBorder.copy(alpha = 0.55f))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "M.${playbackState.currentMeasureIndex + 1}/${playbackState.measureCount}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MuseBlueBright
                    )
                    Slider(
                        value = playbackState.currentBeat.toFloat().coerceIn(0f, playbackState.totalBeats.toFloat().coerceAtLeast(1f)),
                        onValueChange = { playbackEngine.seekToBeat(it.toDouble()) },
                        valueRange = 0f..playbackState.totalBeats.toFloat().coerceAtLeast(1f),
                        colors = SliderDefaults.colors(
                            thumbColor = MuseBlueBright,
                            activeTrackColor = MuseBlue,
                            inactiveTrackColor = StudioSurfaceHighest
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(22.dp)
                    )
                    Text(
                        text = "${playbackState.effectiveBpm} BPM",
                        style = MaterialTheme.typography.labelSmall,
                        color = StudioTextSecondary
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${(playbackState.speedMultiplier * 100).toInt()}% · ${
                            when (playbackState.handMode) {
                                HandPlaybackMode.BOTH -> "Both"
                                HandPlaybackMode.RIGHT_ONLY -> "RH"
                                HandPlaybackMode.LEFT_ONLY -> "LH"
                            }
                        }",
                        style = MaterialTheme.typography.labelSmall,
                        color = StudioTextMuted
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalIconButton(
                            onClick = { playbackEngine.rewind() },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = StudioSurfaceElevated,
                                contentColor = StudioTextPrimary
                            ),
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Filled.FastRewind, contentDescription = "Rewind", modifier = Modifier.size(17.dp))
                        }
                        FilledIconButton(
                            onClick = { playbackEngine.togglePlayPause() },
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MuseBlue,
                                contentColor = StudioTextPrimary
                            ),
                            modifier = Modifier.size(38.dp).testTag("score_play_pause_button")
                        ) {
                            Icon(
                                imageVector = if (playbackState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        FilledTonalIconButton(
                            onClick = { playbackEngine.stop() },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = StudioSurfaceElevated,
                                contentColor = StudioTextPrimary
                            ),
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Filled.Stop, contentDescription = "Stop", modifier = Modifier.size(17.dp))
                        }
                    }

                    FilledTonalButton(
                        onClick = onNavigateToPlayer,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = StudioSurfaceElevated,
                            contentColor = ChampagneGoldBright
                        ),
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Icon(Icons.Outlined.Piano, null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Play Keys", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun ScoreMetadataDialog(
    score: ScoreDocument,
    onDismiss: () -> Unit,
    onConfirm: (title: String, composer: String, tempoBpm: Int, fifths: Int, beats: Int, beatType: Int) -> Unit
) {
    var title by remember { mutableStateOf(score.title) }
    var composer by remember { mutableStateOf(score.composer) }
    var bpm by remember { mutableStateOf(score.tempoBpm.toString()) }
    var fifths by remember { mutableIntStateOf(score.keySignature.fifths) }
    var beats by remember { mutableIntStateOf(score.timeSignature.beats) }
    var beatType by remember { mutableIntStateOf(score.timeSignature.beatType) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Score Properties") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true)
                OutlinedTextField(value = composer, onValueChange = { composer = it }, label = { Text("Composer") }, singleLine = true)
                OutlinedTextField(value = bpm, onValueChange = { bpm = it.filter { c -> c.isDigit() } }, label = { Text("Tempo (BPM)") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Key Fifths: $fifths (${KeySignature(fifths).displayName})", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { if (fifths > -7) fifths-- }) { Text("-") }
                    OutlinedButton(onClick = { if (fifths < 7) fifths++ }) { Text("+") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Time: $beats/$beatType", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { beats = if (beats == 4) 3 else if (beats == 3) 6 else 4; beatType = if (beats == 6) 8 else 4 }) {
                        Text("Cycle")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(title, composer, bpm.toIntOrNull() ?: score.tempoBpm, fifths, beats, beatType) },
                colors = ButtonDefaults.buttonColors(containerColor = MuseBlue, contentColor = StudioTextPrimary)
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun LoopMeasuresDialog(
    measureCount: Int,
    enabled: Boolean,
    startMeasure: Int,
    endMeasure: Int,
    onDismiss: () -> Unit,
    onApply: (Boolean, Int, Int) -> Unit
) {
    val maxIdx = (measureCount - 1).coerceAtLeast(0)
    var isEnabled by remember { mutableStateOf(enabled) }
    var start by remember { mutableIntStateOf(startMeasure.coerceIn(0, maxIdx)) }
    var end by remember { mutableIntStateOf(endMeasure.coerceIn(start, maxIdx)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Measure Loop") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("Enable Loop")
                    Switch(checked = isEnabled, onCheckedChange = { isEnabled = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("Start Measure: ${start + 1}")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { if (start > 0) start-- }) { Text("-") }
                        OutlinedButton(onClick = { if (start < end) start++ }) { Text("+") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("End Measure: ${end + 1}")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { if (end > start) end-- }) { Text("-") }
                        OutlinedButton(onClick = { if (end < maxIdx) end++ }) { Text("+") }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onApply(isEnabled, start, end) },
                colors = ButtonDefaults.buttonColors(containerColor = MuseBlue, contentColor = StudioTextPrimary)
            ) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
