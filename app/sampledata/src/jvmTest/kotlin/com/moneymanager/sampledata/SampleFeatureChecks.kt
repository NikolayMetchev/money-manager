package com.moneymanager.sampledata

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.importer.accountWorth
import com.moneymanager.importer.checkBalances
import com.moneymanager.importer.checkTotals
import com.moneymanager.importer.compare
import com.moneymanager.importer.missingPayslips
import com.moneymanager.importer.openGaps
import com.moneymanager.importer.suggestedAnswers
import com.moneymanager.test.database.read.testReads

/** One check for each feature the sample shows, so that dropping an example fails by its name. */
internal val FEATURE_CHECKS: List<Pair<String, suspend LedgerDatabase.() -> Boolean>> =
    listOf(
        "several people own accounts" to {
            val people = entitiesOfKind("PERSON")
            people.size >= 3 && people.count { person -> ownedAccounts(person.id) > 0 } >= 2
        },
        "an account has several owners" to {
            read.entitiesQueries
                .ownersOf(accountId("Santander"))
                .awaitAsList()
                .size >= 2
        },
        "an account has bank details and a second identity" to { identifiers("Monzo") >= 2 },
        "an account has an IBAN and a card number" to { identifiers("Santander") >= 2 },
        "an account has another name" to {
            read.entitiesQueries
                .namesOf(accountId("Monzo"))
                .awaitAsList()
                .size >= 2
        },
        "an account has a pattern" to {
            read.entitiesQueries
                .namePatterns("ACCOUNT")
                .awaitAsList()
                .isNotEmpty()
        },
        "an institution has its own name for an account" to {
            read.entitiesQueries
                .institutionNames("ACCOUNT")
                .awaitAsList()
                .isNotEmpty()
        },
        "two accounts are merged" to {
            read.entitiesQueries
                .activeMerges()
                .awaitAsList()
                .isNotEmpty()
        },
        "two accounts are said to differ" to {
            read.decisionsQueries
                .notSameEntities()
                .awaitAsList()
                .isNotEmpty()
        },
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
                val order = read.ordersQueries.orderByNumber("Coinvault order", number).awaitAsOneOrNull()
                order != null && testReads.sourceReadsQueries
                    .currentOrder(order)
                    .awaitAsOne()
                    .state == state
            }
        },
        "a refund linked to its purchase" to {
            transactions().any {
                read.categoriesQueries
                    .purchaseTransaction(it.id)
                    .awaitAsList()
                    .isNotEmpty()
            }
        },
        "a tree of categories given to payments" to {
            val categories = read.categoriesQueries.activeCategories().awaitAsList()
            categories.any { read.categoriesQueries.categoryParent(it.id).awaitAsOneOrNull() != null } &&
                transactions().any {
                    read.categoriesQueries
                        .categoryOfTransaction(it.id)
                        .awaitAsList()
                        .isNotEmpty()
                }
        },
        "a voided transaction" to { transactions().any { it.voided } },
        "a corrected description" to { transactions().any { it.description == "Plants and a bird table" } },
        "a corrected amount" to { legs().any { it.account == "Barclaycard" && it.amount == "-25" } },
        "a corrected date" to {
            read.decisionsQueries
                .timestampsInForce()
                .awaitAsList()
                .isNotEmpty()
        },
        "two records said to be different payments" to {
            read.decisionsQueries
                .sameEventsInForce()
                .awaitAsList()
                .isNotEmpty()
        },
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
        "payslips have lines inside their amounts" to {
            read.attributesQueries
                .allSubLines()
                .awaitAsList()
                .isNotEmpty()
        },
        "a month with pay and no payslip" to {
            transactions().count { it.description.startsWith("Salary ") && recordsOf(it.id).size == 1 } == 1
        },
        "a P60 that differs from the payslips by the missing month" to {
            val point = checkTotals("$EMPLOYER #1234", "Income tax").single().points.single()
            point.missing != null && point.difference == BigDecimal("420") && missingPayslips().size == 1
        },
        "a download from a provider" to
            {
                read.strategiesQueries
                    .connections()
                    .awaitAsList()
                    .isNotEmpty() && sourceNames().any { it == "Monzo joint" }
            },
        "a PDF with its lines" to {
            read.filesQueries
                .pdfPages(payslipSource())
                .awaitAsList()
                .isNotEmpty()
        },
        "a card statement in OFX" to { sourceNames().any { it == CARD_FILE } },
        "a removed file" to {
            val removed =
                testReads.ledgerReadsQueries
                    .knownFiles()
                    .awaitAsList()
                    .size
            removed > sourceNames().count { !it.startsWith("Monzo joint") }
        },
        "a folder with a file in it" to {
            val folder =
                read.importFoldersQueries
                    .localFoldersForDevice(SAMPLE_DEVICE.installation)
                    .awaitAsList()
                    .single()
            read.importFoldersQueries
                .filesInFolder(folder.id)
                .awaitAsList()
                .isNotEmpty()
        },
        "places with holidays and a default" to {
            read.settingsQueries
                .holidayCalendars()
                .awaitAsList()
                .size >= 2 &&
                read.settingsQueries.defaultLocation().awaitAsOneOrNull() != null
        },
        "an account with its own place" to { read.settingsQueries.accountLocation(accountId("Cafe de Flore")).awaitAsOneOrNull() != null },
        "a default currency and the wizard done" to {
            read.settingsQueries.defaultCurrency().awaitAsOneOrNull() != null && read.settingsQueries.setupWizardCompleted().awaitAsOne()
        },
        "one change with several decisions" to
            {
                changes().any {
                    read.decisionsQueries
                        .decisionsOfChangeInForce(it)
                        .awaitAsList()
                        .size >= 5
                }
            },
        "every change says which device made it" to {
            changes().all {
                testReads.sourceReadsQueries
                    .deviceForChange(it)
                    .awaitAsOne()
                    .installation == SAMPLE_DEVICE.installation
            }
        },
        "every transaction says which change made it" to {
            transactions().all { testReads.decisionReadsQueries.transactionMade(it.id).awaitAsOneOrNull() != null }
        },
        "a file that was added and one that was removed" to {
            val actions = changes().flatMap { read.queriesQueries.changeSources(it).awaitAsList() }.map { it.action }
            actions.containsAll(listOf("ADDED", "REMOVED"))
        },
        "an earlier version of a transaction" to {
            transactions().any {
                read.decisionsQueries
                    .transactionVersions(it.id)
                    .awaitAsList()
                    .isNotEmpty()
            }
        },
        "history of accounts" to {
            testReads.entityReadsQueries
                .historyForEntity(accountId("Monzo"))
                .awaitAsList()
                .isNotEmpty()
        },
    )

