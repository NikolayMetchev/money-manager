package com.moneymanager.presenter.accounts

import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.parts.Figure

/** The payments of an account that isn't known that wait for one thing. */
data class Explaining(
    val title: String,
    val payments: Int,
    /** The question that settles them, or null where nothing more is known. */
    val question: PageRef?,
)

/** What is still unexplained, by what is missing. */
data class Unexplained(
    val payments: Int,
    /** Money that came from nobody knows where, and money that went: never set off against each other. */
    val came: List<Figure>,
    val went: List<Figure>,
    val groups: List<Explaining>,
)
