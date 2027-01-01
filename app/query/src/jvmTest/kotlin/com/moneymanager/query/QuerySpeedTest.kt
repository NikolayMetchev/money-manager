package com.moneymanager.query

import app.cash.sqldelight.Query
import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.repository.repositories
import com.moneymanager.database.sql.schema.MoneyManagerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.PeriodLength
import com.moneymanager.importer.explainTransaction
import com.moneymanager.importer.suggestions
import com.moneymanager.test.database.insertTestChange
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

/**
 * How long each page may take on a ledger of [TRANSACTIONS] transactions, all of them in one account, each with its record,
 * two lines and a row of a file (docs/v2/design/ui/README.md, "How fast"). Several times what a CI machine takes, so that
 * only a query that got much slower fails.
 */
private object Limits {
    /** A part of a list, or one thing's page. */
    val PART = 1.seconds

    /** A part of one account's list: the balance after each row adds up every older amount of the account. */
    val ACCOUNT_PART = 3.seconds

    /** A page that adds up or lists everything. */
    val EVERYTHING = 10.seconds

    /** All pay (ui/pay.md, "Queries"). */
    val PAY = 3.seconds
}

private const val TRANSACTIONS = 100_000
private const val PER_FILE = 1_000
private const val PAYEES = 200
private const val DAYS = 1_000

/** The events of a comparison, such as a big export of Koinly. */
private const val COMPARED = 60_000
private const val COMPARISON = "Koinly"

/** One question for each so many transactions, which is far more than a real ledger asks. */
private const val PER_SUGGESTION = 20

/** A payslip for each so many transactions: two thousand of them, more than anybody has. */
private const val PER_PAYSLIP = 50

/** Tables that grow with the number of transactions: a page that lists a part must not read one of them from end to end. */
private val LARGE =
    listOf("leg", "leg_account", "ledger_transaction", "transaction_record", "record_line", "record_line_match", "sheet_cell")

/** A plan step that reads a table from end to end, not along an index. */
private fun String.readsAllOf(table: String): Boolean = this == "SCAN $table" || (startsWith("SCAN $table ") && "INDEX" !in this)

/** Keeps the text of every query that runs, to ask SQLite how it would run it. */
private class Recording(
    private val driver: SqlDriver,
) : SqlDriver by driver {
    val statements = mutableMapOf<Pair<String, Int>, Int>()

    fun countQueries(fragment: String): Int =
        statements.entries.sumOf { [statement, count] -> if (fragment in statement.first) count else 0 }

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        val statement = sql to parameters
        statements[statement] = statements.getOrElse(statement) { 0 } + 1
        return driver.executeQuery(identifier, sql, mapper, parameters, binders)
    }

    override fun addListener(
        vararg queryKeys: String,
        listener: Query.Listener,
    ) = driver.addListener(*queryKeys, listener = listener)

    fun plan(
        sql: String,
        parameters: Int,
    ): List<String> =
        driver
            .executeQuery(null, "EXPLAIN QUERY PLAN $sql", { cursor ->
                val steps = mutableListOf<String>()
                while (cursor.next().value) steps += cursor.getString(3).orEmpty()
                QueryResult.Value(steps)
            }, parameters)
            .value
}

