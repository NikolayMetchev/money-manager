package com.moneymanager.database.csv

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.UkP60Strategies
import com.moneymanager.csvimporter.PdfRowAssembler
import com.moneymanager.csvimporter.bulkApplyCsv
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.P60Line
import com.moneymanager.domain.model.csv.PdfImportSource
import com.moneymanager.domain.model.csv.PdfTextLine
import com.moneymanager.importengineapi.createPdfImport
import com.moneymanager.test.database.DbTest
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration

/** End-to-end cover for the built-in UK P60 strategy: a P60's figures go through the real engine and are read back. */
class UkP60E2ETest : DbTest() {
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

    private val p60 =
        UkP60Strategies.ManualP60(
            employer = "ACME WIDGETS LIMITED",
            employeeNumber = "4711",
            taxYear = 2024,
            taxCode = "1257L",
            niLetter = "A",
            niBands = Triple(6396, 6000, 36000),
            pay = BigDecimal("50000.00"),
            tax = BigDecimal("7500.50"),
            employeeNi = BigDecimal("4000.25"),
            studentLoan = BigDecimal.ZERO,
            postgraduateLoan = BigDecimal.ZERO,
        )

    private suspend fun importP60(checksum: String) {
        val lines = UkP60Strategies.manualP60Lines(p60).mapIndexed { index, text -> PdfTextLine(1, index + 1, text) }
        val staged = PdfRowAssembler.rawLines(lines)
        val id =
            repositories.importEngine.createPdfImport(
                fileName = "2024-25 P60.pdf",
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
        assertEquals(1, result.filesImported, "P60 import: $result")
    }

    @Test
    fun `a P60 books its figures, excluded from balances, and they read back`() =
        runDbTest {
            importP60("p60")

            val figures = repositories.transactionRepository.getP60Transfers().first()
            assertEquals(setOf(P60Line.PAY, P60Line.TAX, P60Line.NATIONAL_INSURANCE), figures.mapNotNull { it.line }.toSet())
            assertEquals(setOf("ACME WIDGETS LIMITED #4711"), figures.map { it.employment }.toSet())
            assertEquals(setOf(2024), figures.mapNotNull { it.taxYear }.toSet())
            assertEquals("1257L", figures.first().taxCode)
            assertEquals("6396/6000/36000", figures.first().niBands)
            assertEquals(
                "7500.5",
                figures
                    .single { it.line == P60Line.TAX }
                    .amount
                    .toDisplayValue()
                    .toString()
                    .trimEnd('0'),
            )

            // Every figure is excluded, so none of it moves a balance.
            val balances = repositories.accountRepository.getAllAccounts().first()
            assertTrue(balances.any { it.name == "Payroll: ACME WIDGETS LIMITED #4711" })
            val payroll = balances.single { it.name == "Payroll: ACME WIDGETS LIMITED #4711" }
            val rows =
                repositories.transactionRepository
                    .getRunningBalanceByAccountPaginated(payroll.id, pageSize = 50, pagingInfo = null)
                    .items
            assertTrue(rows.all { it.runningBalance.isZero() }, "P60 figures are counted: $rows")
        }

    @Test
    fun `importing the same P60 again as another file keeps one set of figures`() =
        runDbTest {
            importP60("p60")
            importP60("p60-again")
            assertEquals(
                3,
                repositories.transactionRepository
                    .getP60Transfers()
                    .first()
                    .size,
            )
        }
}
