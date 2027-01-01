package com.moneymanager.tui

import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.parts.SaveQueues
import com.moneymanager.presenter.transactions.TransactionPages
import com.moneymanager.query.TransactionFilter
import com.moneymanager.tasks.TaskManager
import com.moneymanager.test.database.TEST_DEVICE
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.plus
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Clock

private val TODAY = LocalDate.parse("2026-12-01")

private suspend fun Driver.ids(text: String = ""): Set<Long> = pages.transactions.all(TransactionFilter(text = text)).toSet()

private suspend fun Driver.form(id: Long) = assertNotNull(pages.payments.openForm(id, TODAY)).form

private suspend fun Driver.actions(id: Long) = assertNotNull(pages.payments.actions(id))

private suspend fun Driver.amountOf(id: Long): String = form(id).gave.first().amount

/** Chooses [name] as the account of [side], typing it if there is none yet. */
private suspend fun Driver.account(
    side: String,
    name: String,
) {
    val known =
        pages.payments
            .choices()
            .accounts
            .any { it.name == name }
    enter("$side:")
    if (known) {
        pick(name, title = side)
    } else {
        pick("Type another", title = side)
        answer(name, to = side)
    }
}

/** Adds a payment of [amount] between two accounts, and returns it. */
private suspend fun Driver.add(
    words: String,
    amount: String,
    from: String = "Monzo",
    to: String = "Example Shop",
    detail: Boolean = false,
): Long {
    val before = ids()
    go(Place.TRANSACTIONS, "Came in")
    key("n")
    see("Add a payment")
    account("From", from)
    account("To", to)
    enter("Amount:")
    answer(amount, to = "Amount")
    enter("Asset:")
    pick("GBP", title = "Asset")
    enter("Date:")
    answer("2026-11-15", to = "Date")
    enter("Description:")
    answer(words, to = "Description")
    if (detail) {
        enter("[A detail]")
        enter("Detail name:")
        answer("Order", to = "Detail name")
        enter("Detail value:")
        answer("77", to = "Detail value")
    }
    enter("[Add it]")
    saved("the payment $words") { (ids() - before).size == 1 }
    // Opened again, the form is empty and starts at its top, not at the line that saved the last one.
    go(Place.TRANSACTIONS, "Came in")
    key("n")
    see("[Add it]")
    assertEquals("From:", chosen().trim())
    session.back()
    return (ids() - before).single()
}

private suspend fun Driver.menu(
    id: Long,
    action: String,
    words: String,
) {
    session.goTo(Place.TRANSACTIONS)
    session.openTransaction(id)
    settle()
    see("Amounts")
    see(words)
    key("m")
    pick(action, title = "This payment")
}

class TransactionsSavingTest {
    @Test
    fun aPaymentIsAddedChangedVoidedCategorisedRefundedAndRemoved() =
        driven {
            val id = add("Kettle", "25.00", detail = true)
            assertEquals("Kettle", form(id).description)

            menu(id, "Change", "Kettle")
            see("Change the payment")
            enter("Amount:")
            answer("30.00", to = "Amount")
            enter("[Save]")
            saved("the new amount") { amountOf(id).startsWith("30") }

            menu(id, "It didn't happen", "Kettle")
            answer("Cancelled", to = "Why")
            saved("it not to have happened") { actions(id).voided }
            menu(id, "It did happen", "Kettle")
            saved("it to have happened") { !actions(id).voided }

            menu(id, "Category", "Kettle")
            val category =
                pages.payments
                    .choices()
                    .categories
                    .first()
            pick(category.name, title = "Category")
            saved("the category") { actions(id).category != null }

            // Money that comes back is a refund of the purchase.
            val back = add("Kettle back", "25.00", from = "Example Shop", to = "Monzo")
            see("Came in")
            saved("the money back") { actions(back).mayRefund }
            menu(back, "Find the purchase that it refunds", "Kettle back")
            pick("Example Shop", title = "What does this refund")
            saved("the refund") { actions(back).refundOf != null }
            menu(back, "It isn't a refund", "Kettle back")
            saved("the refund to go") { actions(back).refundOf == null }

            menu(back, "Remove", "Kettle back")
            yes("Remove it")
            saved("the payment to go") { back !in ids() }
        }

    // A save through another handle on the file is one the page has not read, as a slow read of one's own would be.
    @Test
    fun theMenuOffersWhatIsSoNowThoughThePageHasNotReadIt() =
        driven {
            val id = add("Lamp", "9.00")
            session.openTransaction(id)
            see("Amounts")

            host.store.open(ledger.location).use { other ->
                coroutineScope {
                    val saving = Job()
                    val stamp = { ChangeStamp(Clock.System.now(), TEST_DEVICE) }
                    TransactionPages(other, stamp, SaveQueues(this + saving, TaskManager(this + saving))).didNotHappen(id, "Cancelled")
                    saved("it not to have happened") { actions(id).voided }
                    saving.cancel()
                }
            }

            key("m")
            pick("It did happen", title = "This payment")
            saved("it to have happened") { !actions(id).voided }
        }

    @Test
    fun twoPaymentsAreJoined() =
        driven {
            val one = add("Ticket", "12.00")
            val other = add("Ticket again", "12.00")
            menu(one, "Join with another", "Ticket")
            see("Which payment is the same one?")
            enter("○")
            see("They are one")
            if ("( )" in text() || "[ ]" in text()) enter("[ ]")
            enter("[They are one]")
            saved("one payment") { one !in ids() || other !in ids() }
        }

    @Test
    fun whatIsMarkedIsChangedTogether() =
        driven {
            val one = add("Marked one", "3.00")
            val two = add("Marked two", "4.00")

            suspend fun mark() {
                go(Place.OVERVIEW)
                session.goTo(Place.TRANSACTIONS)
                session.transactionsState.marked = emptySet()
                session.transactionsState.narrow(TransactionFilter(text = "Marked"))
                see("2 transactions")
                choose("Marked one")
                key(" ")
                choose("Marked two")
                key(" ")
                see("2 marked")
                key("m")
            }

            mark()
            pick("Give a category", title = "2 marked")
            val category =
                pages.payments
                    .choices()
                    .categories
                    .first()
            pick(category.name, title = "Category")
            saved("the categories") { actions(one).category != null && actions(two).category != null }

            mark()
            pick("Set a detail", title = "2 marked")
            answer("Trip", to = "Detail")
            answer("North", to = "Value of Trip")
            saved("the details") { form(one).details.any { it.value == "North" } && form(two).details.any { it.value == "North" } }

            mark()
            pick("They didn't happen", title = "2 marked")
            answer("Both cancelled", to = "Why")
            saved("both not to have happened") { actions(one).voided && actions(two).voided }
        }
}