class QuerySpeedTest {
    @Test
    fun `to do batches record matches on first and repeat visits`() =
        runTest {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { jdbc ->
                MoneyManagerDatabase.Schema.create(jdbc).await()
                val driver = Recording(jdbc)
                val database = LedgerDatabase(driver)
                val fixture = LedgerFixture(database)
                val date = "2026-01-01"
                val unidentified = Entry(Account(0, UNIDENTIFIED_ACCOUNT), fixture.asset("GBP"), "1")
                val unresolved = fixture.transaction(date, unidentified)
                val linked = fixture.account(UNIDENTIFIED_ACCOUNT)
                val resolved = fixture.transaction(date, unidentified.copy(account = linked))
                val writes = database.write.ledgerQueries
                val reads = database.read.ledgerQueries
                writes.insertSource("${date}T00:00:00Z")
                val source = reads.lastId().awaitAsOne()
                writes.insertFile(source, "gaps.csv", "gaps")
                val records =
                    (0..1001).map { index ->
                        writes.insertRecord(source, date, "Payment $index")
                        val record = reads.lastId().awaitAsOne()
                        when (index) {
                            0 -> Unit
                            1 -> writes.matchRecord(record, resolved)
                            else -> writes.matchRecord(record, unresolved)
                        }
                        database.write.reconciliationQueries.insertGap(record, "Fee", "PART")
                        if (index == 2) database.write.reconciliationQueries.insertGap(record, "Tax", "PART")
                        record
                    }
                val toDo = ToDoQueries(database)
                val today = LocalDate.parse(date)
                repeat(2) { visit ->
                    driver.statements.clear()
                    val questions = toDo.questions(today)
                    assertEquals(records - records[1], questions.flatMap { it.records }.distinct().sorted())
                    assertEquals(listOf(records[2]), questions.single { (it.subject as QuestionSubject.Gap).name == "Tax" }.records)
                    assertEquals(6, driver.countQueries("SELECT transaction_record.id, transaction_record.source_id"))
                    assertEquals(if (visit == 0) 3 else 0, driver.countQueries("SELECT transaction_record_match.record_id"))
                    assertEquals(0, driver.countQueries("SELECT transaction_id FROM transaction_record_match WHERE record_id ="))
                    assertEquals(0, driver.countQueries("SELECT leg.id, leg.account, leg.asset, leg.amount, leg.event_date"))
                }
                assertEquals(listOf(null, resolved, unresolved), toDo.records(records.take(3)).map { it.transaction })
            }
        }

    @Test
    fun `every page answers in time on a large ledger`() =
        runTest(timeout = 10.minutes) {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { jdbc ->
                MoneyManagerDatabase.Schema.create(jdbc).await()
                val driver = Recording(jdbc)
                val database = LedgerDatabase(driver)
                val ledger = fill(database)
                driver.statements.clear()
                pages(database, ledger, driver)
                everything(database, driver)
                supportingReads(database, ledger)
            }
        }

    private suspend fun <T> timed(
        name: String,
        limit: Duration,
        query: suspend () -> T,
    ): T {
        val [value, time] = measureTimedValue { query() }
        println("$name: $time of $limit")
        assertTrue(time < limit, "$name took $time, and may take $limit")
        return value
    }

