package com.moneymanager.localsettings

/**
 * Small cross-platform key/value store for app-level preferences that must live OUTSIDE any
 * money-manager database. Two things need this today: which database to open at startup (the
 * setting cannot be stored inside a database it is meant to select) and the directory last used
 * by a file dialog. Backed by [JsonLocalSettings] on desktop JVM and native (one file they share) and by
 * SharedPreferences on Android.
 */
interface LocalSettings {
    fun getString(key: String): String?

    fun putString(
        key: String,
        value: String,
    )

    fun remove(key: String)
}

/** Most recently opened database location (absolute path on JVM, database name on Android). */
const val KEY_LAST_DATABASE: String = "lastDatabase"

/** Directory last used in a file open/save dialog, so subsequent dialogs reopen there. */
const val KEY_LAST_DIRECTORY: String = "lastDirectory"

/** zlib level (1 fastest … 9 smallest) a database upload is compressed at; absent means the archive default. */
const val KEY_ARCHIVE_COMPRESSION_LEVEL: String = "archiveCompressionLevel"
