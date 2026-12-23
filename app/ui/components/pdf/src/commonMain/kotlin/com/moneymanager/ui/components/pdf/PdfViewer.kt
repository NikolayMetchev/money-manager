package com.moneymanager.ui.components.pdf

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.moneymanager.compose.bitmap.rgbaImageBitmap
import com.moneymanager.compose.scrollbar.HorizontalScrollbarForScrollState
import com.moneymanager.compose.scrollbar.VerticalScrollbarForLazyList
import com.moneymanager.pdf.PdfPageSize
import com.moneymanager.pdf.PdfParseException
import com.moneymanager.pdf.PdfRenderer
import com.moneymanager.pdf.PdfUnsupportedPlatformException
import com.moneymanager.pdf.createPdfRenderer
import com.moneymanager.ui.navigation.linuxHorizontalScrollWheel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

private const val MIN_ZOOM = 0.25f
private const val MAX_ZOOM = 4f
private const val ZOOM_STEP = 1.25f
private const val PERCENT = 100
private val PAGE_GAP = 8.dp
private val PAGE_MARGIN = 16.dp

/**
 * The PDF a statement was imported from, as its pages draw it: one page under another, fitted to the width, with
 * zoom. Each page is drawn by pdfium when it scrolls into view, at the resolution it's shown at.
 */
@Composable
fun PdfViewer(
    bytes: ByteArray,
    modifier: Modifier = Modifier,
    renderer: PdfRenderer = remember { createPdfRenderer() },
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    var sizes by remember(bytes) { mutableStateOf<List<PdfPageSize>?>(null) }
    var error by remember(bytes) { mutableStateOf<String?>(null) }
    LaunchedEffect(bytes, renderer, dispatcher) {
        try {
            sizes = withContext(dispatcher) { renderer.pageSizes(bytes) }
        } catch (e: PdfParseException) {
            error = e.message
        } catch (e: PdfUnsupportedPlatformException) {
            error = e.message
        }
    }
    // 1 fits a page's width to the view.
    var zoom by remember { mutableFloatStateOf(1f) }
    val listState = rememberLazyListState()
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { zoom = (zoom / ZOOM_STEP).coerceAtLeast(MIN_ZOOM) }, enabled = zoom > MIN_ZOOM) {
                Text("Zoom out")
            }
            Text("${(zoom * PERCENT).roundToInt()}%", style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { zoom = (zoom * ZOOM_STEP).coerceAtMost(MAX_ZOOM) }, enabled = zoom < MAX_ZOOM) {
                Text("Zoom in")
            }
            TextButton(onClick = { zoom = 1f }, enabled = zoom != 1f) { Text("Fit width") }
            Spacer(Modifier.weight(1f))
            sizes?.let { pages ->
                Text(
                    "Page ${(listState.firstVisibleItemIndex + 1).coerceAtMost(pages.size)} of ${pages.size}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val pages = sizes
        when {
            error != null -> Text("Can't show this PDF: $error", color = MaterialTheme.colorScheme.error)
            pages == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> PdfPages(bytes, pages, zoom, listState, renderer, dispatcher)
        }
    }
}

@Composable
private fun PdfPages(
    bytes: ByteArray,
    pages: List<PdfPageSize>,
    zoom: Float,
    listState: LazyListState,
    renderer: PdfRenderer,
    dispatcher: CoroutineDispatcher,
) {
    val horizontalScrollState = rememberScrollState()
    Column(modifier = Modifier.linuxHorizontalScrollWheel(horizontalScrollState)) {
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)) {
            val pageWidth = (maxWidth - PAGE_MARGIN * 2) * zoom
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().horizontalScroll(horizontalScrollState),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(PAGE_GAP),
                contentPadding = PaddingValues(PAGE_MARGIN),
            ) {
                itemsIndexed(pages) { index, size -> PdfPageImageView(bytes, index, size, pageWidth, renderer, dispatcher) }
            }
            VerticalScrollbarForLazyList(
                lazyListState = listState,
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            )
        }
        HorizontalScrollbarForScrollState(scrollState = horizontalScrollState, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun PdfPageImageView(
    bytes: ByteArray,
    index: Int,
    size: PdfPageSize,
    width: Dp,
    renderer: PdfRenderer,
    dispatcher: CoroutineDispatcher,
) {
    val height = width * (size.height / size.width)
    val density = LocalDensity.current
    val [pixelWidth, pixelHeight] = with(density) { renderSize(width.toPx(), height.toPx()) }
    // The last drawing stays, stretched, while the page is drawn again at a new zoom.
    var image by remember(bytes, index) { mutableStateOf<ImageBitmap?>(null) }
    var failure by remember(bytes, index) { mutableStateOf<String?>(null) }
    LaunchedEffect(bytes, index, pixelWidth, pixelHeight, renderer, dispatcher) {
        try {
            // Drawing a page takes a while; off the UI thread.
            image =
                withContext(dispatcher) {
                    val page = renderer.render(bytes, index, pixelWidth, pixelHeight)
                    rgbaImageBitmap(page.width, page.height, page.rgba)
                }
        } catch (e: PdfParseException) {
            failure = e.message
        }
    }
    Box(
        modifier =
            Modifier
                .size(width, height)
                .background(Color.White)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant),
        contentAlignment = Alignment.Center,
    ) {
        val drawn = image
        when {
            drawn != null -> {
                Image(
                    drawn,
                    contentDescription = "Page ${index + 1}",
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            failure != null -> {
                Text("Page ${index + 1}: $failure", color = MaterialTheme.colorScheme.error)
            }

            else -> {
                CircularProgressIndicator()
            }
        }
    }
}

/** The page's pixel size on screen, shrunk to what [PdfRenderer.render] draws at most, keeping its proportions. */
private fun renderSize(
    width: Float,
    height: Float,
): Pair<Int, Int> {
    val shrink = minOf(1f, PdfRenderer.MAX_RENDER_SIDE / max(width, height))
    return (width * shrink).roundToInt().coerceAtLeast(1) to (height * shrink).roundToInt().coerceAtLeast(1)
}