    /** The lists that are read in parts, and one transaction: none may read a large table from end to end. */
    private suspend fun pages(
        database: LedgerDatabase,
        ledger: Filled,
        driver: Recording,
    ) {
        val transactions = TransactionQueries(database)
        val account = TransactionFilter(ledger.account.key)
        val middle = TRANSACTIONS / 2L
        timed("transactions, newest", Limits.PART) { transactions.page(limit = 100) }
        val at = timed("transactions, at one", Limits.PART) { transactions.page(limit = 100, anchor = PageAnchor.At(middle)) }
        timed("transactions, older", Limits.PART) { transactions.page(limit = 100, anchor = PageAnchor.Older(at.older!!)) }
        timed("transactions, newer", Limits.PART) { transactions.page(limit = 100, anchor = PageAnchor.Newer(at.newer!!)) }
        timed("transactions, one month of one asset", Limits.PART) {
            val month = TransactionFilter(from = LocalDate(2025, 3, 1), to = LocalDate(2025, 3, 31), asset = ledger.pound.key)
            transactions.page(month, 100)
        }
        val newest = timed("account, newest", Limits.ACCOUNT_PART) { transactions.page(account, 100) }
        timed("account, at one", Limits.ACCOUNT_PART) { transactions.page(account, 100, PageAnchor.At(middle)) }
        timed("account, older", Limits.ACCOUNT_PART) { transactions.page(account, 100, PageAnchor.Older(newest.older!!)) }
        timed("account of a payee", Limits.PART) { transactions.page(TransactionFilter(ledger.payee.key), 100) }
        assertEquals(100, newest.rows.size)
        // What the index alone can't answer stops after a while and says how far it got.
        val rare = TransactionFilter(text = "no such words")
        val looked = timed("transactions, words that none has", Limits.PART) { transactions.page(rare, 100) }
        val goOn = assertNotNull(looked.older)
        assertTrue(looked.rows.isEmpty())
        timed("transactions, going on looking", Limits.PART) { transactions.page(rare, 100, PageAnchor.Older(goOn)) }
        timed("transactions, what isnt counted", Limits.PART) { transactions.notCounted() }
        timed("transactions, choosing all of them", Limits.EVERYTHING) { transactions.ids() }
        timed("transactions, of an amount", Limits.PART) {
            transactions.page(TransactionFilter(atLeast = BigDecimal("1000000")), 100)
        }
        // An amount typed in the box is looked for in the amounts of what the words don't find.
        timed("transactions, an amount as words", Limits.PART) { transactions.page(TransactionFilter(text = "1000000.00"), 100) }
        timed("what a refund may refund", Limits.PART) { LikelyQueries(database).purchases(middle) }
        timed("what a payment may be joined with", Limits.PART) { LikelyQueries(database).matches(middle) }

        val details = DetailQueries(database)
        val detail = timed("one transaction", Limits.PART) { details.transaction(middle)!! }
        timed("why", Limits.PART) {
            details.evidence(
                detail.legs
                    .first()
                    .leg.id,
            )
        }
        timed("why, what it rests on", Limits.PART) { database.explainTransaction(detail.id)!! }
        val why = WhyQueries(database)
        timed("history of a transaction", Limits.PART) { why.history(detail.id) }
        val entity = (ledger.payee.key as AccountKey.Linked).id
        timed("history of a payee", Limits.PART) { why.entityHistory(entity) }
        val names = timed("about a payee", Limits.PART) { DetailQueries(database).entity(entity)!! }
        names.shownName.givers
            .firstOrNull()
            ?.let { giver -> timed("where a fact was read", Limits.PART) { why.factPlace(giver.fact) } }
        val sources = SourceQueries(database)
        val list = timed("sources", Limits.PART) { sources.list(100) }
        timed("sources, all of them", Limits.PART) { sources.listing() }
        for (source in list.filter { it.kind == SourceKind.FILE }.take(1)) {
            timed("rows of a source, filtered", Limits.PART) { sources.rowsShown(source.id, 200, RowFilter.PAYMENT, "a") }
        }
        timed("one source", Limits.PART) { sources.overview(list.first().id) }
        timed("rows of a source", Limits.PART) { sources.rows(list.first().id, 100) }
        timed("a row of a source", Limits.PART) { why.row(list.first().id, RowPosition(0, 0)) }
        timed("rows around one", Limits.PART) { why.around(list.first().id, RowPosition(0, 500), 50, 50) }
        timed("what became of a payment that is gone", Limits.PART) { why.gone(detail.id) }
        timed("the page of a PDF", Limits.PART) { PdfQueries(database).place(list.first().id, 0, 1, emptySet()) }
        val history = HistoryQueries(database)
        val changes = timed("changes", Limits.PART) { history.changes(100) }
        timed("one change", Limits.PART) { history.change(changes.first().id) }
        val past = ChangeQueries(database)
        timed("history, newest", Limits.PART) { past.before(ChangeFilter(), 100) }
        timed("history, only mine", Limits.PART) { past.before(ChangeFilter(mine = true), 100) }
        timed("history, of an account", Limits.PART) { past.before(ChangeFilter(entity = 1), 100) }
        timed("history, how many fit", Limits.PART) { past.matching(ChangeFilter(mine = true)) }
        timed("history, months", Limits.PART) { past.months() }
        timed("history, what a change made", Limits.PART) { past.made(changes.last().id, 100) }
        timed("history, its accounts", Limits.PART) { past.accounts(changes.last().id) }

        timed("questions about one transaction", Limits.PART) {
            ToDoQueries(database).aboutTransaction(detail.id, LocalDate(2030, 1, 1))
        }
        timed("payments with one person", Limits.PART) {
            database.read.queriesQueries
                .paymentsTouching(listOf((ledger.payee.key as AccountKey.Linked).id))
                .awaitAsList()
        }

        val scans =
            driver.statements.keys.flatMap { [sql, parameters] ->
                driver
                    .plan(sql, parameters)
                    .filter { step -> LARGE.any(step::readsAllOf) }
                    .map { "$it in $sql" }
            }
        assertEquals(emptyList(), scans)
    }

