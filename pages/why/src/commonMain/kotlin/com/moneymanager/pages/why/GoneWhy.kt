package com.moneymanager.pages.why

import com.moneymanager.core.queries.FateWaiting

/** A payment that is gone: when and why, and what took its place. */
data class GoneWhy(
    val title: String,
    val date: String,
    /** What took it away, and when. */
    val because: HistoryLine,
    /** The payments that its records are part of now. */
    val replacedBy: List<Pair<Long, String>>,
    /** Why its records aren't counted. */
    val waiting: List<FateWaiting>,
)