private suspend fun LedgerDatabase.changes() = read.ledgerQueries.changes().awaitAsList()

private suspend fun LedgerDatabase.entitiesOfKind(kind: String) = read.entitiesQueries.entitiesOfKind(kind).awaitAsList()

private suspend fun LedgerDatabase.accountId(name: String) = entitiesOfKind("ACCOUNT").first { it.name == name }.id

private suspend fun LedgerDatabase.ownedAccounts(person: Long) =
    entitiesOfKind("ACCOUNT").count { account ->
        read.entitiesQueries
            .ownersOf(account.id)
            .awaitAsList()
            .any { it.person_id == person }
    }

private suspend fun LedgerDatabase.identifiers(account: String) =
    read.entitiesQueries
        .identifiersOf(accountId(account))
        .awaitAsList()
        .size

private suspend fun LedgerDatabase.assetSymbols() = entitiesOfKind("ASSET").map { read.assetsQueries.assetSymbol(it.id).awaitAsOne() }

private suspend fun LedgerDatabase.legs() = read.reportQueries.reportLegs().awaitAsList()

private suspend fun LedgerDatabase.transactions() = read.reportQueries.reportTransactions().awaitAsList()

private suspend fun LedgerDatabase.sourceNames() =
    read.reportQueries
        .reportSources()
        .awaitAsList()
        .map { it.name }

private suspend fun LedgerDatabase.payslipSource() =
    read.reportQueries
        .reportSources()
        .awaitAsList()
        .first { it.name.startsWith("payslip-") }
        .source_id

private suspend fun LedgerDatabase.recordsOf(transaction: Long) =
    read.ledgerQueries
        .matchedRecords()
        .awaitAsList()
        .filter { it.transaction_id == transaction }
        .map { it.record_id }

/** Whether some transaction was worked out from a record of each of two files, named by the start of their names. */
private suspend fun LedgerDatabase.sharesTransaction(
    first: String,
    second: String,
): Boolean {
    val sources =
        read.reportQueries
            .reportSources()
            .awaitAsList()
            .associate { it.source_id to it.name }
    val files =
        read.reportQueries
            .reportRecords()
            .awaitAsList()
            .associate { it.id to sources[it.source_id].orEmpty() }
    val transactions =
        read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .groupBy({ it.transaction_id }, { files[it.record_id].orEmpty() })
    return transactions.values.any { names -> names.any { it.startsWith(first) } && names.any { it.startsWith(second) } }
}
