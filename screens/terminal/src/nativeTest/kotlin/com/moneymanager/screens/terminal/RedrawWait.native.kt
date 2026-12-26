package com.moneymanager.screens.terminal

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

// A native runner, Windows and macOS above all, redraws too slowly for less.
internal actual val redrawWait: Duration = 200.milliseconds
