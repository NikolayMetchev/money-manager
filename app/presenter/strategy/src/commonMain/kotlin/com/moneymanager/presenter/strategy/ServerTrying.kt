package com.moneymanager.presenter.strategy

import com.moneymanager.apiimporter.ServerTry
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.CredentialVaultLockedException
import com.moneymanager.csvimporter.secretServers
import com.moneymanager.domain.model.rules.Strategy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/** A try of the server that is being set up or was made (docs/v2/design/ui/strategy-editor.md, "Trying the server"). */
data class TryState(
    /** The connection whose secrets are used. Null to type them for this try alone. */
    val connection: Long? = null,
    val typed: Map<String, String> = emptyMap(),
    /** Servers that the connection's secrets weren't given for, which sending agrees to. */
    val toAgree: Set<String> = emptySet(),
    val running: Boolean = false,
    val result: ServerTry? = null,
    val problem: String? = null,
)

/** What would be said before the first request: whose secrets go where. Null where there are none. */
fun Strategy.sendingSentence(connection: String?): String? {
    val secrets = api?.auth?.secrets.orEmpty()
    if (secrets.isEmpty()) return null
    val named = secrets.joinToString(", ")
    val whose = if (connection == null) "Your $named" else "$connection: $named"
    return "$whose will be sent to ${secretServers().joinToString(", ")}"
}

/** Tries the server for one editor, and gives its answers back as a sample. */
class ServerTrying internal constructor(
    private val pages: EditorPages,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<EditorState>,
    private val answered: (ServerTry) -> Unit,
) {
    /** Where the secrets of a connection are, which a try may have to ask to unlock. */
    val vault: CredentialVault? get() = pages.vault

    fun start() = state.update { it.copy(trying = TryState(connection = it.connections.firstOrNull()?.id)) }

    fun close() = state.update { it.copy(trying = null) }

    fun withConnection(connection: Long?) = change { copy(connection = connection, toAgree = emptySet(), problem = null) }

    fun type(
        secret: String,
        value: String,
    ) = change { copy(typed = typed + (secret to value)) }

    fun send() {
        val draft = state.value.draft ?: return
        val trying = state.value.trying ?: return
        if (trying.running) return
        change { copy(running = true, problem = null) }
        scope.launch {
            try {
                val connection = trying.connection
                val needs =
                    draft.api
                        ?.auth
                        ?.secrets
                        .orEmpty()
                if (connection != null && needs.isNotEmpty() && trying.toAgree.isEmpty()) {
                    val elsewhere = pages.serversToAgree(connection, draft)
                    if (elsewhere.isNotEmpty()) {
                        change { copy(toAgree = elsewhere, running = false) }
                        return@launch
                    }
                }
                val result = pages.tryServer(draft, connection.takeIf { needs.isNotEmpty() }, trying.typed, trying.toAgree)
                change { copy(result = result, running = false, toAgree = emptySet()) }
                answered(result)
            } catch (locked: CredentialVaultLockedException) {
                change { copy(running = false, problem = locked.message) }
            } catch (refusal: IllegalArgumentException) {
                change { copy(running = false, problem = refusal.message) }
            } catch (cancelled: CancellationException) {
                // It is an IllegalStateException, and has to get through.
                throw cancelled
            } catch (refusal: IllegalStateException) {
                change { copy(running = false, problem = refusal.message) }
            }
        }
    }

    private fun change(edit: TryState.() -> TryState) = state.update { current -> current.copy(trying = current.trying?.edit()) }
}
