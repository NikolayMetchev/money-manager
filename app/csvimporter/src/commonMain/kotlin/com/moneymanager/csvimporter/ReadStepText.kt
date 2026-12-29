package com.moneymanager.csvimporter

import com.moneymanager.pdf.PdfReadStep

/** The share of a PDF's reading that the first way of scanning it is shown as: the others are rarely all tried. */
private const val FIRST_SCAN = 0.9f

/** What this step is, in words for a person. */
fun PdfReadStep.says(): String =
    when (this) {
        PdfReadStep.Parsing -> {
            "parsing"
        }

        is PdfReadStep.Scanning -> {
            val again = if (attempt > 1) " again, way $attempt of $attempts" else ""
            "OCR scanning page $page of $pages$again"
        }
    }

/** How far through reading a PDF this step is, from 0 to 1. It only grows from one step to the next. */
val PdfReadStep.done: Float
    get() =
        when (this) {
            PdfReadStep.Parsing -> {
                0f
            }

            is PdfReadStep.Scanning -> {
                val pass = (page - 1).toFloat() / pages
                if (attempt == 1) {
                    FIRST_SCAN * pass
                } else {
                    FIRST_SCAN + (1 - FIRST_SCAN) * (attempt - 2 + pass) / (attempts - 1)
                }
            }
        }
