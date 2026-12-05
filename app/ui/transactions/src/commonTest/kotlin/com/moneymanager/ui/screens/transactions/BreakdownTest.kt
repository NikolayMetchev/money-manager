package com.moneymanager.ui.screens.transactions

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AccountRow
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.EntityType
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.Relationship
import com.moneymanager.domain.model.RelationshipId
import com.moneymanager.domain.model.RelationshipMember
import com.moneymanager.domain.model.RelationshipRole
import com.moneymanager.domain.model.RelationshipType
import com.moneymanager.domain.model.RelationshipTypeId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.SourceRecord
import com.moneymanager.domain.model.TransactionKind
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.repository.RelationshipReadRepository
import com.moneymanager.domain.repository.TransactionReadRepository
import com.moneymanager.domain.repository.TransferSourceReadRepository
import com.moneymanager.importengineapi.BreakdownItemInput
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import com.moneymanager.ui.util.ScreenSizeClass
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock

@OptIn(ExperimentalTestApi::class)
class BreakdownTest {
    private val now = Clock.System.now()
    private val gbp = Currency(id = CurrencyId(1L), code = "GBP", name = "British Pound", scaleFactor = 100)
    private val employer = Account(id = AccountId(1L), name = "ACME WIDGETS LIMITED", openingDate = now)
    private val payroll = Account(id = AccountId(2L), name = "Payroll: ACME WIDGETS LIMITED #4711", openingDate = now)
    private val gross = TransferId(10L)

    private fun item(
        id: Long,
        description: String,
        pence: Long,
    ) = Transfer(
        id = TransferId(id),
        timestamp = now,
        description = description,
        sourceAccountId = employer.id,
        targetAccountId = payroll.id,
        amount = Money(pence, gbp),
    )

    private val salary = item(11L, "Salary", 90_000)
    private val bonus = item(12L, "Bonus", 10_000)
    private val sacrifice = item(13L, "Salary Sacrifice", 5_000).copy(targetAccountId = AccountId(3L))

    private fun link(
        id: Long,
        typeId: Long,
        primary: TransferId,
        related: TransferId,
    ) = Relationship(
        id = RelationshipId(id),
        relationshipType = RelationshipType(RelationshipTypeId(typeId), "type $typeId"),
        members = listOf(RelationshipMember(primary, RelationshipRole.PRIMARY), RelationshipMember(related, RelationshipRole.RELATED)),
    )

    @Test
    fun aWholesItemsAreItsBreakdownLinksPrimaryEnds() =
        runTest {
            val relationships =
                mock<RelationshipReadRepository> {
                    every { getByTransaction(gross) } returns
                        flowOf(
                            listOf(
                                link(2, WellKnownIds.BREAKDOWN_RELATIONSHIP_TYPE_ID, bonus.id, gross),
                                link(1, WellKnownIds.BREAKDOWN_RELATIONSHIP_TYPE_ID, salary.id, gross),
                                // Another kind of link, and the whole being an item itself, are not its items.
                                link(3, WellKnownIds.FEE_RELATIONSHIP_TYPE_ID, TransferId(13L), gross),
                                link(4, WellKnownIds.BREAKDOWN_RELATIONSHIP_TYPE_ID, gross, TransferId(14L)),
                            ),
                        )
                }
            val transactions =
                mock<TransactionReadRepository> {
                    everySuspend { getTransactionsByIds(any()) } returns mapOf(salary.id to salary, bonus.id to bonus)
                }
            assertEquals(listOf(salary, bonus), breakdownItems(relationships, transactions, gross))
        }

    private fun record(source: Source) = SourceRecord(1L, EntityType.TRANSFER, 11L, 1L, source, 1L, null, null, now)

