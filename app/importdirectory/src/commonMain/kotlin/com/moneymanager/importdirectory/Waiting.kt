package com.moneymanager.importdirectory

import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.csvimporter.FolderScanner
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.ACCOUNT_NOT_CHOSEN
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.Fact
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importer.createEntity
import com.moneymanager.importer.setFolderAccount
import com.moneymanager.query.FolderEntry
import com.moneymanager.tasks.TaskScope
import kotlin.time.Clock

/** Keeps that a file added by hand waits for its account, so that To do can ask for it when the report is gone. */
internal suspend fun LedgerDatabase.keepWaitingForAccount(question: Question) {
    if (question.folder != null || question.reason() != ACCOUNT_NOT_CHOSEN) return
    val source = read.filesQueries.fileByChecksum(question.sourceKey().value).awaitAsOneOrNull() ?: return
    transaction {
        write.filesQueries.awaitAccount(source)
        write.ledgerQueries.renewMark()
    }
}

/**
 * Reads the files of [folder] at [paths], which wait to be told which account they are for, as [account]'s. With
 * [directory], the whole of it is given that account, which is empty for the folder itself. Nothing is saved but the
 * setting, and the account that it names if there is none yet: one with no id is made by what the files add.
 */
suspend fun ImportRun.prepareFilesFor(
    scope: TaskScope,
    scanner: FolderScanner,
    folder: FolderEntry,
    paths: Set<String>,
    account: Pair<Long?, String>,
    directory: String? = null,
): Adding {
    val [id, name] = account
    if (directory != null) {
        val kept = id ?: database.createEntity(EntityKind.ACCOUNT, name, ChangeStamp(Clock.System.now(), device))
        database.setFolderAccount(folder.id, directory, kept)
    }
    var adding = prepareFolders(scope, scanner, listOf(folder), paths)
    // With the folder's account they are read already, and aren't asked about any more.
    for (question in adding.questions.filter { it.folder == folder.name && it.path in paths }) {
        adding = answer(adding, question, AccountRecord(listOf(Fact(name)), emptyList()))
    }
    return adding
}
