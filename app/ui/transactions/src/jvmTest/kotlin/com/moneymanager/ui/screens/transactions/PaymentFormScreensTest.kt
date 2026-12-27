package com.moneymanager.ui.screens.transactions

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importer.createEntity
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.parts.SaveQueues
import com.moneymanager.presenter.transactions.AddPaymentRef
import com.moneymanager.presenter.transactions.FormAccount
import com.moneymanager.presenter.transactions.FormFee
import com.moneymanager.presenter.transactions.FormLine
import com.moneymanager.presenter.transactions.FormPart
import com.moneymanager.presenter.transactions.PaymentForm
import com.moneymanager.presenter.transactions.TransactionPages
import com.moneymanager.presenter.transactions.withPart
import com.moneymanager.presenter.why.WhyPages
import com.moneymanager.query.TransactionFilter
import com.moneymanager.query.TransactionQueries
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import com.moneymanager.ui.foundation.AppFrame
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.Screens
import com.moneymanager.ui.screens.why.WhyScreens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")
private val TODAY = LocalDate(2026, 12, 20)

private fun ComposeUiTest.awaitText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

private class App(
    val database: MoneyManagerDatabase,
    val pages: TransactionPages,
    val changes: MutableStateFlow<String>,
    private val why: WhyScreens,
    val transactions: TransactionScreens,
) {
    fun ComposeUiTest.show() {
        setContent { AppFrame(listOf(transactions, why), opensWith = Place.TRANSACTIONS, changes = changes) }
        awaitText("transaction")
    }
}

class PaymentFormScreensTest {
    private fun app(test: suspend App.() -> Unit) =
        runBlocking {
            withTestLedger { ledger ->
                val database = ledger.database
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                // A ledger in memory has one connection, so everything reads and saves on the thread that asks.
                val scope = CoroutineScope(Dispatchers.Unconfined)
                var later = NOW.toEpochMilliseconds()
                val stamp = { Instant.fromEpochMilliseconds(++later).onTestDevice() }
                val pages = TransactionPages(ledger, stamp, SaveQueues(scope), dispatcher = Dispatchers.Unconfined)
                val transactions = TransactionScreens(pages) { TODAY }
                val why = WhyScreens(WhyPages(ledger, stamp), transactions)
                App(database, pages, MutableStateFlow("0"), why, transactions).test()
                scope.cancel()
            }
        }

    private suspend fun App.asset(code: String): Long =
        pages
            .choices()
            .assets
            .firstOrNull { it.symbol == code }
            ?.id ?: database.createEntity(EntityKind.ASSET, code, NOW.onTestDevice())

    private suspend fun App.account(name: String) =
        FormAccount.Known(database.createEntity(EntityKind.ACCOUNT, name, NOW.onTestDevice()), name)

    private suspend fun App.add(change: (PaymentForm) -> PaymentForm) {
        val open = checkNotNull(pages.openForm(null, TODAY))
        pages.save(open, change(open.form.copy(date = "2026-12-19")), TODAY)
    }

    private suspend fun App.matching(text: String): Int =
        TransactionQueries(database).page(TransactionFilter(text = text), limit = 10).rows.size

    @Test
    fun `a form that a page offers opens filled in`() =
        app {
            val offered = PaymentForm(date = "2026-12-01", description = "Held before")
            val link =
                object : Screens {
                    override fun list(place: Place): PaneContent = { LaunchedEffect(Unit) { open(AddPaymentRef(offered)) } }
                }
            runComposeUiTest {
                setContent { AppFrame(listOf(link, transactions), opensWith = Place.TRANSACTIONS) }
                awaitText("Add a payment")
                awaitText("Held before")
            }
        }

    @Test
    fun `an exchange opens on its form with its fee and saves a new description`() =
        app {
            val exchange = account("Coin desk")
            val btc = asset("BTC")
            val eth = asset("ETH")
            add {
                it.copy(
                    description = "Coin swap",
                    more = true,
                    exchange = true,
                    gave = listOf(FormLine(exchange, "1", btc)),
                    received = listOf(FormLine(exchange, "15", eth)),
                    fees = listOf(FormFee(exchange, "0.02", btc)),
                )
            }
            runComposeUiTest {
                show()
                awaitText("Coin desk")
                onAllNodesWithText("Coin desk", substring = true).onFirst().performClick()
                awaitText("Change")
                onNodeWithText("Change").performClick()
                awaitText("Change the exchange")
                awaitText("Paid by")
                awaitText("Fee")
                onNode(hasSetTextAction() and hasText("Coin swap", substring = true)).performTextReplacement("Coins swapped")
                onNodeWithText("Save").performScrollTo().performClick()
                awaitText("Undo")
                changes.value = "1"
                awaitText("Coins swapped")
            }
            assertEquals(1, matching("Coins swapped"))
        }

    @Test
    fun `a typed payment is removed only once the person agrees`() =
        app {
            val pound = asset("GBP")
            val wallet = account("Pocket")
            val shop = account("Kiosk")
            add {
                it
                    .copy(description = "Gum")
                    .from(wallet)
                    .to(shop)
                    .amount("1")
                    .asset(pound)
            }
            runComposeUiTest {
                show()
                awaitText("Kiosk")
                onAllNodesWithText("Kiosk", substring = true).onFirst().performClick()
                awaitText("It didn't happen")
                onNodeWithText("Remove").performClick()
                awaitText("Remove this payment?")
                onNodeWithText("Cancel").performClick()
                assertEquals(1, matching("Gum"))

                onNodeWithText("Remove").performClick()
                awaitText("Remove this payment?")
                onAllNodesWithText("Remove").onLast().performClick()
                awaitText("Undo")
            }
            assertEquals(0, matching("Gum"))
        }

    @Test
    fun `what an amount was made of is shown under it on the page`() =
        app {
            val pound = asset("GBP")
            val wallet = account("Pocket")
            val shop = account("Grocer")
            add {
                it
                    .copy(description = "Weekly shop")
                    .from(wallet)
                    .to(shop)
                    .amount("50")
                    .asset(pound)
                    .withPart(part = FormPart("Loaves", "32"))
            }
            runComposeUiTest {
                show()
                awaitText("Grocer")
                onAllNodesWithText("Grocer", substring = true).onFirst().performClick()
                awaitText("Loaves")
                onNodeWithText("Change").performClick()
                awaitText("18 GBP isn't itemised.")
            }
        }
}
