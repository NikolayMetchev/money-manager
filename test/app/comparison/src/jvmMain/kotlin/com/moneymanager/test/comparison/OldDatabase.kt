package com.moneymanager.test.comparison

import com.moneymanager.bigdecimal.BigDecimal
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.copyTo
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.isRegularFile
import kotlin.time.Instant
import java.math.BigDecimal as ScaledDecimal

/**
 * A file that the old app imported: what it was called, its checksum, the account it was imported into, if one was chosen, and
 * the strategy that imported it.
 */
data class KeptFile(
    val name: String,
    val checksum: String,
    val account: String?,
    val strategy: String?,
    val typed: Map<Int, List<String>> = emptyMap(),
    val withoutOriginal: Boolean = false,
    val producedAt: Instant? = null,
)

/** What is read from a database of the old app. [cards] are the last four digits of the card of an account. */
class OldDatabase(
    val files: List<KeptFile>,
    val downloads: List<Given.Download>,
    val cards: Map<String, String>,
    val balances: Balances,
    val accountPatterns: Map<String, List<String>>,
    val assets: List<ListedAsset>,
)

/**
 * Reads the database in [file], which stays as it is: a copy is read, and deleted afterwards. The old app's code is gone, so
 * its tables are read as they were in its last release.
 */
@OptIn(ExperimentalPathApi::class)
fun readOldDatabase(file: Path): OldDatabase {
    // SQLite makes a new database where it finds none, so a path with a typing error would give an empty one.
    require(file.isRegularFile()) { "There is no database at $file" }
    val directory = createTempDirectory("money-manager-comparison")
    try {
        val copy = directory.resolve("copy.db")
        file.copyTo(copy)
        // What was written last can still be in here, if the app is open or was stopped.
        val writeAheadLog = file.resolveSibling("${file.fileName}-wal")
        if (writeAheadLog.exists()) writeAheadLog.copyTo(directory.resolve("copy.db-wal"))
        return DriverManager.getConnection("jdbc:sqlite:$copy").use { it.read() }
    } finally {
        directory.deleteRecursively()
    }
}

private fun Connection.read(): OldDatabase = OldDatabase(files(), downloads(), cards(), balances(), accountPatterns(), assets())

private fun <T> Connection.rows(
    sql: String,
    row: (ResultSet) -> T,
): List<T> =
    createStatement().use { statement ->
        statement.executeQuery(sql).use { result -> buildList { while (result.next()) add(row(result)) } }
    }

private class TypedLine(
    val import: String,
    val page: Int,
    val text: String,
)

private fun Connection.files(): List<KeptFile> {
    val typed =
        rows(
            "SELECT l.csv_import_id, l.page, l.text FROM pdf_import_line l " +
                "JOIN pdf_import_typed t ON t.csv_import_id = l.csv_import_id ORDER BY l.csv_import_id, l.page, l.line",
        ) { TypedLine(it.getString(1), it.getInt(2) - 1, it.getString(3)) }
            .groupBy { it.import }
            .mapValues { [_, lines] -> lines.groupBy({ it.page }, { it.text }) }
    val emptyOriginals =
        rows("SELECT csv_import_id FROM pdf_import_blob WHERE length(file_bytes) = 0") { it.getString(1) }.toSet()
    // A file can have been applied several times: the last time says which account and strategy it has.
    return rows(
        "SELECT m.id, m.original_file_name, m.file_checksum, m.file_last_modified, a.name AS account, p.strategy_name " +
            "FROM csv_import_metadata m " +
            "JOIN csv_import_application p ON p.id = (SELECT id FROM csv_import_application " +
            "WHERE csv_import_id = m.id ORDER BY applied_at DESC LIMIT 1) " +
            "LEFT JOIN account a ON a.id = p.account_id " +
            "WHERE m.ignored = 0 ORDER BY m.import_timestamp, m.id",
    ) {
        val id = it.getString("id")
        val lines = typed[id].orEmpty()
        KeptFile(
            name = it.getString("original_file_name"),
            checksum = it.getString("file_checksum"),
            account = it.getString("account"),
            strategy = it.getString("strategy_name"),
            typed = lines,
            withoutOriginal = lines.isNotEmpty() && id in emptyOriginals,
            producedAt = Instant.fromEpochMilliseconds(it.getLong("file_last_modified")),
        )
    }
}

private fun Connection.cards(): Map<String, String> =
    rows(
        "SELECT a.name, t.attribute_value FROM account_attribute t JOIN account a ON a.id = t.account_id " +
            "WHERE t.attribute_type_id = $CARD_LAST_FOUR",
    ) { it.getString(1) to it.getString(2) }.toMap()

