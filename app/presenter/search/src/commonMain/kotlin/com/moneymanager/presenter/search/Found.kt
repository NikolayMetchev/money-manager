package com.moneymanager.presenter.search

import com.moneymanager.domain.model.accounts.Identifier
import com.moneymanager.domain.model.setup.PersonEntry
import com.moneymanager.presenter.accounts.AccountItem
import com.moneymanager.presenter.accounts.isFoundBy
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.imports.SourceRef
import com.moneymanager.presenter.imports.sourceGroups
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.parts.matchesQuery
import com.moneymanager.presenter.setup.PersonRef
import com.moneymanager.query.SourceList

/** How well a name matches the words searched for; smaller comes first. */
private const val RANK_EXACT = 0
private const val RANK_PREFIX = 1
private const val RANK_CONTAINS = 2
private const val RANK_ELSEWHERE = 3

/** Something that search found, which leads to its page. */
data class Result(
    val ref: PageRef,
    val name: String,
    /** What tells it from others, or why it was found if not by its name. */
    val about: String = "",
    val amounts: List<Figure> = emptyList(),
    val standing: Standing? = null,
)

/** What was found, apart from the payments, which are read as they are asked for. */
data class Found(
    val accounts: List<Result> = emptyList(),
    val people: List<Result> = emptyList(),
    val files: List<Result> = emptyList(),
)

/** Everything that is searched by looking through it. Read once, and [find] in it as words are typed. */
class SearchIndex(
    private val accounts: List<AccountItem>,
    private val people: List<PersonEntry>,
    private val sources: SourceList,
) {
    /** Nothing for blank words. */
    fun find(query: String): Found {
        val words = query.trim()
        if (words.isEmpty()) return Found()
        return Found(accounts(words), people(words), files(words))
    }

    private fun accounts(words: String): List<Result> =
        accounts
            .filter { it.matches(words) }
            .sortedBy { rank(it.name, words) }
            .map {
                Result(
                    it.ref,
                    it.name,
                    listOf(it.told, foundBy(words, it.name, it.alsoCalled, it.numbers), it.says)
                        .filter { said -> said.isNotEmpty() }
                        .joinToString("  ·  "),
                    it.amounts,
                    it.standing,
                )
            }

    private fun people(words: String): List<Result> =
        people
            .filter { person ->
                matchesQuery(words, person.name, *person.otherNames.toTypedArray()) ||
                    person.identifiers.any { it.isFoundBy(words) }
            }.sortedBy { rank(it.name, words) }
            .map {
                val owns = it.accounts.size
                Result(
                    PersonRef(it.id),
                    it.name,
                    foundBy(words, it.name, it.otherNames, it.identifiers).ifEmpty {
                        if (owns == 0) "" else "$owns ${if (owns == 1) "account" else "accounts"}"
                    },
                )
            }

    // A file that is in two folders is listed in both, and found once.
    private fun files(words: String): List<Result> =
        sourceGroups(sources, words)
            .flatMap { it.lines }
            .distinctBy { it.source }
            .sortedBy { rank(it.name, words) }
            .map { Result(SourceRef(it.source), it.name, it.about) }

    /** A name that starts with the words comes before one that only has them. */
    private fun rank(
        name: String,
        words: String,
    ): Int =
        when {
            name.equals(words, ignoreCase = true) -> RANK_EXACT
            name.startsWith(words, ignoreCase = true) -> RANK_PREFIX
            name.contains(words, ignoreCase = true) -> RANK_CONTAINS
            else -> RANK_ELSEWHERE
        }

    /** "Also called Pret" or "Account number 1234", where the name doesn't show why it was found. */
    private fun foundBy(
        words: String,
        name: String,
        otherNames: List<String>,
        identifiers: List<Identifier>,
    ): String {
        if (name.contains(words, ignoreCase = true)) return ""
        otherNames.firstOrNull { it.contains(words, ignoreCase = true) }?.let { return "Also called $it" }
        return identifiers.firstOrNull { it.isFoundBy(words) }?.let { "${it.type} ${it.value}" }.orEmpty()
    }
}
