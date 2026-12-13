package com.moneymanager.ui.screens.transactions

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AccountRow
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.ExchangeOrderId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PagingInfo
import com.moneymanager.domain.model.PagingResult
import com.moneymanager.domain.model.TransactionKind
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.repository.write.TransactionWriteRepository
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import com.moneymanager.ui.util.ScreenSizeClass
import com.moneymanager.ui.util.formatAmount
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.flow.flowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock

@OptIn(ExperimentalTestApi::class)
internal class TransactionRelationshipBadgesTest : AccountTransactionsScreenFixture() {
    @Test
    fun feeBadges_distinguishMainAndFee_andEachLinksToTheOther() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val usd = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val own = Account(id = AccountId(1L), name = "Checking", openingDate = now)
            val feesAccount = Account(id = AccountId(2L), name = "Checking Fees", openingDate = now)
            val mainId = TransferId(10L)
            val feeId = TransferId(11L)

            // The main transaction links forward to its fee; the fee links back to its main.
            val mainRow =
                AccountRow(
                    transactionId = mainId,
                    timestamp = now,
                    description = "Coffee",
                    accountId = own.id,
                    transactionAmount = Money(-500, usd),
                    runningBalance = Money(-500, usd),
                    sourceAccountId = own.id,
                    targetAccountId = feesAccount.id,
                    feeTransferId = feeId,
                )
            val feeRow =
                AccountRow(
                    transactionId = feeId,
                    timestamp = now,
                    description = "Card charge",
                    accountId = own.id,
                    transactionAmount = Money(-29, usd),
                    runningBalance = Money(-529, usd),
                    sourceAccountId = own.id,
                    targetAccountId = feesAccount.id,
                    feeParentTransferId = mainId,
                )

            var linkClicked: TransferId? = null
            setContent {
                ProvideSchemaAwareScope {
                    Column {
                        AccountTransactionCard(
                            runningBalance = mainRow,
                            accounts = listOf(own, feesAccount),
                            screenSizeClass = ScreenSizeClass.Expanded,
                            onFeeLinkClick = { linkClicked = it },
                        )
                        AccountTransactionCard(
                            runningBalance = feeRow,
                            accounts = listOf(own, feesAccount),
                            screenSizeClass = ScreenSizeClass.Expanded,
                            onFeeLinkClick = { linkClicked = it },
                        )
                    }
                }
            }
            waitForIdle()

            // Two distinct badges: "Has fee" on the main transaction, "Fee" on the fee movement.
            onNodeWithText("Has fee").assertIsDisplayed()
            onNodeWithText("Fee").assertIsDisplayed()

            // Clicking the main's badge jumps to the fee transfer...
            onNodeWithText("Has fee").performClick()
            waitForIdle()
            assertEquals(feeId, linkClicked)

