package com.moneymanager.presenter.core

/** Where a person is and has been: going back and forward, as a browser does. */
data class Navigation<T>(
    val current: T,
    private val previous: List<T> = emptyList(),
    private val following: List<T> = emptyList(),
) {
    val canGoBack: Boolean get() = previous.isNotEmpty()
    val canGoForward: Boolean get() = following.isNotEmpty()

    fun open(destination: T): Navigation<T> = if (destination == current) this else Navigation(destination, previous + current)

    fun back(): Navigation<T> = if (canGoBack) Navigation(previous.last(), previous.dropLast(1), following + current) else this

    fun forward(): Navigation<T> = if (canGoForward) Navigation(following.last(), previous + current, following.dropLast(1)) else this

    /** Leaves the current page for [parent]: a step back if that is where the person came from. */
    fun up(parent: T): Navigation<T> = if (previous.lastOrNull() == parent) back() else open(parent)
}
