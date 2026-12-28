package com.moneymanager.importdirectory

/** What to do when saving a file would remove the one it took the place of, and transactions with it. */
enum class Replaced {
    /** Leave the new file out, and say so: a person is asked. */
    ASK,
    KEEP_BOTH,
    REMOVE_OLD,
}
