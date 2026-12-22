package com.moneymanager.pages.parts

/** Whether one of [texts] has [query] in it, whatever the case. A blank query is in everything. */
fun matchesQuery(
    query: String,
    vararg texts: String,
): Boolean = query.isBlank() || texts.any { it.contains(query.trim(), ignoreCase = true) }

/** The names of [all] that end with [suffix], in the order they are read in: what can be opened. */
fun namesWith(
    all: List<String>,
    suffix: String,
): List<String> = all.filter { it.endsWith(suffix) }.sortedBy { it.lowercase() }

/** A typed name as it is kept, with [suffix] if it didn't have it. Null when nothing was typed. */
fun newName(
    typed: String,
    suffix: String,
): String? = typed.trim().takeIf { it.isNotEmpty() && it != suffix }?.let { if (it.endsWith(suffix)) it else it + suffix }
