package com.moneymanager.ui.screens.why

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.imports.SourceRequestRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.why.TransactionWhy
import com.moneymanager.query.SourceSpot
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.test.di.withTestGraph
import com.moneymanager.ui.components.LocalWriteLock
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.AppFrame
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.Screens
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

/** A list that leads to one transaction. */
private class OneTransaction(
    private val id: Long,
) : Screens {
    override fun list(place: Place): PaneContent = { PageColumn { TextAction(PageAction("Open it") { open(TransactionRef(id)) }) } }
}

/** What can be chosen to do [label]. */
internal fun opens(label: String) = SemanticsMatcher("does ") { it.config.getOrNull(SemanticsActions.OnClick)?.label == label }

/** Stands for the pages of accounts, saying which one was asked for. */
private class AccountAsked : Screens {
    override fun page(ref: PageRef): PaneContent? =
        if (ref is AccountRef) ({ PageColumn { Words("Account ${ref.account} at ${ref.at}") } }) else null
}

/** Stands for the page of a stored request, saying which item of it was asked for. */
private class RequestAsked : Screens {
    override fun page(ref: PageRef): PaneContent? =
        if (ref is SourceRequestRef) ({ PageColumn { Words("Request ${ref.request} item ${ref.path}") } }) else null
}

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

class WhyScreensTest {
    @Test
    fun `an amount opens its reasons and they lead to the row of the file`(): Unit =
        runBlocking {
            withTestGraph(NOW) { database ->
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                val pages = why
                // A transaction with an amount that a row of a file says.
                val found: Pair<TransactionWhy, String> =
                    (1L..200L).firstNotNullOf { id ->
                        val why = pages.transaction(id) ?: return@firstNotNullOf null
                        val amount = why.amounts.first()
                        val record =
                            amount.fact.supports
                                .firstOrNull()
                                ?.records
                                ?.singleOrNull() ?: return@firstNotNullOf null
                        val line = record.line ?: return@firstNotNullOf null
                        val place = assertNotNull(pages.place(amount.leg, line))
                        if (place.rows.isEmpty()) null else why to record.source
                    }
                val [why, source] = found
                runComposeUiTest {
                    setContent { AppFrame(listOf(OneTransaction(why.id), WhyScreens(pages))) }
                    onNodeWithText("Open it").performClick()
                    waitForText(why.common)

                    // The amounts are the first that open reasons; the name of the account leads elsewhere.
                    onAllNodes(opens("Why")).onFirst().performClick()
                    waitForText("Used")
                    onNode(hasText(source, substring = true) and hasText("●", substring = true)).performClick()

                    waitForText("Row ")
                    onNodeWithText("What it became").assertExists()
                    onNodeWithText("Rows around it").assertExists()
                }
                runComposeUiTest {
                    setContent { AppFrame(listOf(OneTransaction(why.id), WhyScreens(pages), AccountAsked())) }
                    onNodeWithText("Open it").performClick()
                    waitForText(why.common)

                    onAllNodes(opens("Open the account")).onFirst().performClick()

                    val account = assertIs<AccountKey.Linked>(why.amounts.first().key).id
                    waitForText("Account $account at ${why.id}")
                }
                runComposeUiTest {
                    setContent {
                        CompositionLocalProvider(LocalWriteLock provides "another program is writing") {
                            AppFrame(listOf(OneTransaction(why.id), WhyScreens(pages)))
                        }
                    }
                    onNodeWithText("Open it").performClick()
                    waitForText("Nothing can be changed: another program is writing")
                }
            }
        }

    @Test
    fun `the sources of a transaction open its row of a file or its request`(): Unit =
        runBlocking {
            withTestGraph(NOW) { database ->
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                val pages = why
                val all = (1L..200L).mapNotNull { pages.transaction(it) }
                val ofFile = all.first { why -> why.sources.any { it.spot is SourceSpot.Row } }
                val file = ofFile.sources.first { it.spot is SourceSpot.Row }
                runComposeUiTest {
                    setContent { AppFrame(listOf(OneTransaction(ofFile.id), WhyScreens(pages))) }
                    onNodeWithText("Open it").performClick()
                    waitForText("Sources")

                    onAllNodesWithText(file.name).onFirst().performClick()

                    waitForText("Rows around it")
                }

                val ofDownload = all.first { why -> why.sources.any { it.spot is SourceSpot.Item } }
                val item =
                    ofDownload.sources
                        .map { it.spot }
                        .filterIsInstance<SourceSpot.Item>()
                        .first()
                runComposeUiTest {
                    setContent { AppFrame(listOf(OneTransaction(ofDownload.id), WhyScreens(pages), RequestAsked())) }
                    onNodeWithText("Open it").performClick()
                    waitForText("Sources")

                    onAllNodesWithText("API request and response", substring = true).onFirst().performClick()

                    waitForText("Request ${item.request} item ${item.path}")
                }
            }
        }

    @Test
    fun `an item of a download leads to its request`(): Unit =
        runBlocking {
            withTestGraph(NOW) { database ->
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                val pages = why
                // A transaction with an amount that an item of a download says.
                val found: Pair<TransactionWhy, String> =
                    (1L..200L).firstNotNullOf { id ->
                        val why = pages.transaction(id) ?: return@firstNotNullOf null
                        val amount = why.amounts.first()
                        val record =
                            amount.fact.supports
                                .firstOrNull()
                                ?.records
                                ?.singleOrNull() ?: return@firstNotNullOf null
                        val line = record.line ?: return@firstNotNullOf null
                        val place = assertNotNull(pages.place(amount.leg, line))
                        if (place.items.isEmpty()) null else why to record.source
                    }
                val [why, source] = found
                runComposeUiTest {
                    setContent { AppFrame(listOf(OneTransaction(why.id), WhyScreens(pages), RequestAsked())) }
                    onNodeWithText("Open it").performClick()
                    waitForText(why.common)
                    onAllNodes(opens("Why")).onFirst().performClick()
                    waitForText("Used")
                    onNode(hasText(source, substring = true) and hasText("●", substring = true)).performClick()
                    waitForText("Open API request and response")

                    onAllNodesWithText("Open API request and response").onFirst().performClick()

                    waitForText("Request ")
                }
            }
        }
}
