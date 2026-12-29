package com.moneymanager.presenter.parts

/** What a request would do, in words, before it is saved. */
data class Preview(
    val title: String,
    val lines: List<String>,
)
