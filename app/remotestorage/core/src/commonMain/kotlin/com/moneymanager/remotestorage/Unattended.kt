package com.moneymanager.remotestorage

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

private object Unattended : AbstractCoroutineContextElement(UnattendedKey)

private object UnattendedKey : CoroutineContext.Key<Unattended>

/**
 * Runs [block] without asking a person anything: no browser is opened and no password is asked. Whatever would have asked
 * fails with [NeedsPerson] instead. It holds for everything [block] calls, however deep.
 */
suspend fun <T> unattended(block: suspend () -> T): T = withContext(Unattended) { block() }

/** Whether this runs inside [unattended], where a backend must not ask anything. */
suspend fun isUnattended(): Boolean = currentCoroutineContext()[UnattendedKey] != null

/** An [unattended] call needed a person. */
class NeedsPerson(
    val what: What,
) : RemoteStorageException("A person is needed: $what") {
    enum class What {
        /** The password of the file that the sign-in is kept in. */
        CREDENTIALS_PASSWORD,

        /** Signing in, or signing in again. */
        SIGN_IN,
    }
}
