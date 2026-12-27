package com.moneymanager.tui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.jakewharton.mosaic.layout.KeyEvent
import com.jakewharton.mosaic.ui.Color
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.presenter.status.cloudLines
import com.moneymanager.remotestorage.sync.ChangesNotInCloud
import com.moneymanager.remotestorage.sync.CloudState
import com.moneymanager.remotestorage.sync.UploadResult

internal val SET_UP_KEYS =
    listOf(
        KeyBinding("c", "Look at the copy in the cloud"),
        KeyBinding("u  d", "Upload or download the database"),
        KeyBinding("v", "Unlock or lock the credentials file"),
    )

@Composable
internal fun SetUpPlace(scope: PlaceScope) {
    val opened = scope.session.opened
    val cloudStatus by opened.cloud.status(opened.databases).collectAsState(initial = null as CloudState?)
    val vaultState by opened.vault.state.collectAsState()
    val ledger = scope.pages.ledger
    val width = scope.width
    val cursor = scope.session.setUpCursor
    val home = read(ledger, vaultState) { scope.pages.setupPages.home() }
    val lines =
        buildList {
            add(heading("Database"))
            wrap(ledger.location, width).forEach { add(Line(it)) }
            add(heading("Cloud copy"))
            val state = cloudStatus
            if (state == null) {
                add(Line("It has none. The app can make one."))
            } else {
                val words = cloudLines(state)
                add(Line(listOfNotNull(words.name, words.word, words.lock).joinToString(" · ")))
                if (words.lock != null) add(Line("d downloads it", color = Color.Yellow))
                if (state.trouble != null) add(note("The cloud couldn't be looked at"))
            }
            add(heading("Credentials file"))
            val path =
                when (val vault = vaultState) {
                    VaultState.Unbound -> "None"
                    is VaultState.NoFile -> "None yet: v makes one at ${vault.path}"
                    is VaultState.Locked -> "Locked: ${vault.path}"
                    is VaultState.Unlocked -> "Unlocked: ${vault.path}"
                }
            wrap(path, width).forEach { add(Line(it)) }
            add(heading("Set up"))
            home.value?.forEach { row ->
                add(
                    Line(
                        columns("  ${row.label}", row.says, width),
                        key = row.label,
                        color = if (row.attention) Color.Yellow else Color.Unspecified,
                        open = {
                            scope.session.open(row.ref)
                        },
                    ),
                )
            }
            add(Line("Run the setup wizard", key = "wizard", open = { scope.session.open(WizardRef) }))
        }

    fun inCloud(block: suspend () -> Unit) {
        if (opened.cloud.binding(ledger.location) == null) {
            scope.prompter.warn("This database has no copy in the cloud")
        } else {
            scope.act {
                opened.unlockCloud()
                block()
            }
        }
    }

    fun keys(event: KeyEvent): Boolean {
        when (event.key) {
            "c" -> {
                inCloud { opened.cloud.check(ledger) }
            }

            "u" -> {
                inCloud {
                    val first = opened.cloud.upload(ledger)
                    if (first is UploadResult.Refused &&
                        scope.prompter.confirm("The cloud has a copy that this device never saw. Write over it", default = false)
                    ) {
                        val _ =
                            opened.cloud.upload(
                                ledger,
                                first.comparison.copies
                                    .map { it.mark }
                                    .toSet(),
                            )
                    }
                }
            }

            "d" -> {
                inCloud {
                    try {
                        val _ = opened.cloud.download(opened.databases)
                    } catch (expected: ChangesNotInCloud) {
                        if (scope.prompter.confirm("Set aside the changes here that are not in the cloud", default = false)) {
                            val _ = opened.cloud.download(opened.databases, discardChanges = true)
                        }
                    }
                }
            }

            "v" -> {
                scope.act {
                    if (opened.vault.state.value is VaultState.Unlocked) {
                        opened.vault.lock()
                    } else {
                        opened.vault.requireUnlocked("Unlock the credentials file")
                    }
                }
            }

            else -> {
                return false
            }
        }
        return true
    }

    Page(listOf(heading(columns("Set-up", "", width))), lines, cursor, width, scope.height, ::keys)
}
