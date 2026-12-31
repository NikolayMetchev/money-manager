package com.moneymanager.ui.screens.why

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.moneymanager.compose.bitmap.rgbaImageBitmap
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.pdf.PdfPageSize
import com.moneymanager.pdf.createPdfRenderer
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.why.WhyPages
import com.moneymanager.query.PageBox
import com.moneymanager.query.PdfPlace
import com.moneymanager.query.RowPosition
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope
import kotlinx.coroutines.withContext

/** The pixels a page is drawn across, sharp enough to be made larger. */
private const val PAGE_PIXELS = 1400

/** Boxes are kept in hundredths of a point. */
private const val HUNDREDTHS = 100f

/** A page as it was drawn, or why it couldn't be. */
sealed interface PageDrawing {
    class Drawn(
        val image: ImageBitmap,
        val size: PdfPageSize,
    ) : PageDrawing

    class Failed(
        val why: String,
    ) : PageDrawing
}

class PdfPicture(
    val place: PdfPlace,
    val drawing: PageDrawing?,
    val larger: Boolean,
    val toggle: () -> Unit,
)

/** The page of the row [at] of [source], drawn. Null if the row wasn't read from a PDF. */
@Composable
internal fun PaneScope.pdfPicture(
    pages: WhyPages,
    source: Long,
    at: RowPosition,
    used: Set<Long>,
): PdfPicture? {
    val result by readCached("why.pdf", pages, source, at, used) { pages.pdf(source, at, used) }
    val place = (result as? PageRead.Ready)?.value
    return drawnPage(source, place) { pages.pdfBytes(source) }
}

/** How many pages the PDF that [bytes] reads has, for one that no text was read of; 0 until it is known. */
@Composable
fun pdfPageCount(
    source: Long,
    bytes: suspend () -> ByteArray?,
): Int {
    val renderer = remember { createPdfRenderer() }
    val count by produceState(0, source) {
        value =
            withContext(ioDispatcher) {
                runCatchingCancellable { bytes()?.let { renderer.pageSizes(it).size } ?: 0 }.getOrDefault(0)
            }
    }
    return count
}

/** The picture of [place], a page of the PDF that [bytes] reads. Null while there is no place. */
@Composable
fun drawnPage(
    source: Long,
    place: PdfPlace?,
    bytes: suspend () -> ByteArray?,
): PdfPicture? {
    var larger by remember(source) { mutableStateOf(false) }
    if (place == null) return null
    val renderer = remember { createPdfRenderer() }
    val drawing by produceState<PageDrawing?>(null, source, place.page) {
        value =
            withContext(ioDispatcher) {
                runCatchingCancellable {
                    val file = requireNotNull(bytes()) { "The file isn't kept" }
                    val size = renderer.pageSizes(file)[place.page.toInt()]
                    val height = (PAGE_PIXELS * size.height / size.width).toInt()
                    val page = renderer.render(file, place.page.toInt(), PAGE_PIXELS, height)
                    PageDrawing.Drawn(rgbaImageBitmap(page.width, page.height, page.rgba), size)
                }.getOrElse { PageDrawing.Failed(it.message ?: "It can't be drawn") }
            }
    }
    return PdfPicture(place, drawing, larger) { larger = !larger }
}

/** The page itself, with the lines that were used marked on it. */
@Composable
fun PdfPagePicture(picture: PdfPicture) {
    when (val drawing = picture.drawing) {
        null -> {
            Words("Drawing the page...", style = Theme.type.small, color = Theme.colours.quiet)
        }

        is PageDrawing.Failed -> {
            Words("There is no picture: ${drawing.why}")
        }

        is PageDrawing.Drawn -> {
            TextAction(PageAction(if (picture.larger) "Smaller" else "Larger") { picture.toggle() })
            Page(
                drawing,
                picture.place.lines
                    .filter { it.used }
                    .mapNotNull { it.box },
                picture.larger,
            )
        }
    }
}

/** The page itself with the line marked on it, then the text that was read from it with the same line marked. */
fun LazyListScope.pdfPage(
    picture: PdfPicture,
    /** Whether it says how the page was read. */
    told: Boolean = true,
) {
    val place = picture.place
    if (told) {
        item("page") {
            val how =
                when (place.method) {
                    "OCR" -> "Read from a picture of the page"
                    "TYPED" -> "Typed by you"
                    "" -> "No text has been read from it yet"
                    else -> "Read from the file's text"
                }
            Words("Page ${place.page + 1} · $how", style = Theme.type.small, color = Theme.colours.quiet)
        }
    }
    item("picture") { PdfPagePicture(picture) }
    if (place.lines.isEmpty()) return
    item("text") { Words("The text that was read", Modifier.padding(top = 8.dp), Theme.type.heading) }
    items(place.lines.size) { index ->
        val line = place.lines[index]
        Named((index + 1).toString(), line.text, line.used, narrow = true)
    }
}

@Composable
private fun Page(
    drawing: PageDrawing.Drawn,
    marked: List<PageBox>,
    larger: Boolean,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = if (larger) maxWidth * 2 else maxWidth
        val height = width * (drawing.size.height / drawing.size.width)
        val accent = Theme.colours.accent
        Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            Box(Modifier.width(width).height(height).border(1.dp, Theme.colours.quiet)) {
                Image(drawing.image, "The page", Modifier.width(width).height(height), contentScale = ContentScale.FillBounds)
                Canvas(Modifier.width(width).height(height)) {
                    val scale = size.width / drawing.size.width / HUNDREDTHS
                    for (box in marked) {
                        val corner = Offset(box.left * scale, box.top * scale)
                        val area = Size((box.right - box.left) * scale, (box.bottom - box.top) * scale)
                        drawRect(accent.copy(alpha = 0.2f), corner, area)
                        drawRect(accent, corner, area, style = Stroke(1.dp.toPx()))
                    }
                }
            }
        }
    }
}
