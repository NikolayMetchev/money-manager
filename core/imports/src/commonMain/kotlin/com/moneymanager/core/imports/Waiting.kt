package com.moneymanager.core.imports

import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.setFolderAccount
import com.moneymanager.core.model.ACCOUNT_NOT_CHOSEN
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.Fact
import com.moneymanager.core.queries.FolderEntry
import com.moneymanager.core.strategy.FolderScanner
import com.moneymanager.tasks.TaskScope

/** Keeps that a file added by hand waits for its account, so that To do can ask for it when the report is gone. */
internal suspend fun MoneyManagerDatabase.keepWaitingForAccount(question: Question) {
    if (question.folder != null || question.reason() != ACCOUNT_NOT_CHOSEN) return
    val source = filesQueries.fileByChecksum(question.sourceKey().value).awaitAsOneOrNull() ?: return
    transaction {
        filesQueries.awaitAccount(source)
        ledgerQueries.renewMark()
    }
}

/**
 * Reads the files of [folder] at [paths], which wait to be told which account they are for, as [account]'s. With
 * [directory], the whole of it is given that account, which is empty for the folder itself. Nothing is saved but the
 * setting.
 */
suspend fun ImportRun.prepareFilesFor(
    scope: TaskScope,
    scanner: FolderScanner,
    folder: FolderEntry,
    paths: Set<String>,
    account: Pair<Long, String>,
    directory: String? = null,
): Adding {
    val [id, name] = account
    if (directory != null) {
        database.setFolderAccount(folder.id, directory, id)
    }
    var adding = prepareFolders(scope, scanner, listOf(folder), paths)
    // With the folder's account they are read already, and aren't asked about any more.
    for (question in adding.questions.filter { it.folder == folder.name && it.path in paths }) {
        adding = answer(adding, question, AccountRecord(listOf(Fact(name)), emptyList()))
    }
    return adding
}
