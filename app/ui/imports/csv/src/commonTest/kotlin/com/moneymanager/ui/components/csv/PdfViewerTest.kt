@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.components.csv

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.moneymanager.pdf.testing.STATEMENT_EXCERPT_PDF
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlin.test.Test

class PdfViewerTest {
    @Test
    fun drawsEachPageAndZooms() {
        runMoneyManagerComposeUiTest {
            setContent {
                MaterialTheme {
                    PdfViewer(bytes = STATEMENT_EXCERPT_PDF)
                }
            }
            waitFor(hasText("Page 1 of 1"))
            waitFor(hasContentDescription("Page 1"))

            onNodeWithText("Zoom in").performClick()
            waitFor(hasText("125%"))
            onNodeWithText("Fit width").performClick()
            waitFor(hasText("100%"))
        }
    }

    @Test
    fun saysWhenTheBytesAreNotAPdf() {
        runMoneyManagerComposeUiTest {
            setContent {
                MaterialTheme {
                    PdfViewer(bytes = "not a pdf".encodeToByteArray())
                }
            }
            waitFor(hasText("Can't show this PDF", substring = true))
        }
    }

    // pdfium draws off the UI thread, so the first page can take a moment.
    private fun ComposeUiTest.waitFor(matcher: SemanticsMatcher) {
        waitUntil(timeoutMillis = 10_000) { onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }
}
