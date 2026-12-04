package com.moneymanager.ui.screens.transactions

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.waitUntilExactlyOneExists
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AccountRow
import com.moneymanager.domain.model.CryptoAsset
import com.moneymanager.domain.model.CryptoId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.Trade
import com.moneymanager.domain.model.TradeId
import com.moneymanager.domain.model.TransactionKind
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.repository.CryptoReadRepository
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.ImportResult
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import com.moneymanager.ui.util.ScreenSizeClass
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verifySuspend
import kotlinx.coroutines.flow.flowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock

@OptIn(ExperimentalTestApi::class)
internal class TradeEditorTest : AccountTransactionsScreenFixture() {
    @Test
    fun tradeEditor_displaysAssociatedFees() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val usd =
                Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val eur =
                Currency(id = CurrencyId(2L), code = "EUR", name = "Euro", scaleFactor = 100)
            val trade =
                Trade(
                    id = TradeId(42L),
                    timestamp = now,
                    description = "Buy crypto",
                    fromAccountId = AccountId(1L),
                    from = Money.fromDisplayValue("50", usd),
                    toAccountId = AccountId(2L),
                    to = Money.fromDisplayValue("45", eur),
                )
            val fee =
                Transfer(
                    id = TransferId(43L),
                    timestamp = now,
                    description = "Service fee",
                    sourceAccountId = AccountId(1L),
                    targetAccountId = AccountId(3L),
                    amount = Money.fromDisplayValue("1", usd),
                )
            val cryptoRepository =
                mock<CryptoReadRepository>(MockMode.autoUnit) {
                    every { getAllCryptoAssets() } returns flowOf(emptyList())
                }

            setContent {
                ProvideSchemaAwareScope {
                    TradeEntryDialog(
                        accountRepository = createAccountRepository(emptyList()),
                        categoryRepository = createCategoryRepository(),
                        personRepository = createPersonRepository(),
                        currencyRepository = createCurrencyRepository(listOf(usd, eur)),
                        cryptoRepository = cryptoRepository,
                        maintenance = createMaintenance(),
                        trade = trade,
                        feeTransfers = listOf(fee),
                        onDismiss = {},
                    )
                }
            }