// The old app's global account router matches the whole reported name, ignoring case.
private fun Connection.accountPatterns(): Map<String, List<String>> =
    rows(
        "SELECT a.name, m.value_pattern FROM account_mapping m JOIN account a ON a.id = m.account_id " +
            "WHERE m.strategy_id IS NULL ORDER BY m.id",
    ) { it.getString(1) to "(?i:${it.getString(2)})" }.groupBy({ it.first }, { it.second })

private fun Connection.assets(): List<ListedAsset> {
    val aliases =
        rows("SELECT asset_id, alias FROM asset_alias ORDER BY alias") { it.getLong(1) to it.getString(2) }
            .groupBy({ it.first }, { it.second })
    return listOf("currency" to true, "crypto" to false).flatMap { [table, isCurrency] ->
        rows("SELECT id, code, name FROM $table ORDER BY code") {
            ListedAsset(it.getString("code"), it.getString("name"), isCurrency, aliases[it.getLong("id")].orEmpty())
        }
    }
}

private class Session(
    val id: Long,
    val createdAt: Long,
    val strategy: String,
)

/** Every download that was kept, the oldest first. The provider may not give out payments this old any more. */
private fun Connection.downloads(): List<Given.Download> {
    val sessions =
        rows(
            "SELECT s.id, s.created_at, i.name FROM api_session s JOIN api_credential c ON c.id = s.credential_id " +
                "LEFT JOIN api_import_strategy i ON i.id = c.strategy_id ORDER BY s.created_at, s.id",
        ) { Session(it.getLong(1), it.getLong(2), it.getString(3) ?: "(strategy deleted)") }
    return sessions.map { session ->
        val answers =
            rows(
                "SELECT q.url, r.json FROM api_response r JOIN api_request q ON q.id = r.request_id " +
                    "WHERE r.session_id = ${session.id} ORDER BY r.id",
            ) { it.getString(1) to it.getString(2) }
        Given.Download(session.strategy, answers, Instant.fromEpochMilliseconds(session.createdAt))
    }
}

/**
 * What every account holds of every asset: the old app stored an amount as a whole number of the asset's smallest unit. A
 * movement it excluded doesn't count, and neither does an account that only mirrors another record for comparing.
 */
private fun Connection.balances(): Balances =
    Balances(
        rows(
            "WITH leg(account_id, asset_id, amount, sign, excluded) AS (" +
                transferLeg("target_account_id", 1) + " UNION ALL " +
                transferLeg("source_account_id", -1) + " UNION ALL " +
                tradeLeg("to", 1) + " UNION ALL " +
                tradeLeg("from", -1) +
                ") SELECT a.name AS account, COALESCE(c.code, k.code) AS asset, l.amount, l.sign, " +
                "COALESCE(c.scale_factor, k.scale_factor) AS scale " +
                "FROM leg l JOIN account a ON a.id = l.account_id " +
                "LEFT JOIN currency c ON c.id = l.asset_id LEFT JOIN crypto k ON k.id = l.asset_id " +
                "WHERE l.excluded = 0 AND NOT EXISTS (SELECT 1 FROM account_attribute r " +
                "WHERE r.account_id = l.account_id AND r.attribute_type_id = $RECONCILIATION_SOURCE)",
        ) {
            val units = ScaledDecimal(it.getString("amount")).multiply(ScaledDecimal(it.getInt("sign")))
            val amount = units.divide(ScaledDecimal(it.getString("scale")))
            Holding(it.getString("account"), it.getString("asset")) to BigDecimal(amount.toPlainString())
        },
    )

private fun transferLeg(
    account: String,
    sign: Int,
): String =
    "SELECT t.$account, t.asset_id, t.amount, $sign, EXISTS (SELECT 1 FROM transfer_attribute x " +
        "WHERE x.transaction_id = t.id AND x.attribute_type_id = $EXCLUDED) FROM transfer t"

private fun tradeLeg(
    side: String,
    sign: Int,
): String =
    "SELECT t.${side}_account_id, t.${side}_asset_id, t.${side}_amount, $sign, EXISTS (SELECT 1 FROM trade_attribute x " +
        "WHERE x.trade_id = t.id AND x.attribute_type_id = $EXCLUDED) FROM trade t"

// The old app's well-known attribute types.
private const val EXCLUDED = -1
private const val CARD_LAST_FOUR = -8
private const val RECONCILIATION_SOURCE = -9
