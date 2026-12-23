package com.moneymanager.pages.accounts

import com.moneymanager.core.engine.Setting
import com.moneymanager.core.engine.TypedFact
import com.moneymanager.core.model.AccountIdentifier
import com.moneymanager.core.queries.AccountAbout
import com.moneymanager.core.queries.AccountEntry
import com.moneymanager.core.queries.AccountKey
import com.moneymanager.core.queries.Said
import com.moneymanager.pages.frame.PageRef

/** How one line of About is taken away. */
sealed interface Removal {
    data class Fact(
        val fact: TypedFact,
    ) : Removal

    /** A pattern or an institution's name that a person decided on. */
    data class Decision(
        val decision: Long,
    ) : Removal

    data class Merged(
        val decision: Long,
    ) : Removal

    data class Cleared(
        val setting: Setting,
    ) : Removal
}

data class AboutLine(
    val value: String,
    /** According to whom. */
    val says: String = "",
    val removal: Removal? = null,
    /** The page it leads to. */
    val opens: PageRef? = null,
    /** What can be moved to another account. */
    val move: TypedFact? = null,
)

data class AboutSection(
    val title: String,
    val lines: List<AboutLine>,
)

data class About(
    val account: Long,
    val name: String,
    val sections: List<AboutSection>,
)

private const val ACCOUNT_NUMBER = "Account number"

private const val BANK_ACCOUNT = "Bank account"

// Country, bank code and number, or country and number.
private const val BANK_PARTS = 3

private const val NUMBER_PARTS = 2

private const val SOURCES_NAMED = 2

/** The identifier as the engine keeps it, so that taking it away finds it. */
internal fun identifier(
    type: String,
    value: String,
): AccountIdentifier {
    val parts = value.split(' ')
    return when (type) {
        BANK_ACCOUNT if parts.size == BANK_PARTS -> AccountIdentifier.BankAccount(parts[0], parts[1], parts[2])
        ACCOUNT_NUMBER if parts.size == NUMBER_PARTS -> AccountIdentifier.AccountNumber(parts[0], parts[1])
        "IBAN" -> AccountIdentifier.Iban(value)
        "Card last four" -> AccountIdentifier.CardLastFour(value)
        else -> AccountIdentifier.Other(type, value)
    }
}

private fun according(said: Said): String {
    val named = said.sources.take(SOURCES_NAMED)
    val rest = said.sources.size - named.size
    val who = named + listOfNotNull(" more".takeIf { rest > 0 }, "you".takeIf { said.byYou })
    if (who.isEmpty()) return ""
    val list = if (who.size == 1) who.single() else "${who.dropLast(1).joinToString()} and ${who.last()}"
    return "According to $list"
}

internal fun aboutPage(
    about: AccountAbout,
    entry: AccountEntry,
    through: Int,
): About {
    val sections =
        listOf(
            AboutSection("Shown as", listOf(AboutLine(about.name, if (about.nameChosen) "Chosen by you" else according(about.shownName)))),
            AboutSection(
                "Also called",
                about.names.map {
                    val fact = TypedFact.Name(it.name)
                    AboutLine(it.name, according(it.said), Removal.Fact(fact), move = fact)
                } +
                    about.patterns.map { AboutLine("Any name like ${it.pattern}", "According to you", Removal.Decision(it.decision)) } +
                    about.institutionNames.map {
                        AboutLine("When ${it.institution} says ${it.name}", "According to you", Removal.Decision(it.decision))
                    } +
                    about.through.map {
                        AboutLine(
                            "When it says ${it.pattern} money goes through this account",
                            according(it.said),
                            Removal.Fact(TypedFact.Through(it.pattern)),
                        )
                    },
            ),
            AboutSection(
                "Numbers",
                about.identifiers.map {
                    val fact = TypedFact.AccountId(identifier(it.type, it.value))
                    AboutLine("${it.type} ${it.value}", according(it.said), Removal.Fact(fact), move = fact)
                },
            ),
            AboutSection("Owner", about.owners.map { AboutLine(it.name, according(it.said), Removal.Fact(TypedFact.Owner(it.person))) }),
            AboutSection(
                "Fees go to",
                listOfNotNull(
                    about.feeAccount?.let {
                        AboutLine(
                            it.name,
                            removal = Removal.Cleared(Setting.FeeAccount(null)),
                            opens = (it.key as? AccountKey.Linked)?.id?.let { id -> AccountRef(id) },
                        )
                    },
                ),
            ),
            AboutSection(
                "Location",
                listOfNotNull(about.location?.let { AboutLine(it.name, removal = Removal.Cleared(Setting.Location(null))) }),
            ),
            AboutSection(
                "Details",
                about.details.map { AboutLine("${it.type}: ${it.value}", removal = Removal.Cleared(Setting.Detail(it.type, null))) },
            ),
            AboutSection(
                "Merged into it",
                about.merged.map { AboutLine(it.name, "Merged on ${dayText(it.at.take(10))}", Removal.Merged(it.decision)) },
            ),
            AboutSection("In comparisons", about.comparisons.map { AboutLine("In ${it.comparison}: ${it.name}") }),
            AboutSection(
                "Went through it",
                listOfNotNull(
                    if (through == 0) {
                        null
                    } else {
                        AboutLine("${counted(through.toLong(), "payment")} of others went through it", opens = ThroughRef(about.id))
                    },
                ),
            ),
            AboutSection(
                "Payments",
                listOf(
                    AboutLine(
                        counted(entry.payments, "payment") +
                            entry.firstDate?.let { " from ${dayText(it)} to ${dayText(entry.lastDate ?: it)}" }.orEmpty(),
                    ),
                ),
            ),
        )
    return About(about.id, about.name, sections.filter { it.lines.isNotEmpty() })
}
