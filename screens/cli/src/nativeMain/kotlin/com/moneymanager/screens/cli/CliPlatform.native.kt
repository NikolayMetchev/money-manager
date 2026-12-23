package com.moneymanager.screens.cli

import com.moneymanager.core.db.FileLedgerStore
import com.moneymanager.core.db.LedgerStore
import com.moneymanager.localsettings.FileSettingsText
import com.moneymanager.localsettings.JsonLocalSettings
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.localsettings.defaultLocalSettingsPath

internal actual fun fileLedgerStore(): LedgerStore = FileLedgerStore()

internal actual fun systemLocalSettings(): LocalSettings = JsonLocalSettings(FileSettingsText(defaultLocalSettingsPath()))
