package com.moneymanager.test.comparison

import com.moneymanager.test.reimportoracle.OracleFile
import com.moneymanager.test.reimportoracle.OracleScenario
import com.moneymanager.test.reimportoracle.OracleSource
import kotlin.time.Instant

/** Something a person gives the app, as it is before any app has read it. */
sealed interface Given {
    val name: String

    /** A file. [account] is the one its folder belongs to, if it has one. */
    class File(
        override val name: String,
        val content: ByteArray,
        val account: String?,
        val typed: Map<Int, List<String>> = emptyMap(),
        val producedAt: Instant? = null,
        val chosenStrategy: String? = null,
    ) : Given

    /** What a provider answered when it was asked over its API, by request. [name] is the strategy that asked. */
    class Download(
        override val name: String,
        val answers: List<Pair<String, String>>,
        val producedAt: Instant? = null,
    ) : Given
}

/** A currency or a coin on the person's list, and the other codes and names it goes by. */
data class ListedAsset(
    val code: String,
    val name: String,
    val isCurrency: Boolean,
    val aliases: List<String> = emptyList(),
)

/**
 * All that is given to an app: [sources], in this order, and the person’s card identifiers, account name patterns and list of
 * assets.
 */
class Gift(
    val sources: List<Given>,
    val cards: Map<String, String> = emptyMap(),
    val accountPatterns: Map<String, List<String>> = emptyMap(),
    val assets: List<ListedAsset> = emptyList(),
)

fun OracleScenario.gift(): Gift = Gift(sources.map { it.given() }, cardLast4)

private fun OracleSource.given(): Given =
    when (val file = file) {
        is OracleFile.Csv -> Given.File(file.fileName, csvText(listOf(file.headers) + file.rows).encodeToByteArray(), account)
        is OracleFile.Qif -> Given.File(file.fileName, file.content.encodeToByteArray(), account)
        is OracleFile.Api -> Given.Download(file.strategyName, file.responses)
    }

private const val QUOTE = "\""

/** Every cell is quoted, so none has to be looked at. */
private fun csvText(rows: List<List<String>>): String =
    rows.joinToString("") { row -> row.joinToString(",", postfix = "\n") { QUOTE + it.replace(QUOTE, QUOTE + QUOTE) + QUOTE } }
