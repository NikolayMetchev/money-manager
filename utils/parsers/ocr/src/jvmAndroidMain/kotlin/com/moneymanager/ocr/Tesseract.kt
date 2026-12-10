package com.moneymanager.ocr

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class Tesseract(
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val library: () -> String,
) : Ocr {
    private val api by lazy {
        try {
            Native.load(library(), Api::class.java) as Api
        } catch (e: LinkageError) {
            throw OcrException("Could not load the bundled OCR engine.", e)
        }
    }

    private val model by lazy {
        Tesseract::class.java.getResourceAsStream("/ocr/eng.traineddata")?.use { it.readBytes() }
            ?: throw OcrException("The English OCR model is missing.")
    }

    override suspend fun recognize(image: OcrImage): List<OcrWord> =
        withContext(dispatcher) {
            val grayscale = image.grayscale()
            Memory(grayscale.size.toLong()).use { pixels ->
                val handle = api.TessBaseAPICreate() ?: throw OcrException("Could not create an OCR session.")
                try {
                    val status = api.TessBaseAPIInit5(handle, model, model.size, "eng", LSTM_ONLY, null, 0, null, null, 0, 0)
                    if (status != 0) throw OcrException("Could not initialize English OCR.")
                    api.TessBaseAPISetPageSegMode(handle, image.layout.tesseractMode)
                    pixels.write(0, grayscale, 0, grayscale.size)
                    api.TessBaseAPISetImage(handle, pixels, image.width, image.height, 1, image.width)
                    api.TessBaseAPISetSourceResolution(handle, image.resolution)
                    if (api.TessBaseAPIRecognize(handle, null) != 0) throw OcrException("Could not recognize the scanned page.")
                    words(handle)
                } finally {
                    api.TessBaseAPIDelete(handle)
                }
            }
        }

    private fun words(handle: Pointer): List<OcrWord> {
        val iterator = api.TessBaseAPIGetIterator(handle) ?: return emptyList()
        try {
            val page = api.TessResultIteratorGetPageIterator(iterator)
            val left = IntByReference()
            val top = IntByReference()
            val right = IntByReference()
            val bottom = IntByReference()
            return buildList {
                do {
                    if (api.TessPageIteratorBoundingBox(page, WORD_LEVEL, left, top, right, bottom) != 0) {
                        val text = api.TessResultIteratorGetUTF8Text(iterator, WORD_LEVEL)
                        if (text != null) {
                            try {
                                val word = text.getString(0, "UTF-8").trim()
                                if (word.isNotEmpty()) add(OcrWord(word, left.value, top.value, right.value, bottom.value))
                            } finally {
                                api.TessDeleteText(text)
                            }
                        }
                    }
                } while (api.TessResultIteratorNext(iterator, WORD_LEVEL) != 0)
            }
        } finally {
            api.TessResultIteratorDelete(iterator)
        }
    }

    @Suppress("FunctionName", "FunctionNaming", "ktlint:standard:function-naming", "LongParameterList", "TooManyFunctions")
    internal interface Api : Library {
        fun TessBaseAPICreate(): Pointer?

        fun TessBaseAPIDelete(handle: Pointer)

        fun TessBaseAPIInit5(
            handle: Pointer,
            data: ByteArray,
            size: Int,
            language: String,
            mode: Int,
            configs: Pointer?,
            configCount: Int,
            vars: Pointer?,
            values: Pointer?,
            varCount: Long,
            onlyNonDebug: Int,
        ): Int

        fun TessBaseAPISetPageSegMode(
            handle: Pointer,
            mode: Int,
        )

        fun TessBaseAPISetImage(
            handle: Pointer,
            pixels: Pointer,
            width: Int,
            height: Int,
            pixelBytes: Int,
            stride: Int,
        )

        fun TessBaseAPISetSourceResolution(
            handle: Pointer,
            ppi: Int,
        )

        fun TessBaseAPIRecognize(
            handle: Pointer,
            monitor: Pointer?,
        ): Int

        fun TessBaseAPIGetIterator(handle: Pointer): Pointer?

        fun TessResultIteratorGetPageIterator(iterator: Pointer): Pointer

        fun TessPageIteratorBoundingBox(
            iterator: Pointer,
            level: Int,
            left: IntByReference,
            top: IntByReference,
            right: IntByReference,
            bottom: IntByReference,
        ): Int

        fun TessResultIteratorGetUTF8Text(
            iterator: Pointer,
            level: Int,
        ): Pointer?

        fun TessResultIteratorNext(
            iterator: Pointer,
            level: Int,
        ): Int

        fun TessResultIteratorDelete(iterator: Pointer)

        fun TessDeleteText(text: Pointer)
    }
}