    private suspend fun everything(
        database: LedgerDatabase,
        driver: Recording,
    ) {
        timed("what is covered", Limits.EVERYTHING) { SourceQueries(database).coverage() }
        val accounts = timed("accounts", Limits.EVERYTHING) { database.repositories.accounts.snapshot() }
        assertEquals(PAYEES + 1, accounts.accounts.count { it.comparison == null })
        val spending = SpendingQueries(database)
        timed("spending, one month", Limits.EVERYTHING) { spending.period(LocalDate(2025, 3, 1), LocalDate(2025, 3, 31)) }
        timed("spending, one year", Limits.EVERYTHING) { spending.period(LocalDate(2025, 1, 1), LocalDate(2025, 12, 31)) }
        val months = (1..12).map { DateSpan(LocalDate(2025, it, 1), LocalDate(2025, it, 28)) }
        timed("spending, twelve months", Limits.EVERYTHING) { spending.periods(months) }
        val march = DateSpan(LocalDate(2025, 3, 1), LocalDate(2025, 3, 31))
        timed("who was paid without a category", Limits.EVERYTHING) { spending.paid(CategoryFilter.None, march) }
        timed("without a category, all time", Limits.EVERYTHING) { spending.uncategorised(null) }
        timed("what may be missing", Limits.EVERYTHING) { spending.gaps(march) }
        for (filter in listOf(TransactionFilter(), TransactionFilter(text = "Payee 7"))) {
            driver.statements.clear()
            val totals =
                timed("transaction totals for '${filter.text}'", Limits.EVERYTHING) {
                    TransactionQueries(database).totals(filter)
                }
            assertTrue(totals.count > IN_LIMIT)
            assertEquals(1, driver.countQueries("SELECT refund_id FROM resolved_refund"))
            assertEquals(0, driver.countQueries("SELECT refund_id FROM resolved_refund WHERE"))
        }
        val pay = PayQueries(database)
        val today = LocalDate(2028, 1, 1)
        val slips = timed("pay", Limits.PAY) { pay.overview(today) }
        val slip =
            slips.jobs
                .single()
                .years
                .first()
                .rows
                .filterIsInstance<PayRow.Payslip>()
                .first()
                .payslip
        timed("a payslip", Limits.PART) { pay.payslip(slip.transaction, today)!! }
        timed("a year of pay", Limits.PART) { pay.year("Acme #1", LocalDate(2026, 1, 1), today)!! }
        timed("pensions", Limits.PART) { pay.pensions() }
        timed("payments that could be net pay", Limits.PART) { pay.possiblePayments(slip.transaction) }
        timed("what a payslip starts from", Limits.PART) { pay.start("Acme #1", slip.date)!! }
        timed("checks", Limits.EVERYTHING) { CheckQueries(database).statementBalances() }
        val checks = CheckQueries(database)
        assertEquals(listOf(COMPARISON), timed("comparisons", Limits.PART) { checks.comparisons() })
        val report = timed("one comparison", Limits.EVERYTHING) { checks.comparison(COMPARISON) }
        assertEquals(emptyList(), report.unlinked)
        timed("accounts with nothing to check", Limits.PART) { checks.withoutStatements(emptySet()) }
        timed("to do", Limits.EVERYTHING) { ToDoQueries(database).questions(LocalDate(2030, 1, 1)) }
        val questions = timed("are these one", Limits.PART) { database.suggestions() }
        assertEquals(TRANSACTIONS / PER_SUGGESTION, questions.matches.size)
        val setup = SetupQueries(database)
        timed("people", Limits.EVERYTHING) { database.repositories.people.people() }
        timed("totals", Limits.EVERYTHING) { checks.allTotals() }
        timed("assets", Limits.EVERYTHING) { database.repositories.assets.assets() }
        timed("people to arrange", Limits.EVERYTHING) { database.repositories.people.peopleToArrange() }
        timed("assets held", Limits.EVERYTHING) { database.repositories.assets.assetsHeld() }
        timed("categories", Limits.EVERYTHING) { database.repositories.categories.categories() }
        timed("locations", Limits.PART) { setup.locations() }
        val asset =
            database.repositories.assets
                .assets()
                .first()
                .id
        timed("one asset", Limits.EVERYTHING) { database.repositories.assets.asset(asset)!! }
        val account =
            (
                accounts.accounts
                    .first { it.account.name == "Current" }
                    .account.key as AccountKey.Linked
            ).id
        val own = database.repositories.accounts
        timed("one account", Limits.ACCOUNT_PART) { own.account(account)!! }
        timed("periods of an account", Limits.ACCOUNT_PART) { own.periods(AccountKey.Linked(account), PeriodLength.MONTH) }
        timed("about an account", Limits.PART) { DetailQueries(database).entity(account)!! }
        timed("payments through an account", Limits.PART) { TransactionQueries(database).through(account) }
        timed("orders", Limits.PART) { OrderQueries(database).orders(account) }
    }

