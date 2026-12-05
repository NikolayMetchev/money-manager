package com.moneymanager.database.csv

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.builtin.UkPayslipStrategies
import com.moneymanager.csvimporter.PdfRowAssembler
import com.moneymanager.csvimporter.applyStagedCsv
import com.moneymanager.csvimporter.bulkApplyCsv
import com.moneymanager.csvimporter.executeCsvUnimport
import com.moneymanager.csvimporter.planCsvUnimport
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.model.csv.PdfImportSource
import com.moneymanager.domain.model.csv.PdfTextLine
import com.moneymanager.domain.model.csvstrategy.AccountFromRulesMapping
import com.moneymanager.domain.model.csvstrategy.AmountMode
import com.moneymanager.domain.model.csvstrategy.AmountParsingMapping
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.CsvStrategyConfig
import com.moneymanager.domain.model.csvstrategy.CurrencyLookupMapping
import com.moneymanager.domain.model.csvstrategy.DateTimeParsingMapping
import com.moneymanager.domain.model.csvstrategy.DirectColumnMapping
import com.moneymanager.domain.model.csvstrategy.HardCodedAccountMapping
import com.moneymanager.domain.model.csvstrategy.HardCodedTimezoneMapping
import com.moneymanager.domain.model.csvstrategy.PdfLineConfig
import com.moneymanager.domain.model.csvstrategy.TransferField
import com.moneymanager.domain.model.rules.AccountNaming
import com.moneymanager.domain.model.rules.AccountSide
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.ConditionOp
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.model.rules.SettlementWindow
import com.moneymanager.domain.model.rules.StrategyRule
import com.moneymanager.domain.model.rules.ValueExpr
import com.moneymanager.importengineapi.CsvImportMutation
import com.moneymanager.importengineapi.applyCsvImportMutations
import com.moneymanager.importengineapi.createPdfImport
import com.moneymanager.test.database.DbTest
import com.moneymanager.test.database.createAccount
import com.moneymanager.test.database.reimportFile
import com.moneymanager.test.database.reimports
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.uuid.Uuid

/**
 * End-to-end cover for the built-in UK Payslips strategy: a payslip's lines go through the real engine, beside the
 * bank's own record of the salary it paid.
 */
class UkPayslipE2ETest : DbTest() {
    override val installBuiltInStrategies: Boolean = true

    private val now = Clock.System.now()

    private val maintenance =
        object : Maintenance {
            override suspend fun reindex(): Duration = Duration.ZERO

            override suspend fun vacuum(): Duration = Duration.ZERO

            override suspend fun analyze(): Duration = Duration.ZERO

            override suspend fun refreshMaterializedViews(): Duration = Duration.ZERO

            override suspend fun fullRefreshMaterializedViews(): Duration = Duration.ZERO
        }

    private val payslip =
        listOf(
            "PRIVATE & CONFIDENTIAL",
            "4711                                        Ms Jane DOE                       Pay Day   28/06/2024",
            "ACME WIDGETS LIMITED            Tax Week 12             ACME WIDGETS LIMITED",
            "Earnings                    Units          Rate      Amount      Deductions                   Amount",
            "Salary                                       52,000.0000         1,000.00   Tax (Code 1257L W1)                       150.00",
            "Salary Exchange - Royal London                                    -50.00   NI (Category A)                             60.00",
            "Total                                  Earnings          950.00     Total      Deductions         210.00",
            "Running Totals                                               Amount Paid",
            "Tax Year to Date                                    Accumulations             Earnings                   11,400.00",
            "Net Pay                     740.00",
            "Amount Paid                 740.00",
            "Amount Paid          740.00",
        )

    private suspend fun importPayslip(
        text: List<String> = payslip,
        checksum: String = "payslip",
    ): CsvImportId {
        val lines = text.mapIndexed { index, text -> PdfTextLine(1, index + 1, text) }
        val staged = PdfRowAssembler.rawLines(lines)
        val id =
            repositories.importEngine.createPdfImport(
                fileName = "2024-06-28.pdf",
                headers = staged.headers,
                rows = staged.rows,
                fileChecksum = checksum,
                fileLastModified = now,
                pdf = PdfImportSource(ByteArray(0), lines),
            )
        val result =
            bulkApplyCsv(
                imports = listOf(repositories.csvImportRepository.getImport(id).first()!!),
                sourceAccountOverride = null,
                strategies = repositories.csvImportStrategyRepository.getAllStrategies().first(),
                currencies = repositories.currencyRepository.getAllCurrencies().first(),
                accountMappingRepository = repositories.accountMappingRepository,
                accountRepository = repositories.accountRepository,
                csvImportRepository = repositories.csvImportRepository,
                maintenance = maintenance,
                importEngine = repositories.importEngine,
                onProgress = { },
                cryptoRepository = repositories.cryptoRepository,
                tradeRepository = repositories.tradeRepository,
            )
        assertEquals(1, result.filesImported, "payslip import: $result")
        return id
    }

