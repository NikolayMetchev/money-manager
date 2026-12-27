package com.moneymanager.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.setup.SharedItem
import com.moneymanager.presenter.setup.SharingPage
import com.moneymanager.presenter.setup.SharingPages
import com.moneymanager.presenter.setup.Synced
import com.moneymanager.strategycatalog.KeepSide
import com.moneymanager.ui.components.AppDialog
import com.moneymanager.ui.components.CredentialsPrompt
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.Loading
import com.moneymanager.ui.components.Problem
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import kotlinx.coroutines.launch

/**
 * Sharing strategies between a person's databases: what differs, turning it on or off and syncing. It is Set-up's and the
 * wizard's. [onSynced] is called when strategies may have changed.
 */
@Composable
fun SharingContent(
    pages: SharingPages,
    vault: CredentialVault?,
    onSynced: () -> Unit,
) {
    if (!pages.available) return
    var attempt by remember { mutableStateOf(0) }
    var working by remember { mutableStateOf<String?>(null) }
    var said by remember { mutableStateOf<Synced?>(null) }
    var comparing by remember { mutableStateOf<SharedItem?>(null) }
    val page by produceState<SharingPage?>(null, attempt) { value = pages.page() }
    val scope = rememberCoroutineScope()

    fun work(
        what: String,
        run: suspend () -> Synced,
    ) {
        working = what
        said = null
        scope.launch {
            said = run()
            working = null
            attempt++
            onSynced()
        }
    }
    vault?.let { CredentialsPrompt(it) }
    val shown = page ?: return Loading(what = "Reading the shared strategies")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (shown.differing.isNotEmpty()) {
            Section("Differ from the shared ones") {
                shown.differing.forEach { item ->
                    ListRow(
                        item.name,
                        about = item.says,
                        standing = Standing.DIFFERS,
                        note = if (item.conflict) "Compare" else "",
                        onClick = if (item.conflict) ({ comparing = item }) else null,
                    )
                }
            }
        }
        working?.let { Loading(what = it) }
        said?.let { if (it.failed) Problem(it.says) else Remark(it.says) }
        shown.problem?.let { Problem(it, retry = PageAction("Sign in again", writes = true) { work("Signing in", pages::signIn) }) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (shown.on) {
                Remark("Sharing with other devices: on, through ${shown.through}")
                TextAction(PageAction("Sync", working == null, writes = true) { work("Syncing") { pages.sync() } })
                TextAction(
                    PageAction("Turn off", working == null) {
                        pages.turnOff()
                        said = null
                        attempt++
                    },
                )
            } else {
                Remark("Strategies aren't shared with your other devices")
                TextAction(
                    PageAction("Bring my strategies from ${shown.through}", working == null, writes = true) {
                        work("Signing in", pages::turnOn)
                    },
                )
            }
        }
    }
    comparing?.let { item ->
        AppDialog(item.name, onDismiss = { comparing = null }) {
            Remark("Changed here and in the folder since they were last the same")
            Differences(item.parts, there = "In the folder")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TextAction(
                    PageAction("Keep this one", writes = true) {
                        comparing = null
                        work("Syncing") { pages.sync(mapOf(item.name to KeepSide.HERE)) }
                    },
                )
                TextAction(
                    PageAction("Take that one", writes = true) {
                        comparing = null
                        work("Syncing") { pages.sync(mapOf(item.name to KeepSide.THERE)) }
                    },
                )
                TextAction(PageAction("Cancel") { comparing = null })
            }
        }
    }
}
