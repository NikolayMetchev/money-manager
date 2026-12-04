package com.moneymanager.pdf

private val session = PdfiumSession { JvmPdfium(PdfiumLibrary.load()) }
private val textExtractor = ScanTextExtractor(session, session)

@Suppress("ktlint:standard:function-naming")
actual fun createPdfTextExtractor(): PdfTextExtractor = textExtractor

@Suppress("ktlint:standard:function-naming")
actual fun createPdfRenderer(): PdfRenderer = session
