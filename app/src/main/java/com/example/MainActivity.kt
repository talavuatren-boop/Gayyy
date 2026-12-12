package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.audio.PlaybackState
import com.example.audio.SampleLoadState
import com.example.data.repository.LoadedScoreContent
import com.example.ui.components.CompactPedalStatusStrip
import com.example.ui.screens.*
import com.example.ui.theme.*
import com.example.ui.viewmodel.PianoStudioViewModel
import com.example.ui.viewmodel.StudioDestination

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PianoStudioTheme {
                PianoStudioAppShell()
            }
        }
    }
}

private val COMPUTER_PIANO_KEYMAP: Map<Key, Int> = mapOf(
    // Lower octave (C3..B3)
    Key.Z to 48, // C3
    Key.S to 49, // C#3
    Key.X to 50, // D3
    Key.D to 51, // D#3
    Key.C to 52, // E3
    Key.V to 53, // F3
    Key.G to 54, // F#3
    Key.B to 55, // G3
    Key.H to 56, // G#3
    Key.N to 57, // A3
    Key.J to 58, // A#3
    Key.M to 59, // B3
    // Upper octave (C4..E5)
    Key.Q to 60, // C4
    Key.Two to 61, // C#4
    Key.W to 62, // D4
    Key.Three to 63, // D#4
    Key.E to 64, // E4
    Key.R to 65, // F4
    Key.Five to 66, // F#4
    Key.T to 67, // G4
    Key.Six to 68, // G#4
    Key.Y to 69, // A4
    Key.Seven to 70, // A#4
    Key.U to 71, // B4
    Key.I to 72, // C5
    Key.Nine to 73, // C#5
    Key.O to 74, // D5
    Key.Zero to 75, // D#5
    Key.P to 76 // E5
)

