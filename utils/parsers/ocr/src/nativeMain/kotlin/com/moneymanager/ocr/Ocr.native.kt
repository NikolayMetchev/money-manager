@file:OptIn(ExperimentalForeignApi::class)

package com.moneymanager.ocr

import com.moneymanager.ocr.tesseract.mm_ocr_file
import com.moneymanager.ocr.tesseract.mm_ocr_file_count
import com.moneymanager.ocr.tesseract.mm_ocr_file_name
import com.moneymanager.ocr.tesseract.mm_ocr_load
import com.moneymanager.ocr.tesseract.mm_ocr_preload
import com.moneymanager.ocr.tesseract.mm_ocr_recognize
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private object NativeOcr : Ocr {
    private val engineLoaded: Unit by lazy {
        memScoped {
            val size = alloc<ULongVar>()
            val entries =
                (0 until mm_ocr_file_count() - 1).map { index ->
                    val name = checkNotNull(mm_ocr_file_name(index)).toKString()
                    val data = checkNotNull(mm_ocr_file(index, size.ptr))
                    name to data.readBytes(size.value.toInt())
                }
            val paths = unpackLibraries(entries)
            paths.drop(1).asReversed().filter { it.endsWith(".dll") }.forEach { path ->
                mm_ocr_preload(path)?.toKString()?.let { throw OcrException("Could not load bundled OCR dependency $path: $it") }
            }
            mm_ocr_load(paths.first())?.toKString()?.let { throw OcrException("Could not load bundled OCR: $it") }
            Unit
        }
    }

    override suspend fun recognize(image: OcrImage): List<OcrWord> =
        withContext(Dispatchers.Default) {
            engineLoaded
            val words = mutableListOf<OcrWord>()
            val context = StableRef.create(words)
            try {
                val status =
                    image.grayscale().usePinned {
                        mm_ocr_recognize(
                            it.addressOf(0).reinterpret(),
                            image.width,
                            image.height,
                            image.resolution,
                            image.layout.tesseractMode,
                            staticCFunction(::receiveWord),
                            context.asCPointer(),
                        )
                    }
                if (status == 0) throw OcrException("Could not recognize the scanned page.")
            } finally {
                context.dispose()
            }
            words
        }
}

private fun receiveWord(
    context: COpaquePointer?,
    text: CPointer<ByteVar>?,
    left: Int,
    top: Int,
    right: Int,
    bottom: Int,
) {
    val word = checkNotNull(text).toKString().trim()
    if (word.isNotEmpty()) {
        checkNotNull(context).asStableRef<MutableList<OcrWord>>().get().add(OcrWord(word, left, top, right, bottom))
    }
}

actual fun createOcr(): Ocr? = NativeOcr