            // ...and clicking the fee's badge jumps back to the main transaction.
            onNodeWithText("Fee").performClick()
            waitForIdle()
            assertEquals(mainId, linkClicked)
        }
    }

    @Test
    fun orderBadge_showsOnLinkedTradeRow_andReportsItsOrderId() {
        runMoneyManagerComposeUiTest {
            // A trade row filling an exchange order carries the order id from the AccountRow join and
            // renders a clickable "Order" badge; a trade with no order shows none.
            val now = Clock.System.now()
            val usd = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val exchange = Account(id = AccountId(10L), name = "Exchange", openingDate = now)
            val orderId = ExchangeOrderId(77L)
            val linkedRow =
                AccountRow(
                    transactionId = TransferId(20L),
                    timestamp = now,
                    description = "Buy BTC/USD",
                    accountId = exchange.id,
                    transactionAmount = Money(500, usd),
                    runningBalance = Money(500, usd),
                    sourceAccountId = exchange.id,
                    targetAccountId = exchange.id,
                    exchangeOrderId = orderId,
                    kind = TransactionKind.TRADE,
                )
            val unlinkedRow =
                linkedRow.copy(
                    transactionId = TransferId(21L),
                    description = "Sell BTC/USD",
                    exchangeOrderId = null,
                )

            var clicked: ExchangeOrderId? = null
            setContent {
                ProvideSchemaAwareScope {
                    Column {
                        AccountTransactionCard(
                            runningBalance = linkedRow,
                            accounts = listOf(exchange),
                            screenSizeClass = ScreenSizeClass.Expanded,
                            onOrderLinkClick = { clicked = it },
                        )
                        AccountTransactionCard(
                            runningBalance = unlinkedRow,
                            accounts = listOf(exchange),
                            screenSizeClass = ScreenSizeClass.Expanded,
                            onOrderLinkClick = { clicked = it },
                        )
                    }
                }
            }
            waitForIdle()

            onAllNodesWithText("Order").assertCountEquals(1)
            onNodeWithText("Order").performClick()
            waitForIdle()
            assertEquals(orderId, clicked)
        }
    }

    @Test
    fun sameAccountTrade_rendersAsOneLine_withBothLegsAndBalances() {
        runMoneyManagerComposeUiTest {
            // A trade inside one account (e.g. BTC→USD on an exchange) produces two running-balance
            // rows with the same transaction AND account ids, differing only in asset. The list key
            // must include the asset or LazyColumn throws "Key ... was already used".
            val now = Clock.System.now()
            val usd = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val btc = Currency(id = CurrencyId(2L), code = "BTC", name = "Bitcoin", scaleFactor = 100)
            val exchange = Account(id = AccountId(10L), name = "Exchange", openingDate = now)
            val tradeId = TransferId(19157L)
            val legs =
                listOf(
                    AccountRow(
                        transactionId = tradeId,
                        timestamp = now,
                        description = "BTC to USD trade",
                        accountId = exchange.id,
                        transactionAmount = Money(-100, btc),
                        runningBalance = Money(0, btc),
                        sourceAccountId = exchange.id,
                        targetAccountId = exchange.id,
                        kind = TransactionKind.TRADE,
                    ),
                    AccountRow(
                        transactionId = tradeId,
                        timestamp = now,
                        description = "BTC to USD trade",
                        accountId = exchange.id,
                        transactionAmount = Money(500, usd),
                        runningBalance = Money(500, usd),
                        sourceAccountId = exchange.id,
                        targetAccountId = exchange.id,
                        kind = TransactionKind.TRADE,
                    ),
                )
            val transactionRepository =
                mock<TransactionWriteRepository>(MockMode.autoUnit) {
                    every { getTransactionById(any()) } returns flowOf(null)
                    every { getTransactionsByAccount(any()) } returns flowOf(emptyList())
                    every { getTransactionsByDateRange(any(), any()) } returns flowOf(emptyList())
                    every { getTransactionsByAccountAndDateRange(any(), any(), any()) } returns flowOf(emptyList())
                    every { getAccountBalances() } returns flowOf(emptyList())
                    every { getAccountIdsWithTransactions() } returns flowOf(emptySet())
                    everySuspend { getRunningBalanceByAccountPaginated(any(), any(), any(), any()) } returns
                        PagingResult(items = legs, pagingInfo = PagingInfo(null, null, hasMore = false))
                    everySuspend { getRunningBalanceByAccountPaginatedBackward(any(), any(), any(), any(), any()) } returns
                        PagingResult(emptyList(), PagingInfo(null, null, false))
                }

            setContent {
                ProvideSchemaAwareScope {
                    AccountTransactionsScreen(
                        accountId = exchange.id,
                        transactionRepository = transactionRepository,
                        accountRepository = createAccountRepository(listOf(exchange)),
                        accountAttributeRepository = createAccountAttributeRepository(),
                        categoryRepository = createCategoryRepository(),
                        currencyRepository = createCurrencyRepository(listOf(usd, btc)),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        exchangeOrderRepository = createExchangeOrderRepository(),
                        maintenance = createMaintenance(),
                        onAccountIdChange = {},
                        onAssetIdChange = {},
                    )
                }
            }
            waitForIdle()

            // The two legs are one line: the spent BTC leg, with the received USD balance under its own.
            onAllNodesWithText("BTC to USD trade").assertCountEquals(1)
            onAllNodesWithContentDescription("Trade").assertCountEquals(1)
            onNodeWithTag("tradeCounterBalance").assertTextEquals(formatAmount(Money(500, usd)))
        }
    }

    @Test
    fun passThroughBadges_distinguishFundingAndSpend_andEachLinksToTheOther() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val usd = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val card = Account(id = AccountId(1L), name = "Crypto.com", openingDate = now)
            val conduit = Account(id = AccountId(2L), name = "Curve", openingDate = now)
            val merchant = Account(id = AccountId(3L), name = "National Lottery", openingDate = now)
            val fundingId = TransferId(10L)
            val spendId = TransferId(11L)

            // Funding leg (card -> conduit) links forward to the spend leg; spend (conduit -> merchant) back.
            val fundingRow =
                AccountRow(
                    transactionId = fundingId,
                    timestamp = now,
                    description = "Curve",
                    accountId = conduit.id,
                    transactionAmount = Money(1010, usd),
                    runningBalance = Money(1010, usd),
                    sourceAccountId = card.id,
                    targetAccountId = conduit.id,
                    passThroughSpendId = spendId,
                )
            val spendRow =
                AccountRow(
                    transactionId = spendId,
                    timestamp = now,
                    description = "National Lottery",
                    accountId = conduit.id,
                    transactionAmount = Money(-1010, usd),
                    runningBalance = Money(0, usd),
                    sourceAccountId = conduit.id,
                    targetAccountId = merchant.id,
                    passThroughFundingId = fundingId,
                )

            var linkClicked: TransferId? = null
            setContent {
                ProvideSchemaAwareScope {
                    Column {
                        AccountTransactionCard(
                            runningBalance = fundingRow,
                            accounts = listOf(card, conduit, merchant),
                            screenSizeClass = ScreenSizeClass.Expanded,
                            onFeeLinkClick = { linkClicked = it },
                        )
                        AccountTransactionCard(
                            runningBalance = spendRow,
                            accounts = listOf(card, conduit, merchant),
                            screenSizeClass = ScreenSizeClass.Expanded,
                            onFeeLinkClick = { linkClicked = it },
                        )
                    }
                }
            }
            waitForIdle()

            // "Pass-through" on the funding leg, "Via conduit" on the spend leg.
            onNodeWithText("Pass-through").assertIsDisplayed()
            onNodeWithText("Via conduit").assertIsDisplayed()

            // Clicking the funding leg's badge jumps to the spend leg...
            onNodeWithText("Pass-through").performClick()
            waitForIdle()
            assertEquals(spendId, linkClicked)

            // ...and clicking the spend leg's badge jumps back to the funding leg.
            onNodeWithText("Via conduit").performClick()
            waitForIdle()
            assertEquals(fundingId, linkClicked)
        }
    }

    @Test
    fun clickingFeeBadge_whenLinkedTransferAlreadyInList_doesNotNavigate() {
        runMoneyManagerComposeUiTest {
            // Given: an account showing both a transaction and its linked fee (both fit on screen).
            val now = Clock.System.now()
            val usd = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val own = Account(id = AccountId(1L), name = "Checking", openingDate = now)
            val shop = Account(id = AccountId(2L), name = "Coffee Shop", openingDate = now)
            val feesAccount = Account(id = AccountId(3L), name = "Checking Fees", openingDate = now)
            val mainTransfer =
                Transfer(
                    id = TransferId(10L),
                    timestamp = now,
                    description = "Coffee",
                    sourceAccountId = own.id,
                    targetAccountId = shop.id,
                    amount = Money.fromDisplayValue("100", usd),
                )
            val feeTransfer =
                Transfer(
                    id = TransferId(11L),
                    timestamp = now,
                    description = "Card charge",
                    sourceAccountId = own.id,
                    targetAccountId = feesAccount.id,
                    amount = Money.fromDisplayValue("1", usd),
                )

            val accountRepository = createAccountRepository(listOf(own, shop, feesAccount))
            val transactionRepository =
                createTransactionRepository(listOf(mainTransfer, feeTransfer), feeLinks = mapOf(10L to 11L))

            // The navigation fallback must NOT fire when the linked transfer is already in the list.
            var navigated = false

            setContent {
                ProvideSchemaAwareScope {
                    AccountTransactionsScreen(
                        accountId = own.id,
                        transactionRepository = transactionRepository,
                        accountRepository = accountRepository,
                        accountAttributeRepository = createAccountAttributeRepository(),
                        categoryRepository = createCategoryRepository(),
                        currencyRepository = createCurrencyRepository(listOf(usd)),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        exchangeOrderRepository = createExchangeOrderRepository(),
                        maintenance = createMaintenance(),
                        onFeeLinkClick = { navigated = true },
                    )
                }
            }

            waitForIdle()

            // When: clicking the fee badge whose linked main transaction is already on screen.
            onNodeWithText("Fee").performClick()
            waitForIdle()

            // Then: it's handled in place (highlight) — no navigation to another screen.
            assertEquals(false, navigated)
        }
    }
}
