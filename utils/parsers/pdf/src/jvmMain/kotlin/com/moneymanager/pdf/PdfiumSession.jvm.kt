package com.moneymanager.pdf

private val session = PdfiumSession { JvmPdfium(PdfiumLibrary.load()) }

@Suppress("ktlint:standard:function-naming")
actual fun createPdfTextExtractor(): PdfTextExtractor = session

@Suppress("ktlint:standard:function-naming")
actual fun createPdfRenderer(): PdfRenderer = session
