package com.moneymanager.core.sampledata

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.accountWorth
import com.moneymanager.core.engine.checkBalances
import com.moneymanager.core.engine.checkTotals
import com.moneymanager.core.engine.compare
import com.moneymanager.core.engine.missingPayslips
import com.moneymanager.core.engine.openGaps
import com.moneymanager.core.engine.suggestedAnswers

/** One check for each feature the sample shows, so that dropping an example fails by its name. */
internal val FEATURE_CHECKS: List<Pair<String, suspend MoneyManagerDatabase.() -> Boolean>> =
    listOf(
        "several people own accounts" to {
            val people = entitiesOfKind("PERSON")
            people.size >= 3 && people.count { person -> ownedAccounts(person.id) > 0 } >= 2
        },
        "an account has several owners" to { entitiesQueries.ownersOf(accountId("Santander")).awaitAsList().size >= 2 },
        "an account has bank details and a second identity" to { identifiers("Monzo") >= 2 },
        "an account has an IBAN and a card number" to { identifiers("Santander") >= 2 },
        "an account has another name" to { entitiesQueries.namesOf(accountId("Monzo")).awaitAsList().size >= 2 },
        "an account has a pattern" to { entitiesQueries.namePatterns("ACCOUNT").awaitAsList().isNotEmpty() },
        "an institution has its own name for an account" to { entitiesQueries.institutionNames("ACCOUNT").awaitAsList().isNotEmpty() },
        "two accounts are merged" to { entitiesQueries.activeMerges().awaitAsList().isNotEmpty() },
        "two accounts are said to differ" to { decisionsQueries.notSameEntities().awaitAsList().isNotEmpty() },
        "several currencies" to { assetSymbols().containsAll(listOf("GBP", "EUR", "JPY")) },
        "several coins" to { assetSymbols().containsAll(listOf("BTC", "ETH", "DOGE")) },
        "money on a fee account" to { legs().any { it.account == "Santander Fees" } },
        "one fee account for the fees of an exchange and an answer" to {
            entitiesOfKind("ACCOUNT").count { it.name == "Coinvault Exchange Fees" } == 1
        },
        "a fee of a trade" to { legs().any { it.account == "Coinvault Exchange Fees" && it.asset == "GBP" } },
        "one payment recorded by two banks" to { sharesTransaction(MONZO_FILE, SANTANDER_FILE) },
        "a card payment through another account" to { sharesTransaction(MONZO_FILE, CURVE_FILE) },
        "an amount in a foreign currency" to { legs().any { it.account == "Cafe de Flore" && it.asset == "EUR" } },
        "a currency without decimals" to { legs().any { it.asset == "JPY" && '.' !in it.amount } },
        "trades of coins" to { legs().any { it.account == "Coinvault Exchange" && it.asset == "BTC" } },
        "a filled and an open exchange order" to {
            listOf("1001" to "FILLED", "1002" to "OPEN").all { [number, state] ->
                val order = ordersQueries.orderByNumber("Coinvault order", number).awaitAsOneOrNull()
                order != null && ordersQueries.currentOrder(order).awaitAsOne().state == state
            }
        },
        "a refund linked to its purchase" to {
            transactions().any { categoriesQueries.purchaseTransaction(it.id).awaitAsList().isNotEmpty() }
        },
        "a tree of categories given to payments" to {
            val categories = categoriesQueries.activeCategories().awaitAsList()
            categories.any { categoriesQueries.categoryParent(it.id).awaitAsOneOrNull() != null } &&
                transactions().any { categoriesQueries.categoryOfTransaction(it.id).awaitAsList().isNotEmpty() }
        },
        "a voided transaction" to { transactions().any { it.voided } },
        "a corrected description" to { transactions().any { it.description == "Plants and a bird table" } },
        "a corrected amount" to { legs().any { it.account == "Barclaycard" && it.amount == "-25" } },
        "a corrected date" to { decisionsQueries.timestampsInForce().awaitAsList().isNotEmpty() },
        "two records said to be different payments" to { decisionsQueries.sameEventsInForce().awaitAsList().isNotEmpty() },
        "an open gap with a suggested answer" to { openGaps().any { it.name == OPEN_GAP } && suggestedAnswers().isNotEmpty() },
        "an answered gap" to { openGaps().none { it.name == ANSWERED_GAP } && legs().any { it.account == "Paper Wallet" } },
        "a gap with nothing missing" to { openGaps().none { it.name == CLOSED_GAP } },
        "money on Unidentified" to { legs().any { it.account == "Unidentified" } },
        "a comparison with a row we lack" to { compare(COMPARISON).compared.onlyTheirs.isNotEmpty() },
        "a comparison with a row that agrees" to { compare(COMPARISON).compared.pairs.any { it.agrees } },
        "a comparison account to link" to { compare(COMPARISON).unlinked.isNotEmpty() },
        "an adopted row" to { legs().any { it.asset == "DOGE" && it.account == "Coinvault Exchange" } },
        "stated balances that agree and one that does not" to {
            val check = checkBalances(accountId("Marcus")).single()
            check.points.size > check.breaks.size && check.breaks.map { it.change } == listOf(BigDecimal("20"))
        },
        "a typed worth" to { accountWorth(accountId(HOUSE)).isNotEmpty() },
        "payslips matched with the pay that arrived" to { sharesTransaction("payslip-", MONZO_FILE) },
        "payslips have lines inside their amounts" to { attributesQueries.allSubLines().awaitAsList().isNotEmpty() },
        "a month with pay and no payslip" to {
            transactions().count { it.description.startsWith("Salary ") && recordsOf(it.id).size == 1 } == 1
        },
        "a P60 that differs from the payslips by the missing month" to {
            val point = checkTotals("$EMPLOYER #1234", "Income tax").single().points.single()
            point.missing != null && point.difference == BigDecimal("420") && missingPayslips().size == 1
        },
        "a download from a provider" to
            { strategiesQueries.connections().awaitAsList().isNotEmpty() && sourceNames().any { it == "Monzo joint" } },
        "a PDF with its lines" to { filesQueries.pdfPages(payslipSource()).awaitAsList().isNotEmpty() },
        "a card statement in OFX" to { sourceNames().any { it == CARD_FILE } },
        "a removed file" to {
            val removed = ledgerQueries.knownFiles().awaitAsList().size
            removed > sourceNames().count { !it.startsWith("Monzo joint") }
        },
        "a folder with a file in it" to {
            val folder =
                importFoldersQueries
                    .localFoldersForDevice(SAMPLE_DEVICE.installation)
                    .awaitAsList()
                    .single()
            importFoldersQueries.filesInFolder(folder.id).awaitAsList().isNotEmpty()
        },
        "places with holidays and a default" to {
            settingsQueries.holidayCalendars().awaitAsList().size >= 2 && settingsQueries.defaultLocation().awaitAsOneOrNull() != null
        },
        "an account with its own place" to { settingsQueries.accountLocation(accountId("Cafe de Flore")).awaitAsOneOrNull() != null },
        "a default currency and the wizard done" to {
            settingsQueries.defaultCurrency().awaitAsOneOrNull() != null && settingsQueries.setupWizardCompleted().awaitAsOne()
        },
        "one change with several decisions" to { changes().any { decisionsQueries.decisionsOfChangeInForce(it).awaitAsList().size >= 5 } },
        "every change says which device made it" to {
            changes().all { importFoldersQueries.deviceForChange(it).awaitAsOne().installation == SAMPLE_DEVICE.installation }
        },
        "every transaction says which change made it" to {
            transactions().all { decisionsQueries.transactionMade(it.id).awaitAsOneOrNull() != null }
        },
        "a file that was added and one that was removed" to {
            val actions = changes().flatMap { queriesQueries.changeSources(it).awaitAsList() }.map { it.action }
            actions.containsAll(listOf("ADDED", "REMOVED"))
        },
        "an earlier version of a transaction" to {
            transactions().any { decisionsQueries.transactionVersions(it.id).awaitAsList().isNotEmpty() }
        },
        "history of accounts" to { entitiesQueries.historyForEntity(accountId("Monzo")).awaitAsList().isNotEmpty() },
    )

