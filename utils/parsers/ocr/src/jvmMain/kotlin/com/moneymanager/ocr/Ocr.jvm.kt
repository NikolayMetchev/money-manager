package com.moneymanager.ocr

private val tesseract =
    Tesseract {
        val entries =
            Ocr::class.java
                .getResourceAsStream("/ocr/libraries.txt")
                ?.bufferedReader()
                ?.use { it.readLines() }
                ?: throw OcrException("This build has no bundled OCR libraries for this platform.")
        val paths = unpackLibraries(entries.map { it to readLibrary(it) })
        // Windows resolves the MinGW DLLs by name when loading Tesseract through JNA.
        paths.drop(1).asReversed().forEach(System::load)
        paths.first()
    }

private fun readLibrary(name: String): ByteArray =
    Ocr::class.java.getResourceAsStream("/ocr/$name")?.use { it.readBytes() }
        ?: throw OcrException("The bundled OCR library $name is missing.")

actual fun createOcr(): Ocr? = tesseract
