package com.moneymanager.core.engine

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * What the last change of a request worked out, for its report to read rather than work it all out again. Every write starts
 * a change, which forgets it, and only working out everything after the change's records are written keeps it.
 */
internal class WorkedOutReuse : AbstractCoroutineContextElement(Key) {
    var last: WorkedOut? = null

    companion object Key : CoroutineContext.Key<WorkedOutReuse>
}

internal suspend fun forgetWorkedOut() {
    coroutineContext[WorkedOutReuse]?.last = null
}

internal suspend fun keepWorkedOut(worked: WorkedOut) {
    coroutineContext[WorkedOutReuse]?.last = worked
}

internal suspend fun keptWorkedOut(): WorkedOut? = coroutineContext[WorkedOutReuse]?.last
