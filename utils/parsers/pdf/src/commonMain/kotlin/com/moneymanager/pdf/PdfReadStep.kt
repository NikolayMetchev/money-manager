package com.moneymanager.pdf

/** What reading a PDF is doing, told as it goes: a scan takes seconds for each page. */
sealed interface PdfReadStep {
    /** The text the PDF holds is being taken out of it. */
    data object Parsing : PdfReadStep

    /**
     * OCR is about to read the [page]th (from 1) of the [pages] scanned pages. [attempt] (from 1) is which of at most
     * [attempts] ways of reading them this is: a later one is only tried while nothing made sense of the earlier ones.
     */
    data class Scanning(
        val page: Int,
        val pages: Int,
        val attempt: Int,
        val attempts: Int,
    ) : PdfReadStep
}
