package com.moneymanager.core.engine

/**
 * A value that is kept to save working it out again, and can be let go when memory runs short. On the JVM and Android it is
 * before anything fails for lack of memory, and then [get] is null. Elsewhere it is kept until it is replaced.
 */
internal expect class Droppable<T : Any>(
    value: T,
) {
    fun get(): T?
}
