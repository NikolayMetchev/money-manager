package com.moneymanager.presenter.status

import com.moneymanager.remotestorage.sync.CloudLock
import com.moneymanager.remotestorage.sync.CloudState
import com.moneymanager.remotestorage.sync.CloudTrouble
import com.moneymanager.remotestorage.sync.CloudWord

/** What can be done from the line beside the database's name, and from the line above a page. */
enum class CloudOffer(
    val label: String,
) {
    UPLOAD("Upload"),
    LOOK("Look"),
    SIGN_IN("Sign in again"),
    DOWNLOAD("Download"),
    CHOOSE("Choose"),
    LOOK_AGAIN("Look again"),
}

/** How a database with a copy in the cloud stands, in words. */
data class CloudLines(
    val name: String,
    /** Such as "Uploaded". Null when the line above the page says it. */
    val word: String?,
    val offer: CloudOffer?,
    /** Why nothing can be changed, or null when it can. It can't be closed. */
    val lock: String?,
    val button: CloudOffer?,
)

fun cloudLines(state: CloudState): CloudLines {
    val word =
        when (state.word) {
            CloudWord.UPLOADED -> "Uploaded"
            CloudWord.NOT_UPLOADED -> "Not uploaded"
            CloudWord.NOT_CHECKED -> "Not checked"
            null -> null
        }
    val offer =
        when {
            state.lock != null -> null
            state.trouble == CloudTrouble.SIGN_IN_AGAIN -> CloudOffer.SIGN_IN
            state.word == CloudWord.NOT_UPLOADED -> CloudOffer.UPLOAD
            state.word == CloudWord.NOT_CHECKED -> CloudOffer.LOOK
            else -> null
        }
    val says =
        when (state.lock) {
            CloudLock.NEWER_COPY -> "A newer copy is in the cloud, so nothing can be changed here"
            CloudLock.BOTH_CHANGED -> "This database was changed here and on another device. Choose which to keep"
            CloudLock.UPLOADED_TWICE -> "Two devices uploaded this database without seeing each other. Choose which to keep"
            CloudLock.SEEN_BEFORE -> "A newer copy was in the cloud, so nothing can be changed here"
            CloudLock.DOWNLOADING -> "Being replaced by the copy in the cloud"
            null -> null
        }
    val button =
        when (state.lock) {
            CloudLock.NEWER_COPY -> CloudOffer.DOWNLOAD
            CloudLock.BOTH_CHANGED, CloudLock.UPLOADED_TWICE -> CloudOffer.CHOOSE
            CloudLock.SEEN_BEFORE -> CloudOffer.LOOK_AGAIN
            CloudLock.DOWNLOADING, null -> null
        }
    return CloudLines(state.name, word.takeIf { says == null }, offer, says, button)
}