    private suspend fun loadEdit(itemSource: Source): BreakdownEdit? {
        val relationships =
            mock<RelationshipReadRepository> {
                every { getByTransaction(gross) } returns
                    flowOf(listOf(link(1, WellKnownIds.BREAKDOWN_RELATIONSHIP_TYPE_ID, salary.id, gross)))
            }
        val transactions =
            mock<TransactionReadRepository> {
                every { getTransactionById(gross.id) } returns flowOf(item(10L, "Gross pay", 100_000))
                everySuspend { getTransactionsByIds(any()) } returns mapOf(salary.id to salary)
            }
        val sources =
            mock<TransferSourceReadRepository> {
                everySuspend { getSourcesForTransaction(salary.id) } returns listOf(record(itemSource))
            }
        return loadBreakdownEdit(relationships, transactions, sources, gross)
    }

    @Test
    fun aBreakdownIsImportedWhenAnItemCameFromAnImport() =
        runTest {
            assertEquals(true, loadEdit(Source.SampleGenerator)?.imported)
            assertEquals(false, loadEdit(Source.Manual)?.imported)
            assertEquals(listOf(salary), loadEdit(Source.Manual)?.items)
        }

    @Test
    fun theBreakdownPillOpensTheItemsUnderTheRow() {
        runMoneyManagerComposeUiTest {
            val row =
                AccountRow(
                    transactionId = gross,
                    timestamp = now,
                    description = "Gross pay",
                    accountId = payroll.id,
                    transactionAmount = Money(100_000, gbp),
                    runningBalance = Money(100_000, gbp),
                    sourceAccountId = employer.id,
                    targetAccountId = payroll.id,
                    kind = TransactionKind.TRANSFER,
                    breakdownCount = 2,
                    breakdownFirstItemId = salary.id,
                )
            val jumpedTo = mutableListOf<TransferId>()
            setContent {
                ProvideSchemaAwareScope {
                    AccountTransactionCard(
                        runningBalance = row,
                        accounts = listOf(employer, payroll),
                        screenSizeClass = ScreenSizeClass.Expanded,
                        onFeeLinkClick = { jumpedTo += it },
                        loadBreakdown = { listOf(salary, bonus, sacrifice) },
                    )
                }
            }

            onNodeWithText("Breakdown (2) ▾").performClick()
            waitUntilAtLeastOneExists(hasText("Salary"))
            onNodeWithText("Bonus").assertExists()
            // A sacrifice is paid into the pension, not the payroll, so it takes from the gross pay.
            onNodeWithText("Salary Sacrifice").assertExists()
            onNodeWithText("-£50.00", substring = true).assertExists()
            onNodeWithText("Salary").performClick()
            assertEquals(listOf(salary.id), jumpedTo)

            onNodeWithText("Breakdown (2) ▴").performClick()
            waitUntilDoesNotExist(hasText("Salary"))
            waitForIdle()
            onNodeWithTag("breakdown-items").assertDoesNotExist()
        }
    }

    @Test
    fun theDialogTotalsTheItemsAndAddsTheRemainder() {
        runMoneyManagerComposeUiTest {
            val whole = item(20L, "Groceries", 5_000)
            var saved: List<BreakdownItemInput>? = null
            setContent {
                BreakdownDialog(whole = whole, existing = emptyList(), onDismiss = {}, onSave = { saved = it })
            }

            onNodeWithTag("breakdown-item-label").performTextInput("Bread")
            onNodeWithTag("breakdown-item-amount").performTextInput("30.00")
            waitUntilAtLeastOneExists(hasTestTag("breakdown-mismatch"))
            onNodeWithTag("breakdown-add-remainder").performClick()
            waitUntilDoesNotExist(hasTestTag("breakdown-mismatch"))
            waitForIdle()
            onNodeWithTag("breakdown-save").performClick()
            waitUntil { saved != null }

            assertEquals(
                listOf(BreakdownItemInput("Bread", Money(3_000, gbp)), BreakdownItemInput("Other", Money(2_000, gbp))),
                saved,
            )
        }
    }
}
