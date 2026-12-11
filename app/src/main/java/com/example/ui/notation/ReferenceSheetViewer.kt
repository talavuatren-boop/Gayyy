package com.example.ui.notation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ReferenceSheetViewer(
    file: File,
    title: String,
    isPdf: Boolean,
    onNavigateToAiLab: () -> Unit,
    modifier: Modifier = Modifier
) {
    var pageCount by remember(file) { mutableIntStateOf(1) }
    var currentPage by remember(file) { mutableIntStateOf(0) }
    var continuousScroll by remember(file) { mutableStateOf(true) }
    var zoom by remember(file) { mutableFloatStateOf(1.0f) }
    var loadError by remember(file) { mutableStateOf<String?>(null) }

    val pageBitmaps = remember(file) { mutableStateMapOf<Int, Bitmap>() }
    var imageBitmap by remember(file) { mutableStateOf<Bitmap?>(null) }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    DisposableEffect(file) {
        onDispose {
            pageBitmaps.values.forEach { runCatching { if (!it.isRecycled) it.recycle() } }
            pageBitmaps.clear()
        }
    }

    LaunchedEffect(file, isPdf) {
        withContext(Dispatchers.IO) {
            try {
                if (isPdf) {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { pdf ->
                            pageCount = pdf.pageCount.coerceAtLeast(1)
                            // Pre-render first 2 pages immediately for fast display
                            val preRender = minOf(2, pageCount)
                            for (i in 0 until preRender) {
                                if (!pageBitmaps.containsKey(i)) {
                                    pdf.openPage(i).use { page ->
                                        val targetW = 1360
                                        val targetH = ((targetW.toFloat() / page.width) * page.height)
                                            .toInt().coerceAtLeast(120)
                                        val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                                        bmp.eraseColor(android.graphics.Color.WHITE)
                                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        pageBitmaps[i] = bmp
                                    }
                                }
                            }
                        }
                    }
                } else {
                    pageCount = 1
                    imageBitmap = BitmapFactory.decodeFile(file.absolutePath)
                }
                loadError = null
            } catch (e: Exception) {
                loadError = "Unable to open sheet file: ${e.message}"
            }
        }
    }

    // Track current visible page in continuous scroll mode
    LaunchedEffect(listState.firstVisibleItemIndex, continuousScroll) {
        if (continuousScroll && isPdf) {
            currentPage = listState.firstVisibleItemIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        }
    }

    // Lazy-render remaining PDF pages on demand as user views/scrolls
    LaunchedEffect(file, isPdf, pageCount, currentPage) {
        if (!isPdf || loadError != null) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            runCatching {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { pdf ->
                        val start = (currentPage - 1).coerceAtLeast(0)
                        val end = (currentPage + 3).coerceAtMost(pdf.pageCount - 1)
                        for (idx in start..end) {
                            if (!pageBitmaps.containsKey(idx)) {
                                pdf.openPage(idx).use { page ->
                                    val targetW = 1360
                                    val targetH = ((targetW.toFloat() / page.width) * page.height)
                                        .toInt().coerceAtLeast(120)
                                    val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                                    bmp.eraseColor(android.graphics.Color.WHITE)
                                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    pageBitmaps[idx] = bmp
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(StudioBg)
    ) {
        // Clean Compact Studio PDF / Sheet Toolbar (no AI/OMR nag banner)
        Surface(
            color = StudioSurface,
            border = BorderStroke(1.dp, StudioBorder)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            color = MuseBlueContainer,
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = if (isPdf) "PDF" else "IMG",
                                style = MaterialTheme.typography.labelSmall,
                                color = MuseBlueBright,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                color = StudioTextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isPdf) "$pageCount pages · Native PDF Reader" else "Sheet Image Viewer",
                                style = MaterialTheme.typography.labelSmall,
                                color = StudioTextSecondary
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (isPdf && pageCount > 1) {
                            IconButton(
                                onClick = {
                                    val prev = (currentPage - 1).coerceAtLeast(0)
                                    currentPage = prev
                                    if (continuousScroll) scope.launch { listState.animateScrollToItem(prev) }
                                },
                                enabled = currentPage > 0,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = "Previous page", modifier = Modifier.size(18.dp))
                            }
                            Text(
                                text = "${currentPage + 1}/$pageCount",
                                style = MaterialTheme.typography.labelSmall,
                                color = StudioTextPrimary
                            )
                            IconButton(
                                onClick = {
                                    val next = (currentPage + 1).coerceAtMost(pageCount - 1)
                                    currentPage = next
                                    if (continuousScroll) scope.launch { listState.animateScrollToItem(next) }
                                },
                                enabled = currentPage < pageCount - 1,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = "Next page", modifier = Modifier.size(18.dp))
                            }
                        }

                        if (isPdf && pageCount > 1) {
                            FilterChip(
                                selected = continuousScroll,
                                onClick = { continuousScroll = !continuousScroll },
                                label = { Text(if (continuousScroll) "Scroll" else "Single", style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }

                        IconButton(
                            onClick = { zoom = (zoom - 0.2f).coerceAtLeast(0.75f) },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(Icons.Outlined.ZoomOut, contentDescription = "Zoom out", modifier = Modifier.size(16.dp))
                        }
                        Text(
                            text = "${(zoom * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MuseBlueBright,
                            modifier = Modifier.testTag("pdf_zoom_label")
                        )
                        IconButton(
                            onClick = { zoom = (zoom + 0.2f).coerceAtMost(2.5f) },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(Icons.Outlined.ZoomIn, contentDescription = "Zoom in", modifier = Modifier.size(16.dp))
                        }
                        TextButton(
                            onClick = { zoom = 1.0f },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp)
                        ) {
                            Text("Fit", style = MaterialTheme.typography.labelSmall, color = StudioTextSecondary)
                        }
                    }
                }
            }
        }

        // Multi-Page Sheet Canvas
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color(0xFF0E1014))
        ) {
            val baseWidth = (maxWidth - 24.dp).coerceAtLeast(240.dp)
            val pageWidth = baseWidth * zoom
            val hScroll = rememberScrollState()

            if (loadError != null) {
                Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = StudioError, modifier = Modifier.size(32.dp))
                        Text(loadError!!, color = StudioError, style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = onNavigateToAiLab) { Text("Inspect Tools") }
                    }
                }
            } else if (isPdf) {
                if (continuousScroll) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .horizontalScroll(hScroll)
                            .testTag("pdf_multipage_list"),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items((0 until pageCount).toList(), key = { it }) { pageIndex ->
                            val bmp = pageBitmaps[pageIndex]
                            PdfSheetPageCard(
                                pageNumber = pageIndex + 1,
                                totalPages = pageCount,
                                bitmap = bmp,
                                title = title,
                                modifier = Modifier.width(pageWidth)
                            )
                        }
                    }
                } else {
                    val bmp = pageBitmaps[currentPage]
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .horizontalScroll(hScroll)
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        PdfSheetPageCard(
                            pageNumber = currentPage + 1,
                            totalPages = pageCount,
                            bitmap = bmp,
                            title = title,
                            modifier = Modifier.width(pageWidth)
                        )
                    }
                }
            } else {
                val bmp = imageBitmap
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .horizontalScroll(hScroll)
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp),
                    contentAlignment = Alignment.TopCenter
                ) {
                    if (bmp != null) {
                        Surface(
                            color = Color.White,
                            shape = RoundedCornerShape(4.dp),
                            border = BorderStroke(1.dp, MusicPaperBorder),
                            modifier = Modifier.width(pageWidth)
                        ) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = title,
                                contentScale = ContentScale.FillWidth,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    } else {
                        CircularProgressIndicator(color = MuseBlueBright)
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfSheetPageCard(
    pageNumber: Int,
    totalPages: Int,
    bitmap: Bitmap?,
    title: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = Color.White,
        shape = RoundedCornerShape(4.dp),
        border = BorderStroke(1.dp, MusicPaperBorder),
        modifier = modifier.clip(RoundedCornerShape(4.dp))
    ) {
        if (bitmap != null) {
            Box(modifier = Modifier.fillMaxWidth()) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "$title page $pageNumber of $totalPages",
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth()
                )
                if (totalPages > 1) {
                    Surface(
                        color = Color(0xCC16181D),
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                    ) {
                        Text(
                            text = "$pageNumber / $totalPages",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.707f)
                    .background(Color(0xFFF6F6F2)),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(color = MuseBlue, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                    Text("Rendering page $pageNumber...", style = MaterialTheme.typography.labelSmall, color = MusicInkSubtle)
                }
            }
        }
    }
}
