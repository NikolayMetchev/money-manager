package com.moneymanager.core.engine

import kotlinx.coroutines.currentCoroutineContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * What the last change of a request worked out, for its report to read rather than work it all out again. Every write starts
 * a change, which forgets it, and only working out everything after the change's records are written keeps it.
 */
internal class WorkedOutReuse : AbstractCoroutineContextElement(Key) {
    var last: WorkedOut? = null

    companion object Key : CoroutineContext.Key<WorkedOutReuse>
}

internal suspend fun forgetWorkedOut() {
    currentCoroutineContext()[WorkedOutReuse]?.last = null
}

internal suspend fun keepWorkedOut(worked: WorkedOut) {
    currentCoroutineContext()[WorkedOutReuse]?.last = worked
}

internal suspend fun keptWorkedOut(): WorkedOut? = currentCoroutineContext()[WorkedOutReuse]?.last
