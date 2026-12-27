package com.moneymanager.presenter.parts

import com.moneymanager.archive.ArchiveDecryptionException
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.VaultState
import kotlinx.coroutines.CancellationException

/** What is asked when something needs the credentials file and it isn't open. */
sealed interface CredentialsQuestion {
    /** Why it is asked, in the words of what needs it. */
    val reason: String

    /** The file as it stands: where it is, or where a new one is offered. */
    val file: String

    data class Unlock(
        override val reason: String,
        override val file: String,
    ) : CredentialsQuestion

    data class Create(
        override val reason: String,
        override val file: String,
    ) : CredentialsQuestion
}

/** The question the vault waits on, if any. */
fun credentialsQuestion(
    reason: String?,
    state: VaultState,
): CredentialsQuestion? =
    when {
        reason == null -> null
        state is VaultState.Locked -> CredentialsQuestion.Unlock(reason, state.path)
        state is VaultState.NoFile -> CredentialsQuestion.Create(reason, state.path)
        else -> null
    }

/** Whether the answer can be given: a new password is typed twice. */
fun canAnswer(
    question: CredentialsQuestion,
    file: String,
    password: String,
    again: String,
): Boolean =
    password.isNotEmpty() &&
        file.isNotBlank() &&
        (question !is CredentialsQuestion.Create || password == again)

/** Opens or makes the file. Null when it is done, else what to say. */
@Suppress("TooGenericExceptionCaught")
suspend fun CredentialVault.answer(
    question: CredentialsQuestion,
    file: String,
    password: String,
): String? =
    try {
        when (question) {
            is CredentialsQuestion.Unlock -> unlock(password, file.trim())
            is CredentialsQuestion.Create -> create(file.trim(), password)
        }
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: ArchiveDecryptionException) {
        "That password doesn't open it"
    } catch (failure: Exception) {
        failure.message ?: "The file couldn't be opened"
    }
