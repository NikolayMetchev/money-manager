package com.moneymanager.tui

import com.moneymanager.presenter.checks.BucketView
import com.moneymanager.presenter.checks.ComparisonFilter
import com.moneymanager.presenter.checks.ComparisonPage
import com.moneymanager.presenter.core.ComparisonRef
import com.moneymanager.presenter.core.Place
import kotlin.test.Test
import kotlin.test.assertNotNull

private const val COMPARISON = "Koinly"

private suspend fun Driver.comparison(): ComparisonPage = assertNotNull(pages.checks.comparison(COMPARISON, emptySet(), ComparisonFilter()))

private suspend fun Driver.openComparison() {
    session.goTo(Place.CHECKS)
    session.open(ComparisonRef(COMPARISON))
    settle()
    see("Narrow")
}

/** Unfolds everything of the first bucket that holds events which can be counted or ignored. */
private suspend fun Driver.unfold(view: BucketView) {
    fun open(words: String) = "▸ $words" !in text()
    openComparison()
    if (!open(view.key.bucket.title)) enter(view.key.bucket.title)
    view.groups.forEach { group ->
        if (!open(group.title)) enter(group.title)
        group.months.forEach { month -> if (!open("${month.title} (")) enter("${month.title} (") }
    }
}

class ChecksSavingTest {
    @Test
    fun aComparisonIsToldWhoseIsWhoseAndWhatIsIgnored() =
        driven {
            val whose = comparison().whose.first().name
            openComparison()
            enter("[A new one]")
            saved("the account to be made") { comparison().whose.none { it.name == whose } }

            // A link that a person made can be taken back.
            val typed = comparison().links.count { it.decisions.isNotEmpty() }
            see("Accounts (")
            enter("Accounts (")
            enter("[Undo]")
            saved("the link to be taken back") { comparison().links.count { it.decisions.isNotEmpty() } < typed }
            openComparison()
            if (comparison().whose.isNotEmpty()) enter("[None of ours]")
            saved("it to be none of ours") { comparison().whose.isEmpty() || comparison().links.any { it.account == null } }

            val view = comparison().buckets.first { bucket -> bucket.groups.isNotEmpty() && bucket.count > 0 }
            val before = view.count
            unfold(view)
            enter("Airdrop ·")
            enter("[Ignore it]")
            saved("it to be ignored") { comparison().buckets.none { it.key == view.key && it.count == before } }
        }

    @Test
    fun aStatedBalanceThatDiffersIsSeen() =
        driven {
            val check =
                assertNotNull(
                    pages.checks
                        .balances(emptySet())
                        .part.differing
                        .firstOrNull(),
                )
            session.goTo(Place.CHECKS)
            session.open(assertNotNull(check.ref))
            settle()
            see("See the account")
            if ("[Add a payment]" in text()) {
                enter("[Add a payment]")
                see("[Add it]")
            }
        }
}
