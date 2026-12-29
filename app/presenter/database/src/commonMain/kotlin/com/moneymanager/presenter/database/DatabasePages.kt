package com.moneymanager.presenter.database

import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.database.Ledger
import com.moneymanager.database.SpacePart
import com.moneymanager.database.repository.repositories
import com.moneymanager.database.saveCopy
import com.moneymanager.database.sizeBytes
import com.moneymanager.database.spaceUsed
import com.moneymanager.database.tidyUp
import com.moneymanager.presenter.checks.OwnCheck
import com.moneymanager.presenter.core.Memory
import com.moneymanager.presenter.core.Remembered
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.parts.counted
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.presenter.parts.sizeText
import com.moneymanager.presenter.status.CloudPages
import com.moneymanager.query.StatusQueries
import com.moneymanager.remotestorage.sync.CloudAccount
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.nullable

/** When the app's own check last ran here, and how many problems it found. */
@Serializable
data class LastCheck(
    val day: LocalDate,
    val problems: Int,
)

private val LAST_CHECK = Remembered<LastCheck?>("checked", LastCheck.serializer().nullable, null)

/** Remembers that the check of the database that [this] belongs to ran. */
fun Memory.rememberCheck(
    day: LocalDate,
    problems: Int,
) {
    this[LAST_CHECK] = LastCheck(day, problems)
}

/** The open database's card. */
data class DatabaseCard(
    val name: String,
    val size: String,
    /** Where it is. */
    val location: String,
    /** What is in it. */
    val holds: String,
    /** What the app's own check last came to. */
    val check: String,
    val problems: Int,
)

/** One part of what takes up space. */
data class SpaceRow(
    val label: String,
    val size: String,
)

/**
 * The page of the open database (docs/v2/design/ui/setup-database.md). Its copy in the cloud is [cloud]'s, and [ownAccount]
 * signs in with a person's own client, where the front end can.
 */
class DatabasePages(
    private val ledger: Ledger,
    /** What this device remembers of this database. */
    private val memory: Memory,
    private val ownCheck: OwnCheck,
    val cloud: CloudPages,
    /** The account that the app's own client signs in with. Null where it has none. */
    val account: CloudAccount?,
    val ownAccount: ((clientId: String, clientSecret: String) -> CloudAccount)? = null,
) {
    suspend fun card(): DatabaseCard =
        withContext(ioDispatcher) {
            val counts = StatusQueries(ledger.database).status().counts
            val ours =
                ledger.database.repositories.accounts
                    .snapshot()
                    .accounts
                    .count { it.own && it.comparison == null }
            val last = memory[LAST_CHECK]
            DatabaseCard(
                cloud.suggestedName(),
                sizeText(ledger.sizeBytes()),
                ledger.location,
                listOf(
                    "${counted(ours.toLong(), "account")} of ours",
                    counted(counts.transactions, "transaction"),
                    counted(counts.sources, "source"),
                ).joinToString("  ·  "),
                checkSays(last),
                last?.problems ?: 0,
            )
        }

    /** Null where the platform can't say what takes up space. */
    suspend fun space(): List<SpaceRow>? =
        withContext(ioDispatcher) {
            ledger.spaceUsed()?.map { [part, bytes] -> SpaceRow(label(part), sizeText(bytes)) }
        }

    suspend fun check() = withContext(ioDispatcher) { ownCheck.run() }

    /** Compacts the database, and says how much smaller it is. */
    suspend fun tidyUp(): String =
        withContext(ioDispatcher) {
            val before = ledger.sizeBytes()
            val failure = runCatchingCancellable { ledger.tidyUp() }.exceptionOrNull()
            if (failure != null) return@withContext failure.message ?: "It couldn't be tidied up"
            val freed = before - ledger.sizeBytes()
            if (freed <= 0) "Tidied up. It was as small as it can be" else "Tidied up. ${sizeText(freed)} smaller"
        }

    /** A copy of the whole database as a file's bytes, for a device that saves it with a dialog of its own. */
    suspend fun copy(): ByteArray = withContext(ioDispatcher) { ledger.image() }

    /** Writes a copy of the whole database to [location], which a person chose. */
    suspend fun saveCopy(location: String): SaveOutcome<Preview> =
        withContext(ioDispatcher) {
            val failure = runCatchingCancellable { ledger.saveCopy(location) }.exceptionOrNull()
            if (failure == null) SaveOutcome.Saved() else SaveOutcome.Refused(failure.message ?: "It couldn't be saved")
        }

    private fun checkSays(last: LastCheck?): String {
        if (last == null) return "The app's own check hasn't run"
        val day = dateText(last.day, withYear = false)
        val found = if (last.problems == 0) "nothing" else counted(last.problems.toLong(), "problem")
        return "The app's own check found $found, $day"
    }

    private fun label(part: SpacePart): String =
        when (part) {
            SpacePart.ORIGINALS -> "The original files"
            SpacePart.TRANSACTIONS -> "The transactions"
            SpacePart.HISTORY -> "The history"
            SpacePart.OTHER -> "The rest"
        }
}
