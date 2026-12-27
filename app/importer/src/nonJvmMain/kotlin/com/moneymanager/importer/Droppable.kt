package com.moneymanager.importer

internal actual class Droppable<T : Any> actual constructor(
    private val value: T,
) {
    actual fun get(): T? = value
}
