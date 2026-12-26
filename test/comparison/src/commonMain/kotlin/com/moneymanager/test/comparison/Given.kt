package com.moneymanager.test.comparison

/** Something a person gives the app, as it is before any app has read it. */
sealed interface Given {
    val name: String

    /** A file. [account] is the one its folder belongs to, if it has one. */
    class File(
        override val name: String,
        val content: ByteArray,
        val account: String?,
    ) : Given

    /** What a provider answered when it was asked over its API, by request. [name] is the strategy that asked. */
    class Download(
        override val name: String,
        val answers: List<Pair<String, String>>,
    ) : Given
}

/** All that is given to the app: [sources], in this order, and the card of each account that has one. */
class Gift(
    val sources: List<Given>,
    val cards: Map<String, String> = emptyMap(),
)

fun Scenario.gift(): Gift = Gift(sources.map { it.given() }, cardLast4)

private fun ScenarioSource.given(): Given =
    when (val file = file) {
        is ScenarioFile.Csv -> Given.File(file.fileName, csvText(listOf(file.headers) + file.rows).encodeToByteArray(), account)
        is ScenarioFile.Qif -> Given.File(file.fileName, file.content.encodeToByteArray(), account)
        is ScenarioFile.Api -> Given.Download(file.strategyName, file.responses)
    }

private const val QUOTE = "\""

/** Every cell is quoted, so none has to be looked at. */
private fun csvText(rows: List<List<String>>): String =
    rows.joinToString("") { row -> row.joinToString(",", postfix = "\n") { QUOTE + it.replace(QUOTE, QUOTE + QUOTE) + QUOTE } }
