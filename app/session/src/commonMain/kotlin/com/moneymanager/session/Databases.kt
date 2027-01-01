package com.moneymanager.session

import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.database.Ledger
import com.moneymanager.database.LedgerLockedException
import com.moneymanager.database.LedgerOpenException
import com.moneymanager.database.LedgerStore
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.RulesOpening
import com.moneymanager.importer.forgetKeptRecords
import com.moneymanager.importer.openForWriting
import com.moneymanager.importer.openWithoutWorking
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.tasks.Progress
import com.moneymanager.tasks.Steps
import com.moneymanager.tasks.step
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** The database opened last. Version 1 shares the settings file and has its own key. */
internal const val KEY_LAST_DATABASE = "v2.lastDatabase"

/** Every database this device has opened, the newest first. */
internal const val KEY_DATABASES = "v2.databases"

/** What there is to do when the app starts. */
sealed interface Startup {
    data class Open(
        val location: String,
    ) : Startup

    /** A location that was named, with nothing there yet. */
    data class Create(
        val location: String,
    ) : Startup

    /** A person has to choose. [gone] is the database opened last, when it is no longer there. */
    data class Choose(
        val gone: String?,
    ) : Startup
}

/** What has to happen around a database that is kept somewhere else as well, such as in the cloud. */
interface DatabaseHooks {
    /** Whether [beforeOpening] can bring a database that isn't there. */
    suspend fun canBring(location: String): Boolean = false

    /** Runs before the database at [location] is opened. A failure leaves what was open as it was. */
    suspend fun beforeOpening(
        location: String,
        onProgress: (Progress) -> Unit,
    ) = Unit

    /** Runs on a database that was just opened, before anything else sees it. A failure closes it again. */
    suspend fun afterOpening(ledger: Ledger) = Unit

    /** Runs while [ledger] is still open, before it is closed. A failure keeps it open. */
    suspend fun beforeClosing(ledger: Ledger) = Unit

    companion object {
        val NONE: DatabaseHooks = object : DatabaseHooks {}
    }
}

/**
 * The one database that is open, and the ones this device knows. Every front end opens, creates, switches and closes
 * through this. The device remembers which one was open, in [settings].
 */
