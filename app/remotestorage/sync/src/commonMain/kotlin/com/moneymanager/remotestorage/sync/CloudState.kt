package com.moneymanager.remotestorage.sync

/** The word beside the database's name (design/ui/wizard.md). */
enum class CloudWord {
    /** The cloud has it as it is. */
    UPLOADED,

    /** There are changes here that the cloud hasn't. */
    NOT_UPLOADED,

    /** The cloud hasn't been looked at since the database was opened. */
    NOT_CHECKED,
}

/** Why nothing can be changed. */
enum class CloudLock {
    /** Only the cloud changed. */
    NEWER_COPY,

    /** Changed here and on another device. */
    BOTH_CHANGED,

    /** Two devices uploaded without seeing each other. */
    UPLOADED_TWICE,

    /** A newer copy was seen before, and the cloud hasn't been looked at since. */
    SEEN_BEFORE,

    /** The database is being replaced by the copy in the cloud. */
    DOWNLOADING,
}

/** Why the last look at the cloud told nothing. */
enum class CloudTrouble {
    /** The sign-in is in the credentials file, which is locked. */
    CREDENTIALS_LOCKED,

    /** Not signed in, or the sign-in isn't accepted any more. */
    SIGN_IN_AGAIN,
    UNREACHABLE,
}

/** How the open database and its copy in the cloud stand, as far as is known without asking the cloud again. */
data class CloudState(
    val location: String,
    /** The database's name in the cloud. */
    val name: String,
    /** There are changes here since the two last agreed. */
    val changed: Boolean,
    /** When and at which change the two last agreed. */
    val agreed: Agreed?,
    /**
     * How things stand with the copies that the cloud was last seen to hold, worked out again after every save. Null when
     * it hasn't been looked at since the database was opened.
     */
    val comparison: Comparison?,
    val lock: CloudLock?,
    val trouble: CloudTrouble?,
) {
    /** Null when a newer copy is in the cloud and nothing changed here: [lock] says that. */
    val word: CloudWord?
        get() =
            when (comparison?.standing) {
                null -> if (changed) CloudWord.NOT_UPLOADED else CloudWord.NOT_CHECKED
                Standing.SAME -> CloudWord.UPLOADED
                Standing.UPLOAD, Standing.BOTH_CHANGED -> CloudWord.NOT_UPLOADED
                Standing.DOWNLOAD -> null
            }
}
