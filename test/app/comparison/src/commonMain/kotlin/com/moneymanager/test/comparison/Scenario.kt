package com.moneymanager.test.comparison

/** One source a person would import: a CSV export or a QIF statement, staged and applied as the import folders do, or an API session. */
sealed interface ScenarioFile {
    val fileName: String

    data class Csv(
        override val fileName: String,
        val headers: List<String>,
        val rows: List<List<String>>,
    ) : ScenarioFile

    data class Qif(
        override val fileName: String,
        val content: String,
    ) : ScenarioFile

    /**
     * One downloaded API session of the built-in strategy [strategyName]: each response staged under its request's marker
     * URL, as the download stores it. [fileName] only names the session in the oracle's messages.
     */
    data class Api(
        override val fileName: String,
        val strategyName: String,
        val responses: List<Pair<String, String>>,
    ) : ScenarioFile
}

/**
 * One source of a scenario: a [file] imported into [account] (the folder's account, created by hand before anything is
 * imported) or, when null, into whatever account its strategy names.
 */
data class ScenarioSource(
    val file: ScenarioFile,
    val account: String? = null,
)

/** Sources that interact (they record the same movements, or one completes another), imported together. [cardLast4] is each account's funding card. */
data class Scenario(
    val name: String,
    val sources: List<ScenarioSource>,
    val cardLast4: Map<String, String> = emptyMap(),
) {
    override fun toString(): String = name
}
