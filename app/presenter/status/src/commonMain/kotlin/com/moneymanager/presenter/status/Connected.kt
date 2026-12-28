package com.moneymanager.presenter.status

import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.database.Ledger
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.remotestorage.sync.CloudNameTaken
import com.moneymanager.tasks.Progress

/** What became of a try to keep a copy in the cloud. */
sealed interface Connected {
    data object Done : Connected

    /** The name is taken: open that one instead, use another, or write over it. */
    data object NameTaken : Connected

    data class Failed(
        val says: String,
    ) : Connected
}

/** [CloudDatabases.connect], with what went wrong in words. */
suspend fun CloudDatabases.keepCopy(
    ledger: Ledger,
    account: CloudAccount,
    name: String,
    password: String,
    replace: Boolean = false,
    onProgress: (Progress) -> Unit = {},
): Connected {
    val failure =
        runCatchingCancellable { connect(ledger, account, name.trim(), password, replace, onProgress) }
            .exceptionOrNull() ?: return Connected.Done
    return if (failure is CloudNameTaken) Connected.NameTaken else Connected.Failed(failure.message ?: "The copy couldn't be kept")
}

/** What a database is called when nothing else names it: its file, without what says that it is one. */
fun databaseName(location: String): String = location.substringAfterLast('/').substringAfterLast('\\').removeSuffix(".db")