class Databases(
    private val store: LedgerStore,
    private val settings: LocalSettings,
    private val hooks: DatabaseHooks = DatabaseHooks.NONE,
    private val rules: RulesCheck? = null,
) {
    private val turn = Mutex()
    private val opened = MutableStateFlow<Ledger?>(null)

    val current: StateFlow<Ledger?> = opened.asStateFlow()
    private val pending = MutableStateFlow<RulesReview?>(null)
    val rulesReview: StateFlow<RulesReview?> = pending.asStateFlow()
    private val progress = MutableStateFlow<Progress?>(null)

    /** What the check of the matching rules is doing, while it takes long enough to say. */
    val rulesProgress: StateFlow<Progress?> = progress.asStateFlow()
    private var checking: Job? = null

    /** [explicit] is a location a person named, which wins over the one opened last. */
    suspend fun startup(explicit: String? = null): Startup {
        val named = explicit?.let(store::canonical)
        if (named != null) return if (isThere(named)) Startup.Open(named) else Startup.Create(named)
        val last = settings.getString(KEY_LAST_DATABASE) ?: return Startup.Choose(gone = null)
        return if (isThere(last)) Startup.Open(last) else Startup.Choose(gone = last)
    }

    /** Switches to the database at [location], which has to be there. */
    suspend fun open(
        location: String,
        onProgress: (Progress) -> Unit = {},
    ): Ledger =
        switchTo(store.canonical(location)) { target ->
            hooks.beforeOpening(target, onProgress)
            if (!store.exists(target)) throw LedgerOpenException("There is no database at $target.")
        }

    /** Creates a database at [location], where there must be nothing yet, and switches to it. */
    suspend fun create(location: String): Ledger =
        switchTo(store.canonical(location)) { target ->
            if (isThere(target)) throw LedgerOpenException("There is already a database at $target.")
        }

    /**
     * Closes the open database, lets [change] replace its file, and opens what is then there. A [change] that fails has to
     * leave the file as it was: that is opened again.
     */
    suspend fun replaceOpen(change: suspend () -> Unit): Ledger =
        turn.withLock {
            val old = checkNotNull(opened.value) { "No database is open" }
            publish(null)
            old.close()
            forgetKeptRecords()
            try {
                change()
            } finally {
                // The app must not be left with no database because the change was stopped.
                withContext(NonCancellable) { publish(openHooked(old.location)) }
            }
            checkNotNull(opened.value)
        }

    private suspend fun openHooked(location: String): Opened {
        val ledger = step("Opening the database") { store.open(location) }
        var hooked = false
        try {
            step("Looking over the opened database") { hooks.afterOpening(ledger) }
            val opening =
                rules?.let {
                    ledger.lockForRules("Money Manager is checking the matching rules.")
                    // Working a large database out again takes a while, so it is left to the background: see [publish].
                    lockedBy(ledger) { ledger.databaseForRules.openWithoutWorking() }
                }
            hooked = true
            return Opened(ledger, opening)
        } finally {
            if (!hooked) ledger.close()
        }
    }

    suspend fun close() {
        turn.withLock {
            val ledger = opened.value ?: return@withLock
            hooks.beforeClosing(ledger)
            publish(null)
            ledger.close()
            forgetKeptRecords()
        }
    }

    /** A database of this device's list, which may not be where it was any more. */
    suspend fun listed(): List<KnownDatabase> =
        (rememberedIn(settings) + store.stored()).distinct().map { KnownDatabase(it, isThere(it), it == opened.value?.location) }

    /** Creates a database like [create] does, and lets [fill] write it before anything else sees it. */
    suspend fun create(
        location: String,
        fill: suspend (Ledger) -> Unit,
    ): Ledger {
        val at = store.canonical(location)
        if (isThere(at)) throw LedgerOpenException("There is already a database at $at.")
        var filled = false
        try {
            store.open(at).use { fill(it) }
            filled = true
        } finally {
            if (!filled) store.delete(at)
        }
        return open(at)
    }

    /** Takes a database off the list, and leaves its file. */
    suspend fun forget(location: String) {
        turn.withLock {
            val at = store.canonical(location)
            require(opened.value?.location != at) { "It is the database that is open" }
            write(rememberedIn(settings) - at)
        }
    }

    /** Deletes a database's file, after seeing that it is one of this app, and takes it off the list. */
    suspend fun delete(location: String) {
        val at = store.canonical(location)
        require(opened.value?.location != at) { "It is the database that is open" }
        if (store.exists(at)) {
            store.open(at).close()
            store.delete(at)
        }
        forget(at)
    }

    /** Puts the database found at [to] in the list, in the place of the one that was at [from]. */
    suspend fun relocate(
        from: String,
        to: String,
    ) {
        turn.withLock {
            val old = store.canonical(from)
            val new = store.canonical(to)
            if (!store.exists(new)) throw LedgerOpenException("There is no database at $new.")
            store.open(new).close()
            val list = rememberedIn(settings)
            write((list.map { if (it == old) new else it } + new).distinct())
        }
    }

    /** The databases that can be opened, the one opened last first. */
    suspend fun known(): List<String> {
        val remembered = rememberedIn(settings).filter { isThere(it) }
        return (remembered + store.stored()).distinct()
    }

    private suspend fun isThere(location: String) = store.exists(location) || hooks.canBring(location)

    // The new one is opened before the old one is closed, so that a failure leaves the old one usable.
    private suspend fun switchTo(
        location: String,
        prepare: suspend (String) -> Unit,
    ): Ledger =
        turn.withLock {
            val old = opened.value
            // Also for the one that is open: creating it again is refused.
            prepare(location)
            if (old?.location == location) return@withLock old
            val new = openHooked(location)
            var switched = false
            try {
                old?.let { hooks.beforeClosing(it) }
                switched = true
            } finally {
                if (!switched) new.ledger.close()
            }
            publish(new)
            old?.close()
            remember(new.ledger.location)
            new.ledger
        }

    /** Saves the preview only while it belongs to the current database and is still current. */
    suspend fun acceptRules(review: RulesReview) {
        turn.withLock {
            if (pending.value !== review) return
            val ledger = review.ledger
            ledger.externalWriteLock?.let { throw LedgerLockedException(it) }
            val result = review.opening.accept()
            if (result.status == RequestStatus.SAVED) {
                ledger.lockForRules(null)
                pending.value = null
            } else {
                val opening = checkRules(ledger, checkNotNull(rules)) ?: error("Review the report again after the write lock clears.")
                pending.value = review(ledger, opening)
                if (pending.value != null) error("The database changed. Review the updated report.")
            }
        }
    }

    private data class Opened(
        val ledger: Ledger,
        val rules: RulesOpening?,
    )

    private fun publish(open: Opened?) {
        checking?.cancel()
        checking = null
        val ledger = open?.ledger
        pending.value = open?.let { review(it.ledger, it.rules) }
        opened.value = ledger
        val check = rules ?: return
        if (open != null && open.rules == null) {
            checking =
                check.scope.launch(check.dispatcher) {
                    // A newer cloud copy can keep the local ledger read-only until the cloud lock clears.
                    runCatchingCancellable {
                        withContext(Steps { progress.value = it }) {
                            while (true) {
                                open.ledger.externalWriteLocks.first { it == null }
                                if (finishRulesCheck(open.ledger, check)) break
                            }
                        }
                    }.onFailure { failure ->
                        open.ledger
                            .lockForRules(
                                "Couldn't check the matching rules. Reopen the database to try again. ${failure.message.orEmpty()}",
                            )
                    }
                    progress.value = null
                }
        }
    }

    /** Completes a check that was deferred at opening, if the cloud lock has since cleared. */
    suspend fun finishRulesCheck(ledger: Ledger) {
        rules?.let { finishRulesCheck(ledger, it) }
    }

    private suspend fun finishRulesCheck(
        ledger: Ledger,
        check: RulesCheck,
    ): Boolean =
        turn.withLock {
            if (opened.value !== ledger || checking == null) return@withLock true
            if (ledger.externalWriteLock != null) return@withLock false
            val opening = checkRules(ledger, check) ?: return@withLock false
            pending.value = review(ledger, opening)
            checking = null
            true
        }

    private fun review(
        ledger: Ledger,
        opening: RulesOpening?,
    ): RulesReview? = (opening as? RulesOpening.Improved)?.let { RulesReview(ledger, it) }

    private suspend fun checkRules(
        ledger: Ledger,
        check: RulesCheck,
    ): RulesOpening? = lockedBy(ledger) { ledger.databaseForRules.openForWriting(check.appVersion, check.stamp()) }

    /** Locks [ledger] as [find] says, or leaves it as it is when that doesn't say yet. */
    private suspend fun lockedBy(
        ledger: Ledger,
        find: suspend () -> RulesOpening?,
    ): RulesOpening? {
        val opening =
            try {
                find()
            } catch (_: LedgerLockedException) {
                null
            } ?: return null
        ledger.lockForRules(
            when (opening) {
                RulesOpening.Ready -> null
                is RulesOpening.Improved -> REVIEW_RULES
                is RulesOpening.TooOld -> UPDATE_APP
            },
        )
        return opening
    }

    private fun remember(location: String) {
        settings.putString(KEY_LAST_DATABASE, location)
        write(listOf(location) + (rememberedIn(settings) - location))
    }

    private fun write(list: List<String>) {
        settings.putString(KEY_DATABASES, Json.encodeToString(locations, list))
    }
}

/** One database of this device's list. */
data class KnownDatabase(
    val location: String,
    val isThere: Boolean,
    val isOpen: Boolean,
)

private val locations = ListSerializer(String.serializer())

private fun rememberedIn(settings: LocalSettings): List<String> {
    val json = settings.getString(KEY_DATABASES) ?: return emptyList()
    return try {
        Json.decodeFromString(locations, json)
    } catch (_: IllegalArgumentException) {
        emptyList()
    }
}

/** Lists a database that was written but not opened with the ones that this device knows, after those there already. */
fun rememberDatabase(
    settings: LocalSettings,
    location: String,
) {
    settings.putString(KEY_DATABASES, Json.encodeToString(locations, rememberedIn(settings) - location + location))
}