    /** The bank's statement of the salary arriving: it names the employer, as a bank does, and not the payroll. */
    private suspend fun importBankStatement(bank: AccountId) {
        val headers = listOf("Date", "Amount", "Currency", "Description")
        val statement =
            CsvImportStrategy(
                id = CsvImportStrategyId(Uuid.random()),
                name = "Bank statement",
                config =
                    CsvStrategyConfig(
                        identificationColumns = headers.toSet(),
                        crossSourceReconcileWindow = SettlementWindow.Elapsed(BANK_RECONCILE_WINDOW_SECONDS),
                        fieldMappings =
                            mapOf(
                                TransferField.TIMESTAMP to
                                    DateTimeParsingMapping(TransferField.TIMESTAMP, dateColumnName = "Date", dateFormat = "yyyy-MM-dd"),
                                TransferField.SOURCE_ACCOUNT to HardCodedAccountMapping(TransferField.SOURCE_ACCOUNT, bank),
                                TransferField.TARGET_ACCOUNT to
                                    AccountFromRulesMapping(TransferField.TARGET_ACCOUNT),
                                TransferField.DESCRIPTION to
                                    DirectColumnMapping(TransferField.DESCRIPTION, value = ValueExpr(listOf("Description"))),
                                TransferField.AMOUNT to
                                    AmountParsingMapping(TransferField.AMOUNT, AmountMode.SINGLE_COLUMN, amountColumnName = "Amount"),
                                TransferField.CURRENCY to
                                    CurrencyLookupMapping(TransferField.CURRENCY, value = ValueExpr(listOf("Currency"))),
                                TransferField.TIMEZONE to HardCodedTimezoneMapping(TransferField.TIMEZONE, "UTC"),
                            ),
                        rules =
                            listOf(
                                StrategyRule(
                                    conditions = listOf(Condition("Amount", ConditionOp.POSITIVE)),
                                    actions = listOf(RuleAction.SetDirection(incoming = true)),
                                ),
                                StrategyRule.accounts(AccountSide.TARGET, listOf(AccountNaming(ValueExpr.of("Description"))), emptyList()),
                            ),
                    ),
                createdAt = now,
                updatedAt = now,
            )
        repositories.csvImportStrategyRepository.createStrategy(statement, Source.Manual)
        val id =
            repositories.csvImportRepository.createImport(
                fileName = "bank.csv",
                headers = headers,
                rows = listOf(listOf("2024-06-28", "740.00", "GBP", "ACME WIDGETS LIMITED")),
                fileChecksum = "bank",
                fileLastModified = now,
            )
        applyStagedCsv(
            csvImport = repositories.csvImportRepository.getImport(id).first()!!,
            strategy = statement,
            sourceAccountOverride = null,
            currencies = repositories.currencyRepository.getAllCurrencies().first(),
            accountMappingRepository = repositories.accountMappingRepository,
            accountRepository = repositories.accountRepository,
            csvImportRepository = repositories.csvImportRepository,
            maintenance = maintenance,
            importEngine = repositories.importEngine,
            refreshViews = false,
            cryptoRepository = repositories.cryptoRepository,
        )
    }

    private suspend fun accounts(): List<Account> = repositories.accountRepository.getAllAccounts().first()

    private suspend fun bank(): AccountId =
        repositories.accountRepository.createAccount(Account(id = AccountId(0), name = "Monzo", openingDate = now))

    /** Every non-zero GBP balance, by account name, as text. */
    private suspend fun balances(): Map<String, String> {
        repositories.maintenanceService.refreshMaterializedViews()
        val names = accounts().associate { it.id to it.name }
        return repositories.transactionRepository
            .getAccountBalances()
            .first()
            .filter { it.balance.amount != BigInteger.ZERO }
            .associate { names.getValue(it.accountId) to it.balance.toDisplayValue().toString() }
    }

