package com.moneymanager.core.sampledata

import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.db.registerConnection
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.strategy.Connection
import com.moneymanager.core.strategy.Strategy
import com.moneymanager.core.strategy.StrategyFiles
import com.moneymanager.core.strategy.StrategyJson
import com.moneymanager.core.strategy.builtInStrategies
import com.moneymanager.core.strategy.read
import com.moneymanager.core.strategy.replay

/** An answer of Monzo's API, kept as a download is: with its strategy, its connection and what was asked. */
internal suspend fun SampleContext.addDownload() {
    val strategy: Strategy = builtInStrategies.single { it.name == "Monzo" }
    val saved = StrategyFiles(database).add(StrategyJson.write(strategy))
    val connection = database.registerConnection("Monzo joint", saved)
    check(
        database.strategiesQueries
            .connectionByName("Monzo joint")
            .awaitAsOne()
            .id == connection,
    )
    val day = dates.daysAgo(15)
    val accounts =
        """{"accounts":[{"id":"acc_joint","type":"uk_retail_joint","description":"Joint account",""" +
            """"sort_code":"040004","account_number":"11223344",""" +
            """"owners":[{"user_id":"user_1","preferred_name":"Alex Morgan"},{"user_id":"user_2","preferred_name":"Jo Rivers"}]}]}"""
    val transactions =
        """{"transactions":[{"id":"tx_api_1","created":"${day}T10:00:00Z","amount":-64000,"currency":"GBP",""" +
            """"description":"Rent","counterparty":{"name":"Landlord Example","sort_code":"001122","account_number":"55667788"}}]}"""
    val download =
        strategy.replay(
            listOf(
                "https://api.monzo.com/accounts" to accounts,
                "https://api.monzo.com/transactions?account_id=acc_joint&limit=100" to transactions,
            ),
            now.time,
        )
    check(download.errors.isEmpty()) { "The download was not replayed: ${download.errors}" }
    val batch = Connection(connection, "Monzo joint", strategy).read(download, now.time)
    // A real download has a random key, which would make two samples differ.
    val keyed = batch.copy(batch = batch.batch.copy(source = SourceKey("download:sample-$seed")))
    check(keyed.batch.unread.isEmpty()) { "The download has unread items: ${keyed.batch.unread}" }
    apply(ImportRequest(time = now, downloads = listOf(keyed)))
}