@Composable
fun PianoStudioAppShell(
    viewModel: PianoStudioViewModel = viewModel()
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: StudioDestination.LIBRARY.route

    val filteredScores by viewModel.filteredScores.collectAsStateWithLifecycle()
    val filterState by viewModel.filterState.collectAsStateWithLifecycle()
    val activeContent by viewModel.activeContent.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val sampleLoadState by viewModel.sampleLoadState.collectAsStateWithLifecycle()
    val connectedMidiDevices by viewModel.connectedMidiDevices.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()
    val audioImportInfo by viewModel.audioImportInfo.collectAsStateWithLifecycle()
    val onlineCatalog by viewModel.onlineCatalog.collectAsStateWithLifecycle()

    var studioFullscreen by remember { mutableStateOf(false) }
    var showGlobalLoopDialog by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.onAppResume()
                Lifecycle.Event.ON_STOP -> viewModel.onAppPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val heldHardwareKeys = remember { mutableMapOf<Key, Int>() }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(statusMessage) {
        val msg = statusMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    fun navigateTo(dest: StudioDestination) {
        if (dest != StudioDestination.STUDIO) studioFullscreen = false
        navController.navigate(dest.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    val scoreFileImporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importScoreFile(uri) {
                navigateTo(StudioDestination.STUDIO)
            }
        }
    }

    val audioFileImporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importAudioForInspection(uri)
        }
    }

    val musicXmlExporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.recordare.musicxml+xml")
    ) { uri ->
        if (uri != null) viewModel.exportActiveScoreAsMusicXml(uri)
    }

    val midiExporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("audio/midi")
    ) { uri ->
        if (uri != null) viewModel.exportActiveScoreAsMidi(uri)
    }

    val pdfExporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        if (uri != null) viewModel.exportActiveScoreAsPdf(uri)
    }

    val activeScoreId = when (val c = activeContent) {
        is LoadedScoreContent.Notation -> c.entity.id
        is LoadedScoreContent.PdfReference -> c.entity.id
        is LoadedScoreContent.ImageReference -> c.entity.id
        null -> null
    }
    val activeScoreTitle = when (val c = activeContent) {
        is LoadedScoreContent.Notation -> c.score.title
        is LoadedScoreContent.PdfReference -> c.entity.title
        is LoadedScoreContent.ImageReference -> c.entity.title
        null -> "No Score"
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioBg)
            .onPreviewKeyEvent { keyEvent ->
                // Hold Shift on hardware keyboard for Sustain Pedal (CC64)
                if (keyEvent.key == Key.ShiftLeft || keyEvent.key == Key.ShiftRight) {
                    if (currentRoute == StudioDestination.PLAYER.route || currentRoute == StudioDestination.HANDS.route) {
                        when (keyEvent.type) {
                            KeyEventType.KeyDown -> if (keyEvent.nativeKeyEvent.repeatCount == 0) {
                                viewModel.playbackEngine.setSustainPedal(true)
                            }
                            KeyEventType.KeyUp -> viewModel.playbackEngine.setSustainPedal(false)
                        }
                        return@onPreviewKeyEvent true
                    }
                }
                // Play piano notes from computer QWERTY keyboard in Player & Hands screens
                val mappedMidi = COMPUTER_PIANO_KEYMAP[keyEvent.key] ?: return@onPreviewKeyEvent false
                val allowPianoKeys = currentRoute == StudioDestination.PLAYER.route ||
                    currentRoute == StudioDestination.HANDS.route
                if (!allowPianoKeys && keyEvent.type == KeyEventType.KeyDown) {
                    return@onPreviewKeyEvent false
                }
                when (keyEvent.type) {
                    KeyEventType.KeyDown -> {
                        if (keyEvent.nativeKeyEvent.repeatCount == 0 && !heldHardwareKeys.containsKey(keyEvent.key)) {
                            heldHardwareKeys[keyEvent.key] = mappedMidi
                            viewModel.playbackEngine.triggerManualKeyDown(mappedMidi, velocity = 98)
                        }
                        true
                    }
                    KeyEventType.KeyUp -> {
                        val prev = heldHardwareKeys.remove(keyEvent.key)
                        if (prev != null) {
                            viewModel.playbackEngine.triggerManualKeyUp(prev)
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            }
    ) {
        val isWideScreen = maxWidth >= 720.dp
        val showChrome = !(studioFullscreen && currentRoute == StudioDestination.STUDIO.route)

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = StudioBg,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                if (showChrome) {
                    MuseScoreTopWorkspaceBar(
                        isWideScreen = isWideScreen,
                        currentRoute = currentRoute,
                        activeScoreTitle = activeScoreTitle,
                        playbackState = playbackState,
                        sampleLoadState = sampleLoadState,
                        onNavigate = ::navigateTo,
                        onRewind = { viewModel.playbackEngine.rewind() },
                        onTogglePlay = { viewModel.playbackEngine.togglePlayPause() },
                        onStop = { viewModel.playbackEngine.stop() },
                        onToggleMetronome = {
                            viewModel.playbackEngine.setMetronomeEnabled(!playbackState.metronomeEnabled)
                        },
                        onOpenLoop = { showGlobalLoopDialog = true },
                        onRetrySamples = viewModel::retrySampleDownload
                    )
                }
            },
            bottomBar = {
                if (!isWideScreen && showChrome) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(StudioSurface.copy(alpha = 0.96f))
                            .windowInsetsPadding(WindowInsets.navigationBars)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            HorizontalDivider(
                                thickness = 0.6.dp,
                                color = StudioBorder.copy(alpha = 0.55f)
                            )
                            NavigationBar(
                                containerColor = Color.Transparent,
                                contentColor = StudioTextPrimary,
                                tonalElevation = 0.dp,
                                windowInsets = WindowInsets(0, 0, 0, 0),
                                modifier = Modifier.heightIn(min = 62.dp)
                            ) {
                                StudioDestination.entries.forEach { dest ->
                                    val selected = currentRoute == dest.route
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { navigateTo(dest) },
                                        icon = {
                                            Icon(
                                                imageVector = iconForDestination(dest, selected),
                                                contentDescription = dest.label,
                                                modifier = Modifier.size(21.dp)
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = when (dest) {
                                                    StudioDestination.LIBRARY -> "Home"
                                                    StudioDestination.STUDIO -> "Score"
                                                    StudioDestination.PLAYER -> "Player"
                                                    StudioDestination.HANDS -> "Hands"
                                                    StudioDestination.AI_LAB -> "Tools"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = MuseBlueBright,
                                            selectedTextColor = MuseBlueBright,
                                            indicatorColor = MuseBlue.copy(alpha = 0.16f),
                                            unselectedIconColor = StudioTextMuted,
                                            unselectedTextColor = StudioTextMuted
                                        ),
                                        modifier = Modifier.testTag("nav_${dest.route}")
                                    )
                                }
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                NavHost(
                    navController = navController,
                    startDestination = StudioDestination.LIBRARY.route,
                    modifier = Modifier.fillMaxSize(),
                    enterTransition = {
                        fadeIn(tween(240, easing = FastOutSlowInEasing)) +
                            slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { it / 16 } +
                            scaleIn(tween(240, easing = FastOutSlowInEasing), initialScale = 0.985f)
                    },
                    exitTransition = {
                        fadeOut(tween(180, easing = FastOutSlowInEasing)) +
                            slideOutHorizontally(tween(200, easing = FastOutSlowInEasing)) { -it / 24 }
                    },
                    popEnterTransition = {
                        fadeIn(tween(240, easing = FastOutSlowInEasing)) +
                            slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { -it / 16 }
                    },
                    popExitTransition = {
                        fadeOut(tween(180, easing = FastOutSlowInEasing)) +
                            slideOutHorizontally(tween(200, easing = FastOutSlowInEasing)) { it / 24 }
                    }
                ) {
                    composable(StudioDestination.LIBRARY.route) {
                        HomeLibraryScreen(
                            scores = filteredScores,
                            activeScoreId = activeScoreId,
                            filterState = filterState,
                            onlineCatalog = onlineCatalog,
                            onSearchChange = viewModel::updateSearch,
                            onGenreChange = viewModel::updateGenre,
                            onDifficultyChange = viewModel::updateDifficulty,
                            onCollectionTabChange = viewModel::updateCollectionTab,
                            onOpenInStudio = { score ->
                                viewModel.openScore(score.id) {
                                    navigateTo(StudioDestination.STUDIO)
                                }
                            },
                            onOpenInPlayer = { score ->
                                viewModel.openScore(score.id) {
                                    navigateTo(StudioDestination.PLAYER)
                                }
                            },
                            onToggleFavorite = viewModel::toggleFavorite,
                            onDeletePersonal = viewModel::deletePersonalScore,
                            onImportFileClick = {
                                scoreFileImporter.launch(arrayOf("*/*"))
                            },
                            onCreateBlankScoreClick = { title ->
                                viewModel.createNewBlankScore(title) {
                                    navigateTo(StudioDestination.STUDIO)
                                }
                            },
                            onRefreshOnlineCatalog = viewModel::refreshOnlineCatalog,
                            onDownloadOnlineItem = { item ->
                                viewModel.downloadAndImportOnlineItem(item) {
                                    navigateTo(StudioDestination.STUDIO)
                                }
                            },
                            onImportFromUrl = { url, title, composer, genre ->
                                viewModel.importFromInternetUrl(url, title, composer, genre) {
                                    navigateTo(StudioDestination.STUDIO)
                                }
                            }
                        )
                    }

                    composable(StudioDestination.STUDIO.route) {
                        ScoreStudioScreen(
                            activeContent = activeContent,
                            playbackState = playbackState,
                            playbackEngine = viewModel.playbackEngine,
                            viewModel = viewModel,
                            onExportMusicXmlClick = { title ->
                                val safeName = title.replace(Regex("[^A-Za-z0-9_\\- ]"), "").ifBlank { "score" }
                                musicXmlExporter.launch("$safeName.musicxml")
                            },
                            onExportMidiClick = { title ->
                                val safeName = title.replace(Regex("[^A-Za-z0-9_\\- ]"), "").ifBlank { "score" }
                                midiExporter.launch("$safeName.mid")
                            },
                            onExportPdfClick = { title ->
                                val safeName = title.replace(Regex("[^A-Za-z0-9_\\- ]"), "").ifBlank { "score" }
                                pdfExporter.launch("$safeName.pdf")
                            },
                            onNavigateToPlayer = { navigateTo(StudioDestination.PLAYER) },
                            onNavigateToAiLab = { navigateTo(StudioDestination.AI_LAB) },
                            fullscreen = studioFullscreen,
                            onToggleFullscreen = { studioFullscreen = it }
                        )
                    }

                    composable(StudioDestination.PLAYER.route) {
                        PianoPlayerScreen(
                            activeContent = activeContent,
                            playbackState = playbackState,
                            playbackEngine = viewModel.playbackEngine,
                            sampleLoadState = sampleLoadState,
                            connectedMidiDevices = connectedMidiDevices,
                            onRetrySamples = viewModel::retrySampleDownload,
                            onOpenLoopDialog = { showGlobalLoopDialog = true },
                            onNavigateToScore = { navigateTo(StudioDestination.STUDIO) }
                        )
                    }

                    composable(StudioDestination.HANDS.route) {
                        VirtualHandsScreen(
                            activeContent = activeContent,
                            playbackState = playbackState,
                            playbackEngine = viewModel.playbackEngine
                        )
                    }

                    composable(StudioDestination.AI_LAB.route) {
                        AiMusicLabScreen(
                            audioImportInfo = audioImportInfo,
                            onImportAudioClick = {
                                audioFileImporter.launch(arrayOf("audio/*"))
                            },
                            onToggleAudioPreview = viewModel::toggleAudioPreview
                        )
                    }
                }
            }
        }
    }

    if (showGlobalLoopDialog) {
        LoopMeasuresDialog(
            measureCount = playbackState.measureCount,
            enabled = playbackState.loopEnabled,
            startMeasure = playbackState.loopStartMeasure,
            endMeasure = playbackState.loopEndMeasure,
            onDismiss = { showGlobalLoopDialog = false },
            onApply = { enabled, s, e ->
                showGlobalLoopDialog = false
                viewModel.playbackEngine.setLoop(enabled, s, e)
            }
        )
    }
}

@Composable
private fun MuseScoreTopWorkspaceBar(
    isWideScreen: Boolean,
    currentRoute: String,
    activeScoreTitle: String,
    playbackState: PlaybackState,
    sampleLoadState: SampleLoadState,
    onNavigate: (StudioDestination) -> Unit,
    onRewind: () -> Unit,
    onTogglePlay: () -> Unit,
    onStop: () -> Unit,
    onToggleMetronome: () -> Unit,
    onOpenLoop: () -> Unit,
    onRetrySamples: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StudioSurface.copy(alpha = 0.96f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    color = MuseBlue.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.size(32.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Filled.MusicNote,
                            contentDescription = "Piano Studio",
                            tint = MuseBlueBright,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }

                if (isWideScreen) {
                    Text(
                        text = "Piano Studio",
                        style = MaterialTheme.typography.titleSmall,
                        color = StudioTextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    VerticalDivider(modifier = Modifier.height(18.dp), color = StudioBorder.copy(alpha = 0.7f))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        StudioDestination.entries.forEach { dest ->
                            val selected = currentRoute == dest.route
                            val tabLabel = when (dest) {
                                StudioDestination.LIBRARY -> "Home"
                                StudioDestination.STUDIO -> "Score"
                                StudioDestination.PLAYER -> "Player"
                                StudioDestination.HANDS -> "Hands"
                                StudioDestination.AI_LAB -> "Tools"
                            }
                            Surface(
                                color = if (selected) MuseBlue.copy(alpha = 0.18f) else Color.Transparent,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable { onNavigate(dest) }
                                    .testTag("rail_${dest.route}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = iconForDestination(dest, selected),
                                        contentDescription = tabLabel,
                                        tint = if (selected) MuseBlueBright else StudioTextSecondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = tabLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (selected) MuseBlueBright else StudioTextSecondary
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeScoreTitle,
                            style = MaterialTheme.typography.titleSmall,
                            color = StudioTextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subLabel = when (sampleLoadState) {
                            is SampleLoadState.Loading -> "Grand ${sampleLoadState.loadedCount}/${sampleLoadState.totalCount}"
                            is SampleLoadState.Error -> "Acoustic Grand · Tap to sync"
                            else -> "Concert Grand · ${playbackState.effectiveBpm} BPM"
                        }
                        Text(
                            text = subLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (sampleLoadState is SampleLoadState.Error) ChampagneGoldBright else StudioTextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (sampleLoadState is SampleLoadState.Error) Modifier.clickable { onRetrySamples() } else Modifier
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (isWideScreen) {
                    CompactPedalStatusStrip(
                        softDown = playbackState.softPedal,
                        sostenutoDown = playbackState.sostenutoPedal,
                        sustainDown = playbackState.sustainPedal,
                        fullPedalPiece = playbackState.fullPedalPiece
                    )
                    val sampleLabel = when (sampleLoadState) {
                        is SampleLoadState.Loading -> "Grand ${sampleLoadState.loadedCount}/${sampleLoadState.totalCount}"
                        is SampleLoadState.Ready -> "Concert Grand"
                        is SampleLoadState.Error -> "Sync Grand"
                        SampleLoadState.Idle -> "Grand Audio"
                    }
                    val sampleColor = when (sampleLoadState) {
                        is SampleLoadState.Ready -> StudioSuccess
                        else -> ChampagneGoldBright
                    }
                    Surface(
                        color = StudioSurfaceElevated,
                        shape = RoundedCornerShape(50),
                        modifier = if (sampleLoadState is SampleLoadState.Error) {
                            Modifier.clip(RoundedCornerShape(50)).clickable { onRetrySamples() }
                        } else Modifier
                    ) {
                        Text(
                            text = sampleLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = sampleColor,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }

                Surface(
                    color = StudioSurfaceElevated,
                    shape = RoundedCornerShape(50)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "M.${playbackState.currentMeasureIndex + 1}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MuseBlueBright
                        )
                        if (isWideScreen) {
                            Text(
                                text = "${playbackState.effectiveBpm} BPM",
                                style = MaterialTheme.typography.labelSmall,
                                color = StudioTextSecondary
                            )
                        }
                    }
                }

                IconButton(onClick = onRewind, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.FastRewind, contentDescription = "Rewind", tint = StudioTextSecondary, modifier = Modifier.size(17.dp))
                }
                FilledIconButton(
                    onClick = onTogglePlay,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MuseBlue,
                        contentColor = StudioTextPrimary
                    ),
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = if (playbackState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                        modifier = Modifier.size(17.dp)
                    )
                }
                IconButton(onClick = onStop, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Stop, contentDescription = "Stop", tint = StudioTextSecondary, modifier = Modifier.size(17.dp))
                }
                IconButton(onClick = onToggleMetronome, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Outlined.Timer,
                        contentDescription = "Metronome",
                        tint = if (playbackState.metronomeEnabled) ChampagneGoldBright else StudioTextMuted,
                        modifier = Modifier.size(17.dp)
                    )
                }
                if (isWideScreen) {
                    IconButton(onClick = onOpenLoop, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.Outlined.Repeat,
                            contentDescription = "Loop",
                            tint = if (playbackState.loopEnabled) MuseBlueBright else StudioTextMuted,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }
        }
        HorizontalDivider(thickness = 0.6.dp, color = StudioBorder.copy(alpha = 0.5f))
    }
}

private fun iconForDestination(dest: StudioDestination, selected: Boolean) = when (dest) {
    StudioDestination.LIBRARY -> if (selected) Icons.Filled.Home else Icons.Outlined.Home
    StudioDestination.STUDIO -> if (selected) Icons.Filled.MusicNote else Icons.Outlined.MusicNote
    StudioDestination.PLAYER -> if (selected) Icons.Filled.Piano else Icons.Outlined.Piano
    StudioDestination.HANDS -> if (selected) Icons.Filled.PanTool else Icons.Outlined.PanTool
    StudioDestination.AI_LAB -> if (selected) Icons.Filled.Tune else Icons.Outlined.Tune
}
