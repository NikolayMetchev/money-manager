package com.moneymanager.pdf

private val session = PdfiumSession { NativePdfium.load() }

@Suppress("ktlint:standard:function-naming")
actual fun createPdfTextExtractor(): PdfTextExtractor = session

@Suppress("ktlint:standard:function-naming")
actual fun createPdfRenderer(): PdfRenderer = session
