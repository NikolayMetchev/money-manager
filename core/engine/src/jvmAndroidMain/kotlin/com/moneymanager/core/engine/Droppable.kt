package com.moneymanager.core.engine

import java.lang.ref.SoftReference

internal actual class Droppable<T : Any> actual constructor(
    value: T,
) {
    private val reference = SoftReference(value)

    actual fun get(): T? = reference.get()
}