            waitUntilExactlyOneExists(hasText("Edit Trade"))
            waitForIdle()
            onNodeWithText("Associated fees").assertExists()
            onNodeWithText("Service fee", substring = true).assertExists()
            onNodeWithText("Save trade").assertExists()
        }
    }

    @Test
    fun tradeRow_editButtonOpensTradeEditorForTradeId() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val usd = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val own = Account(id = AccountId(1L), name = "Exchange", openingDate = now)
            val other = Account(id = AccountId(2L), name = "Other", openingDate = now)
            val row =
                AccountRow(
                    transactionId = TransferId(42L),
                    timestamp = now,
                    description = "Buy crypto",
                    accountId = own.id,
                    transactionAmount = Money(-500, usd),
                    runningBalance = Money(-500, usd),
                    sourceAccountId = own.id,
                    targetAccountId = other.id,
                    kind = TransactionKind.TRADE,
                )
            var editedTrade: TradeId? = null
            var editedTransfer: Transfer? = null
            setContent {
                ProvideSchemaAwareScope {
                    AccountTransactionCard(
                        runningBalance = row,
                        accounts = listOf(own, other),
                        screenSizeClass = ScreenSizeClass.Expanded,
                        onEditClick = { editedTransfer = it },
                        onEditTradeClick = { editedTrade = it },
                    )
                }
            }
            waitForIdle()
            onNodeWithText("✏️").performClick()
            waitForIdle()
            assertEquals(TradeId(42L), editedTrade)
            assertEquals(null, editedTransfer)
        }
    }

    @Test
    fun deleteButton_reportsTheRowItWasClickedOn() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val usd = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val own = Account(id = AccountId(1L), name = "Exchange", openingDate = now)
            val other = Account(id = AccountId(2L), name = "Other", openingDate = now)
            val row =
                AccountRow(
                    transactionId = TradeId(42L),
                    timestamp = now,
                    description = "Buy crypto",
                    accountId = own.id,
                    transactionAmount = Money(-500, usd),
                    runningBalance = Money(-500, usd),
                    sourceAccountId = own.id,
                    targetAccountId = other.id,
                    kind = TransactionKind.TRADE,
                )
            var deleted: AccountRow? = null
            setContent {
                ProvideSchemaAwareScope {
                    AccountTransactionCard(
                        runningBalance = row,
                        accounts = listOf(own, other),
                        screenSizeClass = ScreenSizeClass.Expanded,
                        onDeleteClick = { deleted = it },
                    )
                }
            }
            waitForIdle()
            onNodeWithTag("deleteTransactionButton").performClick()
            waitForIdle()
            assertEquals(row, deleted)
        }
    }

    @Test
    fun tradeEditor_savesEditedDescriptionThroughImportEngine() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val usd =
                Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val eur =
                Currency(id = CurrencyId(2L), code = "EUR", name = "Euro", scaleFactor = 100)
            val trade =
                Trade(
                    id = TradeId(42L),
                    timestamp = now,
                    description = "Buy crypto",
                    fromAccountId = AccountId(1L),
                    from = Money.fromDisplayValue("50", usd),
                    toAccountId = AccountId(2L),
                    to = Money.fromDisplayValue("45", eur),
                )
            val cryptoRepository =
                mock<CryptoReadRepository>(MockMode.autoUnit) {
                    every { getAllCryptoAssets() } returns flowOf(emptyList())
                }
            val importEngine = mock<ImportEngine>(MockMode.autoUnit)
            everySuspend { importEngine.import(any()) } returns ImportResult()
            var saved = false
            var dismissed = false

            setContent {
                CompositionLocalProvider(LocalImportEngine provides importEngine) {
                    ProvideSchemaAwareScope {
                        TradeEntryDialog(
                            accountRepository = createAccountRepository(emptyList()),
                            categoryRepository = createCategoryRepository(),
                            personRepository = createPersonRepository(),
                            currencyRepository = createCurrencyRepository(listOf(usd, eur)),
                            cryptoRepository = cryptoRepository,
                            maintenance = createMaintenance(),
                            trade = trade,
                            onDismiss = { dismissed = true },
                            onSaved = { saved = true },
                        )
                    }
                }
            }

            waitUntilExactlyOneExists(hasText("Edit Trade"))
            onNodeWithText("Buy crypto").performTextReplacement("Sell crypto")
            onNodeWithText("Save trade").performClick()
            waitUntil(timeoutMillis = 5_000) { saved }
            waitForIdle()
            assertTrue(dismissed)
            verifySuspend { importEngine.import(any()) }
        }
    }

    @Test
    fun transactionEditDialog_keepsCryptoAssetWhenEditingDescription() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val bitcoin = CryptoAsset(id = CryptoId(7L), code = "BTC", name = "Bitcoin")
            val transfer =
                Transfer(
                    id = TransferId(104846L),
                    timestamp = now,
                    description = "Reconciled copy",
                    sourceAccountId = AccountId(1L),
                    targetAccountId = AccountId(2L),
                    amount = Money.fromDisplayValue("0.5", bitcoin),
                )
            val cryptoRepository =
                mock<CryptoReadRepository>(MockMode.autoUnit) {
                    every { getAllCryptoAssets() } returns flowOf(listOf(bitcoin))
                }
            val batches = mutableListOf<ImportBatch>()
            val importEngine = mock<ImportEngine>(MockMode.autoUnit)
            everySuspend { importEngine.import(any()) } calls { [batch: ImportBatch] ->
                batches += batch
                ImportResult()
            }
            var saved = false
            val accounts =
                listOf(
                    Account(id = AccountId(1L), name = "Wallet", openingDate = now),
                    Account(id = AccountId(2L), name = "Exchange", openingDate = now),
                )

            setContent {
                CompositionLocalProvider(LocalImportEngine provides importEngine) {
                    ProvideSchemaAwareScope {
                        TransactionEditDialog(
                            transaction = transfer,
                            accountRepository = createAccountRepository(accounts),
                            categoryRepository = createCategoryRepository(),
                            currencyRepository = createCurrencyRepository(emptyList()),
                            cryptoRepository = cryptoRepository,
                            attributeTypeRepository = createAttributeTypeRepository(),
                            personRepository = createPersonRepository(),
                            maintenance = createMaintenance(),
                            onDismiss = {},
                            onSaved = { saved = true },
                        )
                    }
                }
            }

            waitUntilExactlyOneExists(hasText("Edit Transaction"))
            onNodeWithText("Reconciled copy").performTextReplacement("Edited copy")
            onNodeWithText("Update").performClick()
            waitUntil(timeoutMillis = 5_000) { saved }
            assertEquals(
                Money.fromDisplayValue("0.5", bitcoin),
                batches
                    .single()
                    .transfers
                    .single()
                    .amount,
            )
        }
    }
}