private suspend fun MoneyManagerDatabase.changes() = ledgerQueries.changes().awaitAsList()

private suspend fun MoneyManagerDatabase.entitiesOfKind(kind: String) = entitiesQueries.entitiesOfKind(kind).awaitAsList()

private suspend fun MoneyManagerDatabase.accountId(name: String) = entitiesOfKind("ACCOUNT").first { it.name == name }.id

private suspend fun MoneyManagerDatabase.ownedAccounts(person: Long) =
    entitiesOfKind("ACCOUNT").count { account -> entitiesQueries.ownersOf(account.id).awaitAsList().any { it.person_id == person } }

private suspend fun MoneyManagerDatabase.identifiers(account: String) = entitiesQueries.identifiersOf(accountId(account)).awaitAsList().size

private suspend fun MoneyManagerDatabase.assetSymbols() = entitiesOfKind("ASSET").map { assetsQueries.assetSymbol(it.id).awaitAsOne() }

private suspend fun MoneyManagerDatabase.legs() = reportQueries.reportLegs().awaitAsList()

private suspend fun MoneyManagerDatabase.transactions() = reportQueries.reportTransactions().awaitAsList()

private suspend fun MoneyManagerDatabase.sourceNames() = reportQueries.reportSources().awaitAsList().map { it.name }

private suspend fun MoneyManagerDatabase.payslipSource() =
    reportQueries
        .reportSources()
        .awaitAsList()
        .first { it.name.startsWith("payslip-") }
        .source_id

private suspend fun MoneyManagerDatabase.recordsOf(transaction: Long) =
    ledgerQueries
        .matchedRecords()
        .awaitAsList()
        .filter { it.transaction_id == transaction }
        .map { it.record_id }

/** Whether some transaction was worked out from a record of each of two files, named by the start of their names. */
private suspend fun MoneyManagerDatabase.sharesTransaction(
    first: String,
    second: String,
): Boolean {
    val sources = reportQueries.reportSources().awaitAsList().associate { it.source_id to it.name }
    val files = reportQueries.reportRecords().awaitAsList().associate { it.id to sources[it.source_id].orEmpty() }
    val transactions =
        ledgerQueries.matchedRecords().awaitAsList().groupBy({ it.transaction_id }, { files[it.record_id].orEmpty() })
    return transactions.values.any { names -> names.any { it.startsWith(first) } && names.any { it.startsWith(second) } }
}
