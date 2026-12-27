package com.moneymanager.presenter.strategy

import com.moneymanager.csvimporter.FirstStrategy
import com.moneymanager.csvimporter.GuessedPart
import com.moneymanager.csvimporter.OpenedFile
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.StrategyGuess
import com.moneymanager.csvimporter.nearness
import com.moneymanager.domain.model.rules.Api
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.Request
import com.moneymanager.domain.model.rules.Strategy

/** What a strategy for [file] is first called: the file's name without its ending and whatever numbers it. */
fun strategyNameFor(file: String): String =
    file
        .substringBeforeLast('.')
        .replace(Regex("""[-_ .]*\d[\d-_ .]*"""), " ")
        .trim()
        .replaceFirstChar { it.uppercase() }
        .ifEmpty { "New strategy" }

/** A strategy for an API with its server and one request, both still to be said. */
internal fun newApiStrategy(name: String): Strategy =
    Strategy(name, api = Api(url = ""), requests = listOf(Request(name = "payments", path = "")), rules = emptyList())

/** What a person is told of how the first draft was made, so that they can check it. */
internal fun notes(first: FirstStrategy): List<String> {
    first.copiedFrom?.let {
        return listOf("Started from a copy of $it, which is the nearest to this file. Its rules are as they were there.")
    }
    val guess = first.guess
    return when {
        guess != null -> {
            guessNotes(guess)
        }

        first.strategy.recognise?.kind == FileKind.PDF -> {
            listOf("There are no rules yet. Choose a line that is a payment, and make a rule from it.")
        }

        first.strategy.recognise?.kind == FileKind.SQLITE -> {
            listOf("Choose the tables, and write the query that gives the rows.")
        }

        else -> {
            listOf("Nothing could be guessed from this file.")
        }
    }
}

private fun guessNotes(guess: StrategyGuess): List<String> =
    buildList {
        fun from(part: GuessedPart) = guess.took[part]?.joinToString(" and ") { "\"$it\"" }
        from(GuessedPart.DATE)?.let { add("$it was taken as the date.") }
        from(GuessedPart.AMOUNT)?.let { add("$it was taken as the amount.") }
        from(GuessedPart.NAME)?.let { add("$it was taken as the other side's name.") }
        from(GuessedPart.DESCRIPTION)?.let { add("$it was taken as the description.") }
        from(GuessedPart.BALANCE)?.let { add("$it adds up as a balance, so it was taken as one.") }
        from(GuessedPart.CURRENCY)?.let { add("$it was taken as the currency.") }
        if (guess.otherDateFormats.isNotEmpty()) {
            add("Day first and month first both fit the dates. Check the format of the date.")
        }
        if (GuessedPart.DATE in guess.open) add("The date couldn't be guessed. Add \"When it happened\" to the rule.")
        if (GuessedPart.AMOUNT in guess.open) add("The amount couldn't be guessed. Give the line of this account its amount.")
        if (GuessedPart.CURRENCY in guess.open) add("No currency is named. Give the line of this account its asset.")
        add("The account is chosen when the file is added.")
    }

/** The columns of [file] that [strategy] doesn't know, where that is all that stands between them. Empty otherwise. */
internal suspend fun newColumns(
    file: SourceFile,
    strategy: Strategy,
): List<String> =
    try {
        OpenedFile(file)
            .nearness(listOf(strategy))
            .singleOrNull()
            ?.takeIf { it.onlyNewColumns }
            ?.unknown
            .orEmpty()
    } catch (_: IllegalArgumentException) {
        emptyList()
    } catch (_: UnsupportedOperationException) {
        emptyList()
    }
