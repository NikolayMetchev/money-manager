package com.moneymanager.pdf

private val session = PdfiumSession { NativePdfium.load() }
private val textExtractor = ScanTextExtractor(session, session)

@Suppress("ktlint:standard:function-naming")
actual fun createPdfTextExtractor(): PdfTextExtractor = textExtractor

@Suppress("ktlint:standard:function-naming")
actual fun createPdfRenderer(): PdfRenderer = session
