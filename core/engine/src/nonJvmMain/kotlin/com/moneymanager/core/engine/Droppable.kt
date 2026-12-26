package com.moneymanager.core.engine

internal actual class Droppable<T : Any> actual constructor(
    private val value: T,
) {
    actual fun get(): T? = value
}
