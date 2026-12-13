package com.moneymanager.test.reimportoracle

/** One source a person would import: a CSV export or a QIF statement, staged and applied as the import folders do, or an API session. */
sealed interface OracleFile {
    val fileName: String

    data class Csv(
        override val fileName: String,
        val headers: List<String>,
        val rows: List<List<String>>,
    ) : OracleFile

    data class Qif(
        override val fileName: String,
        val content: String,
    ) : OracleFile

    /**
     * One downloaded API session of the built-in strategy [strategyName]: each response staged under its request's marker
     * URL, as the download stores it. [fileName] only names the session in the oracle's messages.
     */
    data class Api(
        override val fileName: String,
        val strategyName: String,
        val responses: List<Pair<String, String>>,
    ) : OracleFile
}

/**
 * One source of a scenario: a [file] imported into [account] (the folder's account, created by hand before anything is
 * imported) or, when null, into whatever account its strategy names.
 */
data class OracleSource(
    val file: OracleFile,
    val account: String? = null,
)

/** A Manual Entries amount a person types for every record a manual-entry rule tagged [name]. */
data class OracleManualEntry(
    val name: String,
    val description: String,
    val relationshipType: String,
    val amount: String,
    val excludedFromBalances: Boolean = false,
)

/**
 * The row of a reconciliation source that Copy to Money Manager copies (#1475): [strategy] reads it, [idColumn] holds
 * [id], and the change of assertion (h) sets its [amountColumn] to [changedAmount].
 */
data class OracleCopiedRow(
    val strategy: String,
    val idColumn: String,
    val id: String,
    val amountColumn: String,
    val changedAmount: String,
)

/**
 * Sources that interact (they record the same movements, or one completes another), imported together.
 *
 * [changedStrategy] is the CSV strategy assertion (c) edits. [cardLast4] registers a funding card on an account before
 * anything is imported (account name to last 4). [manualEntries] are typed in by assertion (d). [copiedRow] is the row
 * assertion (d) copies, which assertion (h) changes.
 */
data class OracleScenario(
    val name: String,
    val sources: List<OracleSource>,
    val changedStrategy: String,
    val accounts: List<String> = sources.mapNotNull { it.account }.distinct(),
    val cardLast4: Map<String, String> = emptyMap(),
    val manualEntries: List<OracleManualEntry> = emptyList(),
    val copiedRow: OracleCopiedRow? = null,
) {
    override fun toString(): String = name
}
