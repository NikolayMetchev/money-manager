package com.moneymanager.ocr

private val tesseract = Tesseract { "tesseract" }

actual fun createOcr(): Ocr? = tesseract
