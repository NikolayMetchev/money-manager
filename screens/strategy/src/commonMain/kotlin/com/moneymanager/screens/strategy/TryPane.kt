package com.moneymanager.screens.strategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.core.strategy.ServerTry
import com.moneymanager.core.strategy.TriedCall
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.strategy.EditorSession
import com.moneymanager.pages.strategy.EditorState
import com.moneymanager.pages.strategy.TryState
import com.moneymanager.pages.strategy.inWords
import com.moneymanager.pages.strategy.sendingSentence
import com.moneymanager.screens.parts.CredentialsPrompt
import com.moneymanager.screens.parts.DownloadNotice
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.PasswordInput
import com.moneymanager.screens.parts.PrimaryButton
import com.moneymanager.screens.parts.Rule
import com.moneymanager.screens.parts.Section
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.Words

/** How much of an answer is shown: the sample has all of it. */
private const val SHOWN = 2_000

/** One page of each request, sent to see what the server answers. Nothing is stored. */
@Composable
internal fun TryPane(
    state: EditorState,
    trying: TryState,
    session: EditorSession,
) {
    val draft = state.draft ?: return
    val needs =
        draft.api
            ?.auth
            ?.secrets
            .orEmpty()
    val server = session.server
    val vault: CredentialVault? = server.vault
    // A connection's secrets may have to be unlocked before the try goes on.
    vault?.let { CredentialsPrompt(it) }
    PageColumn(Modifier.fillMaxSize()) {
        Heading("Try the server")
        DownloadNotice()
        Quiet("One page of each request is sent. Nothing is stored, and no record is made. The provider counts the requests.")
        if (needs.isNotEmpty()) {
            val chosen = state.connections.firstOrNull { it.id == trying.connection }
            if (state.connections.isNotEmpty()) {
                OneOf(
                    "With the secrets of",
                    state.connections.map { it.id } + null,
                    trying.connection,
                    { id -> state.connections.firstOrNull { it.id == id }?.name ?: "none: typed here" },
                    server::withConnection,
                )
            }
            if (chosen == null) {
                needs.forEach { secret ->
                    PasswordInput(trying.typed[secret].orEmpty(), { server.type(secret, it) }, secret)
                }
                Quiet("They are kept in memory for this try only.")
            }
            draft.sendingSentence(chosen?.name)?.let { Words(it, color = Theme.colours.doubt) }
        }
        if (trying.toAgree.isNotEmpty()) {
            Words(
                "The secrets weren't given for ${trying.toAgree.joinToString()}. Send them there only if you trust it.",
                color = Theme.colours.wrong,
            )
        }
        trying.problem?.let { Words(it, color = Theme.colours.wrong) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            PrimaryButton(
                PageAction(
                    when {
                        trying.running -> "Asking…"
                        trying.toAgree.isNotEmpty() -> "Agree and send"
                        else -> "Send"
                    },
                    enabled = !trying.running && state.problems.isEmpty(),
                    run = server::send,
                ),
            )
            TextAction(PageAction("Close", run = server::close))
        }
        if (state.problems.isNotEmpty()) Quiet("The strategy has ${state.problems.size} things to fix first.")
        trying.result?.let { Answers(it) }
    }
}

@Composable
private fun Answers(result: ServerTry) {
    Section("Answers", Modifier.padding(top = 14.dp)) {
        result.errors.forEach { Words(it, color = Theme.colours.wrong) }
        result.failed.forEach { [request, conditions] ->
            conditions.forEach { Words("$request didn't work: ${it.inWords()} didn't hold", color = Theme.colours.wrong) }
        }
        result.items.forEach { [request, items] -> Quiet("$request: ${items.size} ${if (items.size == 1) "item" else "items"}") }
        result.calls.forEach { Call(it) }
    }
}

@Composable
private fun Call(call: TriedCall) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(2.dp)) {
        Words("${call.request}: ${call.method} ${call.url}", style = Theme.type.name)
        call.headers.forEach { [name, value] -> Quiet("$name: $value") }
        call.body?.let { Quiet("Body: $it") }
        call.signed?.let { Quiet("Signed: $it") }
        Words("Answer: ${call.status ?: "none"}", style = Theme.type.small)
        Words(call.answer.take(SHOWN) + if (call.answer.length > SHOWN) "…" else "", style = Theme.type.small)
        Rule()
    }
}
