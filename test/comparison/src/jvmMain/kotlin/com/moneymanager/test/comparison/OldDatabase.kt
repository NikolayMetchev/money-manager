package com.moneymanager.test.comparison

import com.moneymanager.database.JvmDatabaseManager
import com.moneymanager.database.di.DatabaseComponent
import com.moneymanager.database.di.openDatabaseComponent
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.domain.model.WellKnownIds
import kotlinx.coroutines.flow.first
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.copyTo
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.isRegularFile
import kotlin.time.Instant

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
 * Reads the database in [file], which stays as it is: opening a database writes to it, so a copy is opened, and deleted
 * afterwards.
 */
@OptIn(ExperimentalPathApi::class)
suspend fun readOldDatabase(file: Path): OldDatabase {
    // The old app makes a new database where it finds none, so a path with a typing error would give an empty one.
    require(file.isRegularFile()) { "There is no database at $file" }
    val directory = createTempDirectory("money-manager-comparison")
    try {
        val copy = directory.resolve("copy.db")
        file.copyTo(copy)
        // What was written last can still be in here, if the app is open or was stopped.
        val writeAheadLog = file.resolveSibling("${file.fileName}-wal")
        if (writeAheadLog.exists()) writeAheadLog.copyTo(directory.resolve("copy.db-wal"))
        val database = JvmDatabaseManager().openDatabase(DbLocation(copy.toString()))
        try {
            return openDatabaseComponent(database).read()
        } finally {
            database.close()
        }
    } finally {
        directory.deleteRecursively()
    }
}

private suspend fun DatabaseComponent.read(): OldDatabase {
    val names = accountRepository.getAllAccounts().first().associate { it.id to it.name }
    val files =
        csvImportRepository
            .getAllImports()
            .first()
            .filter { it.lastAppliedAt != null && !it.ignored }
            .map { imported ->
                val typed =
                    if (csvImportRepository.isPdfTypedByHand(imported.id)) {
                        csvImportRepository.getPdfLines(imported.id).orEmpty().groupBy({ it.page - 1 }, { it.text })
                    } else {
                        emptyMap()
                    }
                KeptFile(
                    imported.originalFileName,
                    imported.fileChecksum,
                    names[imported.lastAppliedAccountId],
                    imported.lastAppliedStrategyName,
                    typed,
                    typed.isNotEmpty() && csvImportRepository.getPdfFile(imported.id)?.isEmpty() == true,
                    imported.fileLastModified,
                )
            }
    val cards =
        accountAttributeRepository
            .getAll()
            .first()
            .filter { it.attributeType.id.id == WellKnownIds.ACCOUNT_CARD_LAST4_ATTR_TYPE_ID }
            .associate { names.getValue(it.accountId) to it.value }
    // The old app's global account router matches the whole reported name, ignoring case.
    val accountPatterns =
        accountMappingRepository
            .getAllMappings()
            .first()
            .filter { it.strategyId == null }
            .groupBy({ names.getValue(it.accountId) }, { "(?i:${it.valuePattern.pattern})" })
    return OldDatabase(files, downloads(), cards, balances(), accountPatterns, assets())
}

private suspend fun DatabaseComponent.assets(): List<ListedAsset> {
    val aliases = cryptoRepository.getAssetAliases().first().groupBy({ it.assetCode }, { it.alias })
    return currencyRepository.getAllCurrencies().first().map { ListedAsset(it.code, it.name, true, aliases[it.code].orEmpty()) } +
        cryptoRepository.getAllCryptoAssets().first().map { ListedAsset(it.code, it.name, false, aliases[it.code].orEmpty()) }
}

/** Every download that was kept, the oldest first. The provider may not give out payments this old any more. */
private suspend fun DatabaseComponent.downloads(): List<Given.Download> {
    val strategies = apiImportStrategyRepository.getAllStrategies().first().associate { it.id to it.name }
    return apiSessionRepository
        .getAllCredentials()
        .flatMap { credential ->
            val strategy = strategies[credential.strategyId] ?: "(strategy deleted)"
            apiSessionRepository.getSessionsByCredential(credential.id).map { it to strategy }
        }.sortedBy { [session, _] -> session.createdAt }
        .map { [session, strategy] ->
            val requests = apiSessionRepository.getRequestsBySession(session.id).associate { it.id to it.url }
            val responses = apiSessionRepository.getResponsesBySession(session.id).sortedBy { it.id.id }
            Given.Download(strategy, responses.map { requests.getValue(it.requestId) to it.json }, session.createdAt)
        }
}
