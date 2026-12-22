package com.moneymanager.screens.cli

import co.touchlab.kermit.Logger
import com.moneymanager.archive.ArchiveDecryptionException
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.UnlockRequest
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.terminal.Prompter
import kotlinx.coroutines.flow.filterNotNull

private val logger = Logger.withTag("VaultUnlocker")

/**
 * Answers [CredentialVault.unlockRequest] for the life of a command: without it, whatever needs a secret would wait for
 * ever. A locked file is opened with the password given up front or a prompt, and a database with no file yet is offered
 * one. Anything else cancels the request.
 */
internal class VaultUnlocker(
    private val vault: CredentialVault,
    private val console: Console,
    private val prompter: Prompter = console,
) {
    suspend fun answerRequests() {
        vault.unlockRequest.filterNotNull().collect { request ->
            val answered =
                when (val state = vault.state.value) {
                    is VaultState.Locked -> unlock(state.path, request)
                    is VaultState.NoFile -> create(state.path, request)
                    is VaultState.Unlocked, VaultState.Unbound -> false
                }
            if (!answered) vault.cancelUnlockRequest()
        }
    }

    private suspend fun unlock(
        path: String,
        request: UnlockRequest,
    ): Boolean {
        console.suppliedVaultPassword()?.let { supplied ->
            return tryUnlock(supplied, path).also { if (!it) prompter.error("The password of the credentials file is wrong ($path).") }
        }
        if (!prompter.interactive) {
            prompter.error(
                "${request.reason}: the credentials file is locked. Pass --vault-password-stdin or set ${Console.VAULT_PASSWORD_ENV}.",
            )
            return false
        }
        prompter.error("${request.reason}: unlock the credentials file at $path.")
        repeat(Console.MAX_ATTEMPTS) {
            val password = prompter.secret("Password of the credentials file") ?: return false
            if (tryUnlock(password, path)) return true
            prompter.error("Wrong password.")
        }
        return false
    }

    private suspend fun tryUnlock(
        password: String,
        path: String,
    ): Boolean =
        try {
            vault.unlock(password, path)
            true
        } catch (wrong: ArchiveDecryptionException) {
            logger.w { "Unlocking the credentials file failed: ${wrong.message}" }
            false
        }

    private suspend fun create(
        defaultPath: String,
        request: UnlockRequest,
    ): Boolean {
        if (!prompter.interactive) {
            prompter.error("${request.reason}: there is no credentials file yet. Run mm in a terminal to create one.")
            return false
        }
        prompter.error("${request.reason}: there is no credentials file yet.")
        if (!prompter.confirm("Create one", default = true)) return false
        val path = prompter.text("Credentials file", defaultPath) ?: return false
        val password = console.suppliedVaultPassword() ?: newPassword() ?: return false
        return runCatchingCancellable { vault.create(path, password) }
            .onFailure { prompter.error("Couldn't create the credentials file: ${it.message}") }
            .isSuccess
    }

    private suspend fun newPassword(): String? {
        repeat(Console.MAX_ATTEMPTS) {
            val first = prompter.secret("New password for the credentials file") ?: return null
            if (prompter.secret("Repeat the password") == first) return first
            prompter.error("The passwords don't match.")
        }
        return null
    }
}