    private suspend fun supportingReads(
        database: LedgerDatabase,
        ledger: Filled,
    ) {
        val accounts = AccountsQueries(database)
        timed("account names and aliases", Limits.PART) {
            accounts.accountNames()
            accounts.accountAliases()
        }
        timed("unexplained and through payments", Limits.EVERYTHING) {
            accounts.unlinkedLegs(ledger.payee.name)
            accounts.unlinkedRecords(ledger.payee.name)
            accounts.throughCount(ledger.account.id)
            accounts.setAsideCount(ledger.account.id)
        }
        val setup = SetupQueries(database)
        timed("setup choices", Limits.PART) {
            setup.favouritePeople()
            setup.mergedPeople()
            setup.activeCategories()
            setup.holidayCalendars()
            setup.calendarId("UK")
            setup.entityName(ledger.account.id)
        }
        val descriptions = TransactionQueries(database)
        timed("record links and descriptions", Limits.PART) {
            descriptions.recordTransaction(1)
            descriptions.recordDescriptions(listOf(1))
        }
        val toDo = ToDoQueries(database)
        timed("answer choices", Limits.PART) {
            toDo.lastAnswerAccount("A gap", ledger.account.id)
            toDo.ownLinesOnDays(listOf("2025-01-01"))
            toDo.entitiesWithIdentifier("GBP")
            toDo.assetLabels()
            toDo.listedNear(listOf(ledger.account.id), "2025-01-01", "2025-01-03")
        }
        timed("check and undo markers", Limits.PART) {
            CheckQueries(database).mark()
            HistoryQueries(database).lastChange()
        }
        val strategy = StrategyQueries(database)
        timed("strategy definitions and examples", Limits.PART) {
            strategy.definition("Example")
            strategy.strategyNames()
            strategy.sourcesReadWithStrategy("Example")
            strategy.chosenAccount(ledger.source)
            strategy.ownLineAccounts(ledger.source)
        }
        val sources = SourceQueries(database)
        timed("source and download details", Limits.PART) {
            sources.name(ledger.source)
            sources.sourceName(ledger.source)
            sources.sourceKey(ledger.source)
            sources.originalFile(ledger.source)
            sources.comparisonName(ledger.source)
            sources.outcomes(ledger.source)
            sources.downloadConnection(ledger.source)
            sources.downloadsForConnection(1)
            sources.requestIds(ledger.source)
            sources.keptDownload(ledger.source)
            PayQueries(database).typedSource(1)
        }
    }

    private class Filled(
        val account: Account,
        val payee: Account,
        val pound: Asset,
        val source: Long,
    )

    private suspend fun fill(database: LedgerDatabase): Filled =
        database.transactionWithResult {
            val fixture = LedgerFixture(database)
            val reads = database.read.ledgerQueries
            val writes = database.write.ledgerQueries
            val account = fixture.account("Current")
            val payees = (1..PAYEES).map { fixture.account("Payee $it") }
            val pound = fixture.asset("GBP")
            var source = 0L
            var change = 0L
            for (index in 0 until TRANSACTIONS) {
                val date = LocalDate(2025, 1, 1).plus(DatePeriod(days = index / (TRANSACTIONS / DAYS))).toString()
                if (index % PER_FILE == 0) {
                    writes.insertSource("${date}T00:00:00Z")
                    source = reads.lastId().awaitAsOne()
                    writes.insertFile(source, "$date.csv", "checksum-$source")
                    database.write.filesQueries.insertSheet(source, 0, "")
                    for (column in 0..2L) database.write.filesQueries.insertColumn(source, 0, column, "Column $column")
                    change = database.insertTestChange("${date}T00:00:00Z")
                    writes.linkChange(change, source, "ADDED")
                }
                val row = (index % PER_FILE).toLong()
                val amount = "${index % 997}.25"
                val payee = payees[index % PAYEES]
                writes.insertRow(source, 0, row)
                for ([column, value] in listOf(date, payee.name, amount).withIndex()) {
                    writes.insertCell(source, 0, row, column.toLong(), value)
                }
                writes.insertRecord(source, date, "Payment to ${payee.name}")
                val record = reads.lastId().awaitAsOne()
                val transaction = fixture.transaction(date)
                writes.matchRecord(record, transaction)
                val entries = listOf(Entry(account, pound, "-$amount"), Entry(payee, pound, amount))
                for ([position, entry] in entries.withIndex()) {
                    val standing = if (position == 0) "OWN" else "CLAIMED"
                    writes.insertLine(record, source, position.toLong(), standing, entry.account.name, "GBP", entry.amount)
                    val line = reads.lastId().awaitAsOne()
                    database.write.entitiesQueries.saveLineAccount(line, entry.account.id)
                    writes.linkRow(line, source, 0, row)
                    writes.linkCell(line, source, 0, row, 2)
                    fixture.leg(transaction, entry, date)
                    // The leg is the newest one.
                    val leg = reads.lastId().awaitAsOne()
                    writes.matchLine(line, leg)
                }
                if (index % PER_FILE == 0) statedBalance(database, source, record, account, date)
                if (index % PER_SUGGESTION == 1) question(database, record - 1, record)
                if (index % PER_PAYSLIP == 0) payslip(database, record, date)
            }
            comparison(database, listOf(account) + payees, pound)
            Filled(account, payees.first(), pound, source)
        }