    private suspend fun transfers(): List<Transfer> =
        accounts()
            .flatMap { repositories.transactionRepository.getTransactionsByAccount(it.id).first() }
            .distinctBy { it.id }

    // The payroll nets to zero and the salary arrives in the bank from it; the earnings lines count nothing.
    private val expectedBalances =
        mapOf(
            "Monzo" to "740",
            "ACME WIDGETS LIMITED" to "-1000",
            "HMRC" to "210",
            "Royal London Pension" to "50",
        )

    @Test
    fun `a payslip after the bank statement pays the salary out of its payroll`() =
        runDbTest {
            val bank = bank()
            importBankStatement(bank)
            importPayslip()

            assertEquals(expectedBalances, balances())
            val salary = transfers().single { it.targetAccountId == bank }
            assertEquals("Payroll: ACME WIDGETS LIMITED #4711", accounts().single { it.id == salary.sourceAccountId }.name)

            val payslip = repositories.transactionRepository.getPayslipTransfers().first()
            assertEquals(6, payslip.size)
            assertEquals(setOf("ACME WIDGETS LIMITED #4711"), payslip.map { it.employment }.toSet())
            val net = payslip.single { it.line == PayslipLine.NET }
            assertEquals(salary.id, net.transferId)
            assertEquals(2, net.observationCount, "the payslip and the bank both observe the net pay")
            assertEquals(1, payslip.count { it.excluded }, "the salary; the salary sacrifice is paid into the pension")
            assertEquals(setOf("Week 12"), payslip.map { it.period }.toSet())
        }

    @Test
    fun `a payslip before the bank statement reaches the same result`() =
        runDbTest {
            val bank = bank()
            importPayslip()
            importBankStatement(bank)

            assertEquals(expectedBalances, balances())
        }

    @Test
    fun `each earnings line is a breakdown of the gross pay`() =
        runDbTest {
            importPayslip()

            val all = transfers()
            val gross = all.single { it.description == "Gross pay" }
            val links =
                repositories.relationshipRepository
                    .getByTransactions(all.map { it.id })
                    .filter { it.relationshipType.name == WellKnownIds.BREAKDOWN_RELATIONSHIP_TYPE_NAME }
            assertEquals(
                setOf(all.single { it.description == "Salary" }.id, all.single { it.description.startsWith("Salary Exchange") }.id)
                    .map { it to gross.id }
                    .toSet(),
                links.map { assertNotNull(it.transferPair) }.toSet(),
            )

            // The payroll's transactions list shows the gross pay's breakdown and each item's whole.
            repositories.maintenanceService.refreshMaterializedViews()
            val payroll = accounts().single { it.name == "Payroll: ACME WIDGETS LIMITED #4711" }.id
            val rows =
                repositories.transactionRepository
                    .getRunningBalanceByAccountPaginated(payroll, pageSize = 50, pagingInfo = null)
                    .items
                    .associateBy { it.transactionId }
            val grossRow = rows.getValue(gross.id)
            assertEquals(2, grossRow.breakdownCount)
            assertNotNull(grossRow.breakdownFirstItemId)
            assertEquals(gross.id, rows.getValue(all.single { it.description == "Salary" }.id).breakdownWholeId)
        }

    @Test
    fun `a payslip filled in by hand books as its PDF would`() =
        runDbTest {
            val bank = bank()
            importBankStatement(bank)
            importPayslip(
                UkPayslipStrategies.manualPayslipLines(
                    UkPayslipStrategies.ManualPayslip(
                        employer = "ACME WIDGETS LIMITED",
                        employeeNumber = "4711",
                        payDate = LocalDate(2024, 6, 28),
                        periodKind = "Week",
                        periodNumber = 12,
                        earnings =
                            listOf(
                                UkPayslipStrategies.ManualItem("Salary", BigDecimal("1000.00")),
                                UkPayslipStrategies.ManualItem("Salary Exchange - Royal London", BigDecimal("-50.00")),
                            ),
                        deductions =
                            listOf(
                                UkPayslipStrategies.ManualItem("Tax (Code 1257L W1)", BigDecimal("150.00")),
                                UkPayslipStrategies.ManualItem("NI (Category A)", BigDecimal("60.00")),
                            ),
                    ),
                ),
            )

            assertEquals(expectedBalances, balances())
            val payslip = repositories.transactionRepository.getPayslipTransfers().first()
            assertEquals(6, payslip.size)
            assertEquals(2, payslip.single { it.line == PayslipLine.NET }.observationCount)
        }

