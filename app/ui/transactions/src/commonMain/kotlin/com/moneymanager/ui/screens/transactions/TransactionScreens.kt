package com.moneymanager.ui.screens.transactions

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.transactions.ADDING
import com.moneymanager.presenter.transactions.AddPaymentRef
import com.moneymanager.presenter.transactions.OpenForm
import com.moneymanager.presenter.transactions.PaymentForm
import com.moneymanager.presenter.transactions.TransactionListRef
import com.moneymanager.presenter.transactions.TransactionPages
import com.moneymanager.query.TransactionFilter
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.Screens
import com.moneymanager.ui.screens.why.PageExtras
import com.moneymanager.ui.screens.why.TransactionExtras
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

/** The form that adds a payment, or changes [transaction]. */
data class PaymentFormRef(
    val transaction: Long?,
) : PageRef

/** Joining [transaction] with another payment. */
data class JoinRef(
    val transaction: Long,
) : PageRef

/** A form as it was sent, to open again with what was typed if it couldn't be saved. */
internal data class Sent(
    val open: OpenForm,
    val form: PaymentForm,
    /** It was left to look at another payment, and is to be found as it was. */
    val left: Boolean = false,
)

/** The list as another page asked for it. What is changed of the filter here stays here. */
@Composable
private fun PaneScope.FilteredList(
    pages: TransactionPages,
    ref: TransactionListRef,
) {
    var filter by remember(ref) { mutableStateOf(ref.filter) }
    TransactionsList(pages, filter, onFilter = { filter = it }, at = ref.at)
}

/** The Transactions place: the list, the form of a payment, and what the page of a transaction can do. */
class TransactionScreens(
    private val pages: TransactionPages,
    private val today: () -> LocalDate = {
        Clock.System
            .now()
            .toLocalDateTime(TimeZoneContext.System.currentTimeZone())
            .date
    },
) : Screens,
    TransactionExtras {
    // The filter stays while pages are opened from the list and left again.
    private var filter by mutableStateOf(TransactionFilter())
    private val sent = mutableMapOf<Long, Sent>()

    // The form that a page offered filled in, as it was left to look at another payment.
    private var offered: Pair<AddPaymentRef, Sent>? = null

    override fun list(place: Place): PaneContent? =
        if (place == Place.TRANSACTIONS) {
            ({ TransactionsList(pages, filter, onFilter = { filter = it }) })
        } else {
            null
        }

    override fun page(ref: PageRef): PaneContent? =
        when (ref) {
            is TransactionListRef -> {
                ({ FilteredList(pages, ref) })
            }

            is JoinRef -> {
                ({ JoinPage(pages, ref.transaction) })
            }

            is AddPaymentRef -> {
                ({ OfferedForm(ref) })
            }

            is PaymentFormRef -> {
                (
                    {
                        PaymentFormPage(pages, ref.transaction, today(), sent[ref.transaction ?: ADDING]) {
                            sent[it.open.transaction ?: ADDING] = it
                        }
                    }
                )
            }

            else -> {
                null
            }
        }

    /** The form filled in with what [ref] offers, whatever was typed into another one. */
    @Composable
    private fun PaneScope.OfferedForm(ref: AddPaymentRef) {
        val start = offered?.takeIf { it.first == ref && it.second.left }?.second
        val filled = Sent(OpenForm(null, PaymentForm(date = today().toString()), joins = ref.joins), ref.form, left = true)
        PaymentFormPage(pages, null, today(), start ?: filled) {
            sent[ADDING] = it
            offered = ref to it
        }
    }

    override fun overlay(): (@Composable () -> Unit) = { SaveQuestion(pages) }

    @Composable
    override fun PaneScope.extrasOf(transaction: Long): PageExtras = transactionActions(pages, transaction)
}
