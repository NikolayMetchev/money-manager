package com.moneymanager.ui.screens.csvstrategy.editor

import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.csvstrategy.AccountFromRulesMapping
import com.moneymanager.domain.model.csvstrategy.AmountMode
import com.moneymanager.domain.model.csvstrategy.AmountParsingMapping
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.CsvStrategyConfig
import com.moneymanager.domain.model.csvstrategy.DateTimeParsingMapping
import com.moneymanager.domain.model.csvstrategy.DirectColumnMapping
import com.moneymanager.domain.model.csvstrategy.FILE_NAME_COLUMN
import com.moneymanager.domain.model.csvstrategy.FieldMapping
import com.moneymanager.domain.model.csvstrategy.HardCodedAccountMapping
import com.moneymanager.domain.model.csvstrategy.HardCodedTimezoneMapping
import com.moneymanager.domain.model.csvstrategy.LegAssembly
import com.moneymanager.domain.model.csvstrategy.LegGroupRule
import com.moneymanager.domain.model.csvstrategy.TimezoneLookupMapping
import com.moneymanager.domain.model.csvstrategy.TransferField
import com.moneymanager.domain.model.rules.AccountNaming
import com.moneymanager.domain.model.rules.AccountSide
import com.moneymanager.domain.model.rules.StrategyRule
import com.moneymanager.domain.model.rules.ValueExpr
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlin.uuid.Uuid

/**
 * Verifies the editor state holder seeds itself from a strategy, dropping references to columns the
 * uploaded CSV no longer has.
 */
class CsvStrategyEditorStateTest {
    private val payeeRule = StrategyRule.accounts(AccountSide.TARGET, listOf(AccountNaming(value = ValueExpr(listOf("Payee")))))

    @Test
    fun `saving preserves the selected timezone column`() {
        val state =
            CsvStrategyEditorState(strategy = null, availableColumnNames = setOf("Date", "Description", "Amount", "Currency", "Zone"))
        state.dateColumnName = "Date"
        state.name = "Timezone lookup"
        state.amountColumnName = "Amount"
        state.identificationColumns = setOf("Date", "Zone")
        state.descriptionColumnName = "Description"
        state.currencyMode = CurrencyMode.FROM_COLUMN
        state.currencyColumnName = "Currency"
        state.timezoneMode = TimezoneMode.FROM_COLUMN
        state.timezoneColumnName = "Zone"
        val now = Instant.fromEpochMilliseconds(0)
        val strategy = buildStrategyFromEditorState(state, CsvImportStrategyId(Uuid.random()), now, now)

        assertEquals(
            TimezoneLookupMapping(TransferField.TIMEZONE, "Zone", emptyMap()),
            strategy.config.fieldMappings[TransferField.TIMEZONE],
        )
    }

    @Test
    fun `state holder seeds itself from a strategy and drops missing columns`() {
        val now = Instant.fromEpochMilliseconds(1_000)
        val strategy =
            CsvImportStrategy(
                id = CsvImportStrategyId(Uuid.random()),
                name = "Simple",
                config =
                    CsvStrategyConfig(
                        identificationColumns = setOf("Date", "Payee"),
                        fieldMappings =
                            mapOf(
                                TransferField.TARGET_ACCOUNT to
                                    AccountFromRulesMapping(TransferField.TARGET_ACCOUNT),
                                TransferField.TIMESTAMP to
                                    DateTimeParsingMapping(
                                        fieldType = TransferField.TIMESTAMP,
                                        dateColumnName = "Date",
                                        dateFormat = "yyyy-MM-dd",
                                    ),
                                TransferField.DESCRIPTION to
                                    DirectColumnMapping(fieldType = TransferField.DESCRIPTION, value = ValueExpr(listOf("Memo"))),
                                TransferField.AMOUNT to
                                    AmountParsingMapping(
                                        fieldType = TransferField.AMOUNT,
                                        mode = AmountMode.SINGLE_COLUMN,
                                        amountColumnName = "Amount",
                                    ),
                                TransferField.TIMEZONE to
                                    HardCodedTimezoneMapping(TransferField.TIMEZONE, "Europe/London"),
                            ),
                        rules = listOf(payeeRule),
                    ),
                createdAt = now,
                updatedAt = now,
            )
        // "Memo" is absent, so the description mapping's column reference must not survive the load.
        val columns = setOf("Date", "Payee", "Amount")

        val state = CsvStrategyEditorState(strategy, columns)

        assertEquals("Simple", state.name)
        assertEquals(setOf("Date", "Payee"), state.identificationColumns)
        assertEquals(listOf(payeeRule), state.rules)
        assertEquals("Date", state.dateColumnName)
        assertEquals("yyyy-MM-dd", state.dateFormat)
        assertEquals("Amount", state.amountColumnName)
        assertEquals("Europe/London", state.selectedTimezone)
        assertNull(state.descriptionColumnName)
    }