    /** A comparison that has the first of our payments, each through its own accounts that it links by name. */
    private suspend fun comparison(
        database: LedgerDatabase,
        accounts: List<Account>,
        pound: Asset,
    ) {
        val reads = database.read.ledgerQueries
        val writes = database.write.ledgerQueries
        val reconciliationReads = database.read.reconciliationQueries
        val reconciliationWrites = database.write.reconciliationQueries
        reconciliationWrites.insertComparison(COMPARISON)
        val comparison = reconciliationReads.comparisonId(COMPARISON).awaitAsOne()
        accounts.forEach { reconciliationWrites.addComparisonAccount(comparison, it.name) }
        val theirs = reconciliationReads.comparisonAccounts(comparison).awaitAsList().associate { it.name to it.id }
        writes.insertSource("2026-01-01T00:00:00Z")
        val source = reads.lastId().awaitAsOne()
        reconciliationWrites.linkComparisonSource(source, comparison)
        for (index in 0 until COMPARED) {
            val date = LocalDate(2025, 1, 1).plus(DatePeriod(days = index / (TRANSACTIONS / DAYS))).toString()
            val amount = "${index % 997}.25"
            val payee = accounts[1 + index % PAYEES]
            writes.insertRecord(source, date, "Theirs $index")
            val record = reads.lastId().awaitAsOne()
            for ([position, entry] in listOf(accounts.first() to "-$amount", payee to amount).withIndex()) {
                writes.insertLine(record, source, position.toLong(), "CLAIMED", entry.first.name, "GBP", entry.second)
                val line = reads.lastId().awaitAsOne()
                database.write.assetsQueries.saveLineAsset(line, pound.id)
                reconciliationWrites.linkComparisonLine(line, theirs.getValue(entry.first.name))
            }
        }
    }

    /** "Are these one?", as the engine keeps it. */
    private suspend fun question(
        database: LedgerDatabase,
        first: Long,
        second: Long,
    ) {
        val queries = database.write.suggestionsQueries
        queries.insertSuggestion("ONE_EVENT")
        val suggestion =
            database.read.ledgerQueries
                .lastId()
                .awaitAsOne()
        queries.insertSuggestionRecord(suggestion, 0, first)
        queries.insertSuggestionRecord(suggestion, 1, second)
    }

    /** Makes the payment to the payee a payslip, its amount a figure of one job. */
    private suspend fun payslip(
        database: LedgerDatabase,
        record: Long,
        date: String,
    ) {
        database.write.ledgerQueries.savePayPeriod(record, date, date, "${date.substring(0, 4)}-01-01")
        val line =
            database.read.ledgerQueries
                .recordLines(record)
                .awaitAsList()
                .last()
                .id
        database.write.attributesQueries.saveLineFigure(line, "Acme #1", "Gross pay")
    }

    /** One balance a file, as a statement gives. */
    private suspend fun statedBalance(
        database: LedgerDatabase,
        source: Long,
        record: Long,
        account: Account,
        date: String,
    ) {
        val reads = database.read.ledgerQueries
        val writes = database.write.ledgerQueries
        writes.insertLine(record, source, 2, "STATED", account.name, "GBP", "0")
        val line = reads.lastId().awaitAsOne()
        database.write.reconciliationQueries.saveStatedBalance(line, LocalDate.parse(date).toEpochDays() * SECONDS_PER_DAY)
    }

    private companion object {
        const val SECONDS_PER_DAY = 86_400L
    }
}
