package com.moneymanager.screens.terminal

/** What is shown, and agreed to or not, before it is saved. [confirm] returns why if it couldn't be. */
internal class Proposal(
    val title: String,
    val lines: List<String>,
    val label: String,
    val confirm: suspend () -> String?,
    val dismiss: () -> Unit = {},
)
