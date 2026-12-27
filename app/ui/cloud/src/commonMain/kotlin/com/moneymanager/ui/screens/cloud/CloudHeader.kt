package com.moneymanager.ui.screens.cloud

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.status.CloudDone
import com.moneymanager.presenter.status.CloudLines
import com.moneymanager.presenter.status.CloudOffer
import com.moneymanager.presenter.status.CloudPages
import com.moneymanager.presenter.status.cloudLines
import com.moneymanager.remotestorage.sync.CloudTrouble
import com.moneymanager.ui.components.AppDialog
import com.moneymanager.ui.components.CredentialsPrompt
import com.moneymanager.ui.components.Form
import com.moneymanager.ui.components.Icon
import com.moneymanager.ui.components.PasswordInput
import com.moneymanager.ui.components.PrimaryButton
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.Symbol
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.hours
import kotlin.time.TimeSource

/** After this long in the background, the cloud is looked at again. */
private val STALE = 1.hours

/**
 * The line above every page of a database that has a copy in the cloud: how it stands beside its name, and why nothing
 * can be changed. Nothing is drawn for a database without a copy. It looks when the database is opened, and when the app
 * comes back to the front after an hour.
 */
@Composable
fun CloudHeader(
    pages: CloudPages,
    vault: CredentialVault,
) {
    val state by pages.status().collectAsState(null)
    val acting = rememberCloudActing(pages, vault)
    val focused = LocalWindowInfo.current.isWindowFocused
    var looked by remember { mutableStateOf<TimeSource.Monotonic.ValueTimeMark?>(null) }

    LaunchedEffect(focused) {
        val stale = looked?.let { it.elapsedNow() >= STALE } ?: true
        if (focused && stale) {
            looked = TimeSource.Monotonic.markNow()
            val seen = pages.look() ?: return@LaunchedEffect
            // The sign-in is in the credentials file, so opening such a database asks for its password, once.
            if (seen.trouble == CloudTrouble.CREDENTIALS_LOCKED) {
                acting.look()
            }
        }
    }

    val lines = state?.let(::cloudLines) ?: return
    CloudBar(lines, acting.busy, acting.failed, acting::start)
    acting.Questions()
}

/** What the offers of a database with a copy in the cloud do, with what they ask. The header and Set-up share it. */
class CloudActing internal constructor(
    private val pages: CloudPages,
    private val vault: CredentialVault,
    private val scope: CoroutineScope,
) {
    var busy by mutableStateOf<String?>(null)
        private set
    var failed by mutableStateOf<String?>(null)
        private set
    private var choosing by mutableStateOf(false)
    private var password by mutableStateOf<CloudOffer?>(null)
    private var wrong by mutableStateOf(false)

    /** Looks, which signs in if need be. */
    internal suspend fun look() {
        busy = "Looking in the cloud"
        pages.check()
        busy = null
    }

    private fun run(
        what: String,
        work: suspend () -> CloudDone,
    ) {
        busy = what
        failed = null
        scope.launch {
            when (val done = work()) {
                CloudDone.Done -> {
                    wrong = false
                    password = null
                }

                CloudDone.WrongPassword -> {
                    wrong = true
                }

                CloudDone.Choose -> {
                    password = null
                    choosing = true
                }

                is CloudDone.Failed -> {
                    password = null
                    failed = done.says
                }
            }
            busy = null
        }
    }

    fun start(offer: CloudOffer) {
        when (offer) {
            CloudOffer.UPLOAD, CloudOffer.DOWNLOAD -> {
                if (pages.needsPassword()) {
                    password = offer
                } else {
                    run(offer.label) { if (offer == CloudOffer.UPLOAD) pages.upload() else pages.download() }
                }
            }

            CloudOffer.CHOOSE -> {
                choosing = true
            }

            CloudOffer.LOOK, CloudOffer.LOOK_AGAIN, CloudOffer.SIGN_IN -> {
                run("Looking in the cloud") { pages.check()?.let(CloudDone::Failed) ?: CloudDone.Done }
            }
        }
    }

    /** The dialogs that an offer opens. Draw them once, wherever [start] is called from. */
    @Composable
    fun Questions() {
        if (busy != null) CredentialsPrompt(vault)
        password?.let { offer ->
            PasswordDialog(offer.label, wrong, onClose = {
                password = null
                wrong = false
            }) { typed ->
                run(offer.label) { if (offer == CloudOffer.UPLOAD) pages.upload(typed) else pages.download(typed) }
            }
        }
        if (choosing) TwoCopiesDialog(pages) { choosing = false }
    }
}

@Composable
fun rememberCloudActing(
    pages: CloudPages,
    vault: CredentialVault,
): CloudActing {
    val scope = rememberCoroutineScope()
    return remember(pages, vault) { CloudActing(pages, vault, scope) }
}

@Composable
private fun CloudBar(
    lines: CloudLines,
    busy: String?,
    failed: String?,
    start: (CloudOffer) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
            Arrangement.spacedBy(10.dp, Alignment.End),
            Alignment.CenterVertically,
        ) {
            Words(lines.name, style = Theme.type.small, color = Theme.colours.quiet)
            val says = busy?.let { "$it…" } ?: lines.word
            if (says != null) Words(says, style = Theme.type.small)
            lines.offer?.let { offer -> TextAction(PageAction(offer.label, busy == null) { start(offer) }) }
        }
        failed?.let { Words(it, Modifier.padding(horizontal = 20.dp), Theme.type.small, Theme.colours.wrong) }
        lines.lock?.let { lock ->
            Rule()
            Row(
                Modifier.fillMaxWidth().background(Theme.colours.wrongSheet).padding(horizontal = 20.dp, vertical = 8.dp),
                Arrangement.spacedBy(10.dp),
                Alignment.CenterVertically,
            ) {
                Symbol(Icon.WARNING, Theme.colours.wrong)
                Words(lock, Modifier.weight(1f))
                lines.button?.let { offer -> PrimaryButton(PageAction(offer.label, busy == null) { start(offer) }) }
            }
        }
        Rule()
    }
}

/** Asks for the password of the copy, which is tried before anything is done. */
@Composable
private fun PasswordDialog(
    title: String,
    wrong: Boolean,
    onClose: () -> Unit,
    onPassword: (String) -> Unit,
) {
    var typed by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AppDialog(title, onDismiss = onClose) {
        Form(PageAction(title, typed.isNotEmpty()) { onPassword(typed) }, onClose) {
            PasswordInput(
                typed,
                { typed = it },
                "Password of the copy",
                focusRequester = focus,
                error = "That password doesn't open it".takeIf { wrong },
            )
        }
    }
}
