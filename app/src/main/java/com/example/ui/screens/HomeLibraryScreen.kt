package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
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
import com.example.data.local.ScoreEntity
import com.example.data.repository.OnlineCatalogState
import com.example.data.repository.OnlineItemFormat
import com.example.data.repository.OnlineSheetItem
import com.example.music.model.ScoreFormat
import com.example.ui.theme.*
import com.example.ui.viewmodel.LibraryCollectionTab
import com.example.ui.viewmodel.LibraryFilterState

private val GENRE_FILTERS = listOf(
    "All", "Classical", "Piano Arrangements", "Ballads",
    "Film Music", "Game Music", "Pop", "Vietnamese Pop", "Rock"
)

private val DIFFICULTY_FILTERS = listOf("All", "Beginner", "Intermediate", "Advanced", "Custom", "Reference")

enum class LibrarySourceTab(val label: String) {
    LOCAL("My Library"),
    ONLINE("Online Sheets & PDFs")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HomeLibraryScreen(
    scores: List<ScoreEntity>,
    activeScoreId: String?,
    filterState: LibraryFilterState,
    onlineCatalog: OnlineCatalogState,
    onSearchChange: (String) -> Unit,
    onGenreChange: (String) -> Unit,
    onDifficultyChange: (String) -> Unit,
    onCollectionTabChange: (LibraryCollectionTab) -> Unit,
    onOpenInStudio: (ScoreEntity) -> Unit,
    onOpenInPlayer: (ScoreEntity) -> Unit,
    onToggleFavorite: (ScoreEntity) -> Unit,
    onDeletePersonal: (ScoreEntity) -> Unit,
    onImportFileClick: () -> Unit,
    onCreateBlankScoreClick: (String) -> Unit,
    onRefreshOnlineCatalog: () -> Unit,
    onDownloadOnlineItem: (OnlineSheetItem) -> Unit,
    onImportFromUrl: (url: String, title: String, composer: String, genre: String) -> Unit
) {
    var activeTab by remember { mutableStateOf(LibrarySourceTab.LOCAL) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var showUrlImportDialog by remember { mutableStateOf(false) }
    var showImportMenu by remember { mutableStateOf(false) }
    var showFilterSheet by remember { mutableStateOf(false) }
    var onlineSearchQuery by remember { mutableStateOf("") }
    var selectedOnlineFormat by remember { mutableStateOf<OnlineItemFormat?>(null) }

    val filteredOnlineItems = remember(onlineCatalog.items, onlineSearchQuery, selectedOnlineFormat) {
        val q = onlineSearchQuery.trim()
        onlineCatalog.items.filter { item ->
            val fmtMatch = selectedOnlineFormat == null || item.format == selectedOnlineFormat
            val queryMatch = q.isEmpty() ||
                item.title.contains(q, ignoreCase = true) ||
                item.composer.contains(q, ignoreCase = true) ||
                item.sourceName.contains(q, ignoreCase = true) ||
                item.keyLabel.contains(q, ignoreCase = true)
            fmtMatch && queryMatch
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioBg)
    ) {
        // Sleek Obsidian Library Header
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(StudioSurface)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Sheet Library",
                            style = MaterialTheme.typography.titleLarge,
                            color = StudioTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${scores.size} scores · MusicXML, MIDI & PDF",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioTextMuted
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box {
                            FilledTonalButton(
                                onClick = { showImportMenu = true },
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = StudioSurfaceElevated,
                                    contentColor = StudioTextPrimary
                                ),
                                shape = RoundedCornerShape(50),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.testTag("import_score_button")
                            ) {
                                Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Import", style = MaterialTheme.typography.labelMedium)
                            }
                            DropdownMenu(expanded = showImportMenu, onDismissRequest = { showImportMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Import Local File (.xml / .mid / .pdf)") },
                                    leadingIcon = { Icon(Icons.Outlined.UploadFile, null) },
                                    onClick = {
                                        showImportMenu = false
                                        onImportFileClick()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Download from URL") },
                                    leadingIcon = { Icon(Icons.Outlined.Link, null) },
                                    onClick = {
                                        showImportMenu = false
                                        showUrlImportDialog = true
                                    },
                                    modifier = Modifier.testTag("add_url_button")
                                )
                            }
                        }

                        Button(
                            onClick = { showCreateDialog = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MuseBlue,
                                contentColor = StudioTextPrimary
                            ),
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("new_blank_score_button")
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("New", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LibrarySourceTab.entries.forEach { tab ->
                        val selected = activeTab == tab
                        FilterChip(
                            selected = selected,
                            onClick = { activeTab = tab },
                            shape = RoundedCornerShape(50),
                            border = null,
                            leadingIcon = {
                                Icon(
                                    imageVector = if (tab == LibrarySourceTab.LOCAL) Icons.Outlined.Folder else Icons.Outlined.Public,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = if (tab == LibrarySourceTab.ONLINE) "${tab.label} (${onlineCatalog.items.size})" else tab.label,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = StudioSurfaceElevated,
                                selectedContainerColor = MuseBlue.copy(alpha = 0.22f),
                                selectedLabelColor = MuseBlueBright,
                                selectedLeadingIconColor = MuseBlueBright
                            ),
                            modifier = Modifier.testTag("source_tab_${tab.name.lowercase()}")
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 0.6.dp, color = StudioBorder.copy(alpha = 0.55f))
        }

        AnimatedContent(
            targetState = activeTab,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            transitionSpec = {
                val forward = targetState.ordinal >= initialState.ordinal
                (fadeIn(tween(220)) + slideInHorizontally(tween(260)) { fullW -> if (forward) fullW / 8 else -fullW / 8 }) togetherWith
                    (fadeOut(tween(180)) + slideOutHorizontally(tween(220)) { fullW -> if (forward) -fullW / 10 else fullW / 10 })
            },
            label = "librarySourceSwitch"
        ) { currentTab ->
        if (currentTab == LibrarySourceTab.LOCAL) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedTextField(
                                value = filterState.query,
                                onValueChange = onSearchChange,
                                placeholder = { Text("Search pieces or composers...", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = "Search") },
                                trailingIcon = {
                                    if (filterState.query.isNotEmpty()) {
                                        IconButton(onClick = { onSearchChange("") }) {
                                            Icon(Icons.Default.Close, contentDescription = "Clear search")
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(16.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = MuseBlue,
                                    unfocusedBorderColor = StudioBorder,
                                    focusedContainerColor = StudioSurface,
                                    unfocusedContainerColor = StudioSurface
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("library_search_input")
                            )

                            val hasExtraFilters = filterState.selectedGenre != "All" || filterState.selectedDifficulty != "All"
                            FilledTonalIconButton(
                                onClick = { showFilterSheet = true },
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = if (hasExtraFilters) MuseBlueContainer else StudioSurface,
                                    contentColor = if (hasExtraFilters) MuseBlueBright else StudioTextSecondary
                                ),
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("library_filter_button")
                            ) {
                                Icon(Icons.Outlined.Tune, contentDescription = "Filter by genre or level")
                            }
                        }

                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(LibraryCollectionTab.entries) { tab ->
                                val selected = filterState.collectionTab == tab
                                FilterChip(
                                    selected = selected,
                                    onClick = { onCollectionTabChange(tab) },
                                    shape = RoundedCornerShape(50),
                                    label = {
                                        Text(
                                            text = if (tab == LibraryCollectionTab.ALL) "All" else tab.label,
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = when (tab) {
                                                LibraryCollectionTab.ALL -> Icons.Outlined.LibraryMusic
                                                LibraryCollectionTab.FAVORITES -> Icons.Filled.Favorite
                                                LibraryCollectionTab.RECENT -> Icons.Outlined.History
                                                LibraryCollectionTab.PERSONAL -> Icons.Outlined.FolderSpecial
                                            },
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MuseBlueContainer,
                                        selectedLabelColor = MuseBlueBright,
                                        selectedLeadingIconColor = MuseBlueBright
                                    ),
                                    modifier = Modifier.testTag("collection_tab_${tab.name.lowercase()}")
                                )
                            }
                        }
                    }
                }

                if (scores.isEmpty()) {
                    item {
                        LibraryEmptyStateCard(
                            selectedGenre = filterState.selectedGenre,
                            onImportFileClick = onImportFileClick,
                            onResetFilters = {
                                onGenreChange("All")
                                onDifficultyChange("All")
                                onSearchChange("")
                                onCollectionTabChange(LibraryCollectionTab.ALL)
                            }
                        )
                    }
                } else {
                    items(scores, key = { it.id }) { score ->
                        MuseScoreCard(
                            score = score,
                            isActive = score.id == activeScoreId,
                            onOpenInStudio = { onOpenInStudio(score) },
                            onOpenInPlayer = { onOpenInPlayer(score) },
                            onToggleFavorite = { onToggleFavorite(score) },
                            onDeletePersonal = { onDeletePersonal(score) },
                            modifier = Modifier
                                .padding(horizontal = 16.dp)
                                .animateItem()
                        )
                    }
                }

                item {
                    PublicDomainNoticeFooter(modifier = Modifier.padding(horizontal = 16.dp))
                }
            }
        } else {
            // Online Public-Domain Archive (Mutopia Project PDFs + GitHub musetrainer MusicXML/MIDI + Direct URL import)
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Surface(
                        color = StudioSurface,
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Online Public-Domain Repository",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = StudioTextPrimary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Live downloads from Mutopia Project (Urtext PDFs) & GitHub musetrainer (MusicXML/MIDI).",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = StudioTextSecondary
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    IconButton(
                                        onClick = onRefreshOnlineCatalog,
                                        enabled = !onlineCatalog.isLoading,
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        if (onlineCatalog.isLoading) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MuseBlueBright)
                                        } else {
                                            Icon(Icons.Outlined.Refresh, contentDescription = "Refresh online catalog", tint = StudioTextSecondary)
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { showUrlImportDialog = true },
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, MuseBlue),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Icon(Icons.Outlined.AddLink, contentDescription = null, modifier = Modifier.size(16.dp), tint = MuseBlueBright)
                                        Spacer(Modifier.width(4.dp))
                                        Text("Paste URL", style = MaterialTheme.typography.labelMedium, color = MuseBlueBright)
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = onlineSearchQuery,
                                onValueChange = { onlineSearchQuery = it },
                                placeholder = { Text("Search online sheets or PDFs (Bach, Beethoven, Canon, Chopin...)") },
                                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = "Search online") },
                                trailingIcon = {
                                    if (onlineSearchQuery.isNotEmpty()) {
                                        IconButton(onClick = { onlineSearchQuery = "" }) {
                                            Icon(Icons.Default.Close, contentDescription = "Clear")
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth().testTag("online_search_input")
                            )

                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(
                                    selected = selectedOnlineFormat == null,
                                    onClick = { selectedOnlineFormat = null },
                                    label = { Text("All (${onlineCatalog.items.size})", style = MaterialTheme.typography.labelSmall) }
                                )
                                OnlineItemFormat.entries.forEach { fmt ->
                                    FilterChip(
                                        selected = selectedOnlineFormat == fmt,
                                        onClick = { selectedOnlineFormat = fmt },
                                        label = { Text(fmt.label, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }

                            if (onlineCatalog.error != null) {
                                Text(
                                    text = "Live index offline — Mutopia catalog & Paste URL remain ready.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ChampagneGoldBright
                                )
                            }
                        }
                    }
                }

                items(filteredOnlineItems, key = { it.id }) { item ->
                    val isDownloading = onlineCatalog.downloadingId == item.id
                    OnlineSheetCard(
                        item = item,
                        isDownloading = isDownloading,
                        busy = onlineCatalog.downloadingId != null,
                        onDownloadAndAdd = { onDownloadOnlineItem(item) }
                    )
                }
            }
        }
        }
    }

    if (showCreateDialog) {
        CreateBlankScoreDialog(
            onDismiss = { showCreateDialog = false },
            onConfirm = { title ->
                showCreateDialog = false
                onCreateBlankScoreClick(title)
            }
        )
    }

    if (showUrlImportDialog) {
        ImportFromUrlDialog(
            onDismiss = { showUrlImportDialog = false },
            onConfirm = { url, title, composer, genre ->
                showUrlImportDialog = false
                onImportFromUrl(url, title, composer, genre)
            }
        )
    }

    if (showFilterSheet) {
        ModalBottomSheet(
            onDismissRequest = { showFilterSheet = false },
            containerColor = StudioSurface,
            contentColor = StudioTextPrimary,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 26.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "Filter Library",
                            style = MaterialTheme.typography.titleMedium,
                            color = StudioTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Narrow scores by genre and skill level",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioTextMuted
                        )
                    }
                    TextButton(
                        onClick = {
                            onGenreChange("All")
                            onDifficultyChange("All")
                        }
                    ) {
                        Text("Reset", color = MuseBlueBright)
                    }
                }

                SettingsSectionCard(title = "Genre") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        GENRE_FILTERS.forEach { genre ->
                            val selected = filterState.selectedGenre == genre
                            FilterChip(
                                selected = selected,
                                onClick = { onGenreChange(genre) },
                                shape = RoundedCornerShape(50),
                                label = { Text(genre, style = MaterialTheme.typography.labelSmall) },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = StudioSurfaceHighest,
                                    selectedContainerColor = MuseBlueContainer,
                                    selectedLabelColor = MuseBlueBright
                                )
                            )
                        }
                    }
                }

                SettingsSectionCard(title = "Difficulty") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DIFFICULTY_FILTERS.forEach { level ->
                            val selected = filterState.selectedDifficulty == level
                            FilterChip(
                                selected = selected,
                                onClick = { onDifficultyChange(level) },
                                shape = RoundedCornerShape(50),
                                label = { Text(level, style = MaterialTheme.typography.labelSmall) },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = StudioSurfaceHighest,
                                    selectedContainerColor = ChampagneGoldContainer,
                                    selectedLabelColor = ChampagneGoldBright
                                )
                            )
                        }
                    }
                }

                Button(
                    onClick = { showFilterSheet = false },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MuseBlue,
                        contentColor = StudioTextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth().height(46.dp)
                ) {
                    Text("Apply Filters", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun OnlineSheetCard(
    item: OnlineSheetItem,
    isDownloading: Boolean,
    busy: Boolean,
    onDownloadAndAdd: () -> Unit
) {
    Surface(
        color = StudioSurface,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = when (item.format) {
                    OnlineItemFormat.PDF -> Color(0xFF3A2024)
                    OnlineItemFormat.MUSIC_XML -> MuseBlueContainer
                    OnlineItemFormat.MIDI -> ChampagneGoldContainer
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = when (item.format) {
                            OnlineItemFormat.PDF -> Icons.Outlined.PictureAsPdf
                            OnlineItemFormat.MUSIC_XML -> Icons.Outlined.MusicNote
                            OnlineItemFormat.MIDI -> Icons.Outlined.Piano
                        },
                        contentDescription = null,
                        tint = when (item.format) {
                            OnlineItemFormat.PDF -> Color(0xFFF28B82)
                            OnlineItemFormat.MUSIC_XML -> MuseBlueBright
                            OnlineItemFormat.MIDI -> ChampagneGoldBright
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = StudioTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${item.composer} · ${item.sourceName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MetadataTag(item.format.label, StudioSurfaceHighest, StudioTextPrimary)
                    MetadataTag(item.keyLabel, StudioSurfaceHighest, StudioTextSecondary)
                }
            }

            Button(
                onClick = onDownloadAndAdd,
                enabled = !busy,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MuseBlue,
                    contentColor = StudioTextPrimary
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.height(36.dp)
            ) {
                if (isDownloading) {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = StudioTextPrimary)
                } else {
                    Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun MuseScoreCard(
    score: ScoreEntity,
    isActive: Boolean,
    onOpenInStudio: () -> Unit,
    onOpenInPlayer: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDeletePersonal: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isNotation = score.sourceFormat == ScoreFormat.MUSIC_XML.name || score.sourceFormat == ScoreFormat.MIDI.name
    val isPdf = score.sourceFormat == ScoreFormat.PDF_REFERENCE.name
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable { onOpenInStudio() }
            .testTag("score_card_${score.id}"),
        color = if (isActive) StudioSurfaceElevated else StudioSurface,
        border = if (isActive) BorderStroke(1.2.dp, MuseBlue.copy(alpha = 0.72f)) else null,
        shape = RoundedCornerShape(18.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = if (isNotation || isPdf) MusicPaper else StudioSurfaceHighest,
                border = BorderStroke(0.6.dp, if (isNotation || isPdf) MusicPaperBorder else StudioBorder),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.size(width = 46.dp, height = 62.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(6.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    repeat(3) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(MusicInkSubtle.copy(alpha = 0.4f))
                        )
                    }
                    Icon(
                        imageVector = when (score.sourceFormat) {
                            ScoreFormat.PDF_REFERENCE.name -> Icons.Outlined.PictureAsPdf
                            ScoreFormat.IMAGE_REFERENCE.name -> Icons.Outlined.Image
                            ScoreFormat.MIDI.name -> Icons.Outlined.Piano
                            else -> Icons.Outlined.MusicNote
                        },
                        contentDescription = null,
                        tint = if (isPdf) Color(0xFFB3261E) else MusicInk,
                        modifier = Modifier.size(18.dp)
                    )
                    repeat(3) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(MusicInkSubtle.copy(alpha = 0.4f))
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = score.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = StudioTextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = score.composer,
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioTextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onToggleFavorite,
                            modifier = Modifier
                                .size(34.dp)
                                .testTag("fav_button_${score.id}")
                        ) {
                            Icon(
                                imageVector = if (score.isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                contentDescription = "Toggle favorite",
                                tint = if (score.isFavorite) ChampagneGold else StudioTextMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        if (score.isPersonal) {
                            IconButton(onClick = onDeletePersonal, modifier = Modifier.size(34.dp)) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Delete personal score",
                                    tint = StudioTextMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MetadataTag(score.genre, MuseBlueContainer, MuseBlueBright)
                    MetadataTag(
                        if (isPdf) "${score.measureCount} pages" else "${score.measureCount} bars",
                        StudioSurfaceHighest,
                        StudioTextSecondary
                    )
                    MetadataTag("${score.keyLabel} · ${score.timeLabel}", StudioSurfaceHighest, StudioTextSecondary)
                    if (isNotation) {
                        MetadataTag("${score.tempoBpm} BPM", ChampagneGoldContainer, ChampagneGoldBright)
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = onOpenInStudio,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, StudioBorder),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.weight(1f).height(34.dp)
                    ) {
                        Icon(
                            if (isPdf) Icons.Outlined.PictureAsPdf else Icons.AutoMirrored.Outlined.Article,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(if (isNotation) "Open Score" else if (isPdf) "Read PDF" else "View", style = MaterialTheme.typography.labelMedium)
                    }
                    if (isNotation) {
                        Button(
                            onClick = onOpenInPlayer,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MuseBlue,
                                contentColor = StudioTextPrimary
                            ),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f).height(34.dp)
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Play", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetadataTag(text: String, bg: Color, fg: Color) {
    Surface(color = bg, shape = RoundedCornerShape(50)) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun LibraryEmptyStateCard(
    selectedGenre: String,
    onImportFileClick: () -> Unit,
    onResetFilters: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        color = StudioSurface,
        border = BorderStroke(1.dp, StudioBorder),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MuseBlueContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.LibraryMusic, contentDescription = null, tint = MuseBlueBright)
            }
            Text(
                text = if (selectedGenre != "All") "No $selectedGenre Scores Yet" else "No Matching Scores",
                style = MaterialTheme.typography.titleMedium,
                color = StudioTextPrimary
            )
            Text(
                text = "Import local MusicXML (.xml/.mxl), MIDI (.mid), PDF, PNG, JPG files, or download sheets from the Online tab or by URL.",
                style = MaterialTheme.typography.bodySmall,
                color = StudioTextSecondary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onImportFileClick,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MuseBlue, contentColor = StudioTextPrimary)
                ) {
                    Text("Import File")
                }
                OutlinedButton(onClick = onResetFilters, shape = RoundedCornerShape(12.dp)) {
                    Text("Show All")
                }
            }
        }
    }
}

@Composable
private fun PublicDomainNoticeFooter(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = StudioSurface,
        shape = RoundedCornerShape(18.dp)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.Verified,
                contentDescription = null,
                tint = MuseBlueBright,
                modifier = Modifier.size(18.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Repertoire & Sheet Imports",
                    style = MaterialTheme.typography.titleSmall,
                    color = StudioTextPrimary
                )
                Text(
                    text = "Includes Patchubun (Sonata in Ab Major Op. 18 No. 1), Mozart, Beethoven, Yiruma, Bach, Satie & Pachelbel. Import or download MusicXML, MIDI, and multi-page PDF sheets anytime.",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioTextSecondary
                )
            }
        }
    }
}

@Composable
private fun CreateBlankScoreDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var title by remember { mutableStateOf("Nocturne Sketch") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create New Piano Score") },
        text = {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("Score Title") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(title) },
                colors = ButtonDefaults.buttonColors(containerColor = MuseBlue, contentColor = StudioTextPrimary)
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun ImportFromUrlDialog(
    onDismiss: () -> Unit,
    onConfirm: (url: String, title: String, composer: String, genre: String) -> Unit
) {
    var url by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var composer by remember { mutableStateOf("") }
    var genre by remember { mutableStateOf("Classical") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Download Sheet / PDF from Internet URL") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Paste a direct link to a .pdf, .musicxml, .mxl, .mid, .png, or .jpg sheet music file.",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioTextSecondary
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("File URL (https://...)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = composer,
                    onValueChange = { composer = it },
                    label = { Text("Composer / Artist (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(GENRE_FILTERS.drop(1)) { g ->
                        FilterChip(
                            selected = genre == g,
                            onClick = { genre = g },
                            label = { Text(g, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(url.trim(), title.trim(), composer.trim(), genre) },
                enabled = url.trim().startsWith("http://", true) || url.trim().startsWith("https://", true),
                colors = ButtonDefaults.buttonColors(containerColor = MuseBlue, contentColor = StudioTextPrimary)
            ) {
                Text("Download & Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