    @Test
    fun `an imported payslip is replaced by its edit and the bank's salary pairs with the edit`() =
        runDbTest {
            val bank = bank()
            importBankStatement(bank)
            val original = importPayslip()

            // What editing does: unimport the payslip's file, then import the edited payslip.
            executeCsvUnimport(
                planCsvUnimport(original, repositories.csvImportRepository),
                repositories.accountRepository,
                repositories.tradeRepository,
                maintenance,
                repositories.importEngine,
            )
            importPayslip(payslip.map { it.replace("150.00", "140.00").replace("  60.00", "  70.00") }, checksum = "edited")

            assertEquals(expectedBalances, balances())
            val lines = repositories.transactionRepository.getPayslipTransfers().first()
            assertEquals(6, lines.size, "only the edit's lines: $lines")
            assertEquals(
                setOf("140", "70"),
                lines.filter { it.line == PayslipLine.DEDUCTION }.map { it.amount.toDisplayValue().toString() }.toSet(),
            )
            val net = lines.single { it.line == PayslipLine.NET }
            assertEquals(transfers().single { it.targetAccountId == bank }.id, net.transferId)
            assertEquals(2, net.observationCount, "the edit and the bank both observe the net pay")
        }

    @Test
    fun `re-importing a payslip staged before the employer rule reads its employer contribution`() =
        runDbTest {
            val withContribution = payslip + "ER-Royal London Employer          50.00"
            val id = importPayslip(withContribution)
            assertEquals(
                1,
                repositories.transactionRepository
                    .getPayslipTransfers()
                    .first()
                    .count { it.line == PayslipLine.EMPLOYER_CONTRIBUTION },
                "first import",
            )
            // What a payslip imported before the line rule existed holds: rows assembled without it, under another hash.
            val strategy =
                repositories.csvImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "UK Payslips" }
            val oldRules =
                checkNotNull(strategy.config.pdfLines).let {
                    PdfLineConfig(it.rules.filterNot { rule -> rule.name == "Employer contribution" })
                }
            val lines = withContribution.mapIndexed { index, text -> PdfTextLine(1, index + 1, text) }
            val old = PdfRowAssembler(oldRules).assemble(lines)
            repositories.importEngine.applyCsvImportMutations(
                listOf(CsvImportMutation.Restage(id, old.headers, old.rows, pdfRulesHash = "stale")),
            )

            repositories.reimports(maintenance).reimportFile(id)

            val contribution =
                repositories.transactionRepository
                    .getPayslipTransfers()
                    .first()
                    .single { it.line == PayslipLine.EMPLOYER_CONTRIBUTION }
            assertEquals("Royal London Pension", contribution.targetAccountName)
            assertEquals("ACME WIDGETS LIMITED", contribution.sourceAccountName)
        }

    @Test
    fun `re-importing a payslip keeps the bank record merged into its net pay`() =
        runDbTest {
            importBankStatement(bank())
            val id = importPayslip(payslip + "ER-Royal London Employer          50.00")
            assertEquals(
                2,
                repositories.transactionRepository
                    .getPayslipTransfers()
                    .first()
                    .single { it.line == PayslipLine.NET }
                    .observationCount,
                "before",
            )

            repositories.reimports(maintenance).reimportFile(id, force = true)

            assertEquals(
                2,
                repositories.transactionRepository
                    .getPayslipTransfers()
                    .first()
                    .single { it.line == PayslipLine.NET }
                    .observationCount,
                "after",
            )
        }

    @Test
    fun `re-importing a payslip without an employer contribution keeps the bank record merged`() =
        runDbTest {
            importBankStatement(bank())
            val id = importPayslip()

            repositories.reimports(maintenance).reimportFile(id, force = true)

            assertEquals(
                2,
                repositories.transactionRepository
                    .getPayslipTransfers()
                    .first()
                    .single { it.line == PayslipLine.NET }
                    .observationCount,
                "after",
            )
        }

    private companion object {
        const val BANK_RECONCILE_WINDOW_SECONDS = 172_800L
    }
}
