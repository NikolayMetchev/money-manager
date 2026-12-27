package com.moneymanager.cli

import com.moneymanager.database.FileLedgerStore
import com.moneymanager.database.LedgerStore
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.localsettings.desktopLocalSettings

internal actual fun fileLedgerStore(): LedgerStore = FileLedgerStore()

internal actual fun systemLocalSettings(): LocalSettings = desktopLocalSettings