    @Test
    fun `the rules must name the target account and be complete before saving`() {
        val state = CsvStrategyEditorState(strategy = null, availableColumnNames = setOf("Amount", "Payee"))

        state.rules = emptyList()
        assertTrue(state.rulesHaveError, "no rule names the target account")
        assertFalse(state.isValid)

        state.rules = listOf(StrategyRule.accounts(AccountSide.TARGET, listOf(AccountNaming(value = ValueExpr(listOf(""))))))
        assertTrue(state.rulesHaveError, "a naming with no column is incomplete")

        state.rules = listOf(payeeRule)
        assertFalse(state.rulesHaveError)
    }

    @Test
    fun `leg groups must have distinct names`() {
        val state = CsvStrategyEditorState(strategy = null, availableColumnNames = setOf("Amount", "Payee"))
        val group = LegGroupRule(name = "Trades", assembly = LegAssembly.Trade())

        state.legGroups = listOf(group, group.copy(name = "Dust"))
        assertFalse(state.tabHasError(EditorTab.ADVANCED))

        state.legGroups = listOf(group, group.copy(name = " Trades "))
        assertTrue(state.tabHasError(EditorTab.ADVANCED), "a rule's leg could not tell the two groups apart")
    }

    @Test
    fun `create-mode defaults identification columns to all columns`() {
        val columns = setOf("A", "B", "C")
        val state = CsvStrategyEditorState(strategy = null, availableColumnNames = columns)
        assertEquals(columns, state.identificationColumns)
    }

    @Test
    fun `a new strategy matches the file it was made from although rules can read the file name`() {
        val headers = setOf("Date", "Description", "Amount")
        val state = CsvStrategyEditorState(strategy = null, availableColumnNames = headers + FILE_NAME_COLUMN)
        state.name = "New"
        state.dateColumnName = "Date"
        state.descriptionColumnName = "Description"
        state.amountColumnName = "Amount"
        state.currencyMode = CurrencyMode.FROM_COLUMN
        state.currencyColumnName = "Description"
        val now = Instant.fromEpochMilliseconds(0)

        val strategy = buildStrategyFromEditorState(state, CsvImportStrategyId(Uuid.random()), now, now)

        assertEquals(headers, strategy.config.identificationColumns)
        assertTrue(strategy.matchesColumns(headers))
    }

    @Test
    fun `editing drops a file name saved as an identification column`() {
        val now = Instant.fromEpochMilliseconds(0)
        val strategy =
            CsvImportStrategy(
                id = CsvImportStrategyId(Uuid.random()),
                name = "Bank",
                config =
                    CsvStrategyConfig(
                        identificationColumns = setOf("Date", FILE_NAME_COLUMN),
                        fieldMappings = emptyMap(),
                    ),
                createdAt = now,
                updatedAt = now,
            )

        val state = CsvStrategyEditorState(strategy, availableColumnNames = setOf("Date", FILE_NAME_COLUMN))

        assertEquals(setOf("Date"), state.identificationColumns)
    }

    @Test
    fun `a strategy naming its source account can not be saved without one`() {
        val now = Instant.fromEpochMilliseconds(1_000)

        fun strategy(source: FieldMapping?) =
            CsvImportStrategy(
                id = CsvImportStrategyId(Uuid.random()),
                name = "Bank",
                config =
                    CsvStrategyConfig(
                        identificationColumns = setOf("Date"),
                        fieldMappings = listOfNotNull(source).associateBy { it.fieldType },
                    ),
                createdAt = now,
                updatedAt = now,
            )

        val named = CsvStrategyEditorState(strategy(HardCodedAccountMapping(TransferField.SOURCE_ACCOUNT, AccountId(7))), setOf("Date"))
        assertFalse(named.tabHasError(EditorTab.ACCOUNTS))
        named.selectedAccountId = null
        assertTrue(named.tabHasError(EditorTab.ACCOUNTS), "files imported with it re-import with its account")

        val chosenEachImport = CsvStrategyEditorState(strategy(null), setOf("Date"))
        assertFalse(chosenEachImport.sourceAccountRequired)
        assertFalse(chosenEachImport.tabHasError(EditorTab.ACCOUNTS))
    }
}
