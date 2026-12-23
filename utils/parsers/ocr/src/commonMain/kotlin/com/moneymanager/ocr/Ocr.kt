package com.moneymanager.ocr

fun interface Ocr {
    /**
     * Recognizes words in an opaque RGBA image, with each row immediately following the previous one.
     * The returned boxes are in pixels, measured from the top-left corner.
     */
    suspend fun recognize(image: OcrImage): List<OcrWord>
}

/**
 * An image to recognize. [resolution] is its pixels per inch: Tesseract sizes text by it, and left to guess it from a scan
 * it can guess far off (a form's ruled boxes read as huge text) and drop the words inside the boxes.
 */
class OcrImage(
    val rgba: ByteArray,
    val width: Int,
    val height: Int,
    val resolution: Int,
    val layout: OcrLayout = OcrLayout.SPARSE,
) {
    init {
        require(resolution > 0) { "OCR image resolution must be positive." }
        require(width > 0 && height > 0 && rgba.size % RGBA_BYTES == 0 && rgba.size / RGBA_BYTES.toLong() == width.toLong() * height) {
            "OCR image dimensions do not match its RGBA buffer."
        }
    }
}

enum class OcrLayout(
    internal val tesseractMode: Int,
) {
    SPARSE(11),
    SINGLE_BLOCK(6),
    AUTOMATIC(3),
    SINGLE_COLUMN(4),
}

data class OcrWord(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

class OcrException(
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

/** Returns the local OCR engine when this platform supports it. */
expect fun createOcr(): Ocr?

internal const val RGBA_BYTES = 4
internal const val LSTM_ONLY = 1
internal const val WORD_LEVEL = 3

// Giving Tesseract luminance directly preserves faint strokes in colour scans.
internal fun OcrImage.grayscale(): ByteArray =
    ByteArray(width * height) { index ->
        val offset = index * RGBA_BYTES
        val red = rgba[offset].toUByte().toInt()
        val green = rgba[offset + 1].toUByte().toInt()
        val blue = rgba[offset + 2].toUByte().toInt()
        ((LUMA_RED * red + LUMA_GREEN * green + LUMA_BLUE * blue + LUMA_SCALE / 2) / LUMA_SCALE).toByte()
    }

private const val LUMA_RED = 299
private const val LUMA_GREEN = 587
private const val LUMA_BLUE = 114
private const val LUMA_SCALE = 1000
