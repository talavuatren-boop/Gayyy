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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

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

    // Store Compose ImageBitmap without manual .recycle() so draw passes never touch recycled bitmaps
    val pageImages = remember(file) { mutableStateMapOf<Int, ImageBitmap>() }
    var singleImage by remember(file) { mutableStateOf<ImageBitmap?>(null) }
    val pdfMutex = remember(file) { Mutex() }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    // Initial load: determine pageCount or decode downsampled PNG/JPG safely
    LaunchedEffect(file, isPdf) {
        withContext(Dispatchers.IO) {
            try {
                if (isPdf) {
                    pdfMutex.withLock {
                        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                            PdfRenderer(pfd).use { pdf ->
                                val total = pdf.pageCount.coerceAtLeast(1)
                                withContext(Dispatchers.Main) { pageCount = total }
                                val preRender = minOf(2, total)
                                for (i in 0 until preRender) {
                                    if (!pageImages.containsKey(i)) {
                                        pdf.openPage(i).use { page ->
                                            val pw = page.width.coerceAtLeast(1)
                                            val ph = page.height.coerceAtLeast(1)
                                            val targetW = 1240
                                            val targetH = ((targetW.toFloat() / pw) * ph).toInt().coerceIn(120, 2400)
                                            val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                                            bmp.eraseColor(android.graphics.Color.WHITE)
                                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                            val img = bmp.asImageBitmap()
                                            withContext(Dispatchers.Main) { pageImages[i] = img }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val decoded = decodeDownsampledImage(file, maxDim = 2048)
                        ?: throw IllegalStateException("Corrupted or unsupported image")
                    val img = decoded.asImageBitmap()
                    withContext(Dispatchers.Main) {
                        pageCount = 1
                        singleImage = img
                    }
                }
                withContext(Dispatchers.Main) { loadError = null }
            } catch (e: Throwable) {
                withContext(Dispatchers.Main) {
                    loadError = "Unable to open sheet file: ${e.message ?: "File error"}"
                }
            }
        }
    }

    // Track current visible page in continuous scroll mode
    LaunchedEffect(listState.firstVisibleItemIndex, continuousScroll) {
        if (continuousScroll && isPdf) {
            currentPage = listState.firstVisibleItemIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        }
    }

    // Synchronized lazy page rendering + sliding window eviction (prevents OOM on long PDFs)
    LaunchedEffect(file, isPdf, pageCount, currentPage) {
        if (!isPdf || loadError != null) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            runCatching {
                pdfMutex.withLock {
                    if (!file.exists()) return@withLock
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { pdf ->
                            val start = (currentPage - 1).coerceAtLeast(0)
                            val end = (currentPage + 3).coerceAtMost(pdf.pageCount - 1)
                            for (idx in start..end) {
                                if (!pageImages.containsKey(idx)) {
                                    pdf.openPage(idx).use { page ->
                                        val pw = page.width.coerceAtLeast(1)
                                        val ph = page.height.coerceAtLeast(1)
                                        val targetW = 1240
                                        val targetH = ((targetW.toFloat() / pw) * ph).toInt().coerceIn(120, 2400)
                                        val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                                        bmp.eraseColor(android.graphics.Color.WHITE)
                                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        val img = bmp.asImageBitmap()
                                        withContext(Dispatchers.Main) { pageImages[idx] = img }
                                    }
                                }
                            }
                            withContext(Dispatchers.Main) {
                                val keysToDrop = pageImages.keys.filter { abs(it - currentPage) > 4 }
                                keysToDrop.forEach { pageImages.remove(it) }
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
        Surface(
            color = StudioSurface,
            border = BorderStroke(1.dp, StudioBorder),
            shape = RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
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
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(
                                text = if (isPdf) "PDF" else "IMG",
                                style = MaterialTheme.typography.labelSmall,
                                color = MuseBlueBright,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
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
                                shape = RoundedCornerShape(50),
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
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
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
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = StudioError, modifier = Modifier.size(32.dp))
                        Text(loadError!!, color = StudioError, style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = onNavigateToAiLab, shape = RoundedCornerShape(12.dp)) { Text("Inspect Tools") }
                    }
                }
            } else if (isPdf) {
                val pdfListWidth = maxOf(maxWidth, pageWidth + 24.dp)
                if (continuousScroll) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .horizontalScroll(hScroll)
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .width(pdfListWidth)
                                .fillMaxHeight()
                                .testTag("pdf_multipage_list"),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            items((0 until pageCount).toList(), key = { it }) { pageIndex ->
                                val img = pageImages[pageIndex]
                                PdfSheetPageCard(
                                    pageNumber = pageIndex + 1,
                                    totalPages = pageCount,
                                    bitmap = img,
                                    title = title,
                                    modifier = Modifier.width(pageWidth)
                                )
                            }
                        }
                    }
                } else {
                    val img = pageImages[currentPage]
                    val singlePageVScroll = rememberScrollState(currentPage)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .horizontalScroll(hScroll)
                            .verticalScroll(singlePageVScroll)
                            .padding(12.dp),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        PdfSheetPageCard(
                            pageNumber = currentPage + 1,
                            totalPages = pageCount,
                            bitmap = img,
                            title = title,
                            modifier = Modifier.width(pageWidth)
                        )
                    }
                }
            } else {
                val img = singleImage
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .horizontalScroll(hScroll)
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp),
                    contentAlignment = Alignment.TopCenter
                ) {
                    if (img != null) {
                        Surface(
                            color = Color.White,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, MusicPaperBorder),
                            modifier = Modifier
                                .width(pageWidth)
                                .clip(RoundedCornerShape(14.dp))
                        ) {
                            Image(
                                bitmap = img,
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

private fun decodeDownsampledImage(file: File, maxDim: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxDim || bounds.outHeight / (sample * 2) >= maxDim) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return BitmapFactory.decodeFile(file.absolutePath, opts)
}

@Composable
private fun PdfSheetPageCard(
    pageNumber: Int,
    totalPages: Int,
    bitmap: ImageBitmap?,
    title: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = Color.White,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MusicPaperBorder),
        modifier = modifier.clip(RoundedCornerShape(14.dp))
    ) {
        if (bitmap != null) {
            Box(modifier = Modifier.fillMaxWidth()) {
                Image(
                    bitmap = bitmap,
                    contentDescription = "$title page $pageNumber of $totalPages",
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth()
                )
                if (totalPages > 1) {
                    Surface(
                        color = Color(0xCC16181D),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(10.dp)
                    ) {
                        Text(
                            text = "$pageNumber / $totalPages",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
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
