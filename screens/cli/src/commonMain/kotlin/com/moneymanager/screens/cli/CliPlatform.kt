package com.moneymanager.screens.cli

import com.moneymanager.core.db.LedgerStore
import com.moneymanager.localsettings.LocalSettings
import kotlinx.io.files.Path

/** What differs between a real run and a test. */
internal class CliPlatform(
    val store: LedgerStore,
    /** Read only when a command needs them: `version` and `pdf-lines` touch nothing on the device. */
    val settings: () -> LocalSettings,
    val logFile: () -> Path?,
    val version: String = GeneratedVersion.VERSION,
) {
    companion object {
        fun system(): CliPlatform = CliPlatform(fileLedgerStore(), ::systemLocalSettings, ::defaultLogFile)
    }
}

internal expect fun fileLedgerStore(): LedgerStore

/** The settings file that the desktop app uses too, so that `mm` opens what was opened last. */
internal expect fun systemLocalSettings(): LocalSettings
