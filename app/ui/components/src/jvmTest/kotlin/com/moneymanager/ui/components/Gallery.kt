package com.moneymanager.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.parts.VerdictLine
import com.moneymanager.presenter.parts.figure
import kotlinx.datetime.LocalDate

// What the pictures show. Everyone, every bank and every payment in them is made up.

private val TODAY = LocalDate(2026, 5, 20)

private fun action(
    label: String,
    enabled: Boolean = true,
) = PageAction(label, enabled) {}

private fun pounds(
    value: String,
    signs: Signs = Signs.CHANGE,
) = figure(BigDecimal(value), "GBP", decimals = 2, signs = signs)

private fun coin(value: String) = figure(BigDecimal(value), "ETH", signs = Signs.BALANCE)

@Composable
private fun SheetColumn(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Theme.colours.ground).padding(24.dp),
        Arrangement.spacedBy(16.dp),
    ) { content() }
}

@Composable
internal fun AmountsSheet() {
    SheetColumn {
        PageHeading("Everyday account", facts = listOf("Jo", "account ends 5678"), actions = listOf(action("Change")))
        Answer(listOf(pounds("1240.50", Signs.BALANCE)), about = "After 5 February 2026")
        Answer(listOf(pounds("-640.00", Signs.BALANCE), coin("1234.000000000000000001")))
        Verdict(Standing.AGREES, "Agrees with the statement of 31 January")
        Verdict(
            Standing.DIFFERS,
            "50.00 GBP more has gone out than the payments here say",
            reason = "It agreed until 3 January. The statement of 31 January says 190.90.",
            actions = listOf(action("The 4 payments between"), action("Open in Checks")),
        )
        Verdict(Standing.UNEXPLAINED, "Nobody has explained 15 payments", actions = listOf(action("Explain")))
        Verdict(Standing.NOT_CHECKED, "No statement says what it holds")
        AmountPart("Room", pounds("40.00", Signs.NONE))
        AmountPart("Multibuy saving", pounds("-2.00", Signs.BALANCE))
        AmountText(coin("0.123456789012345678"), whole = true)
        AmountText(coin("0.123456789012345678"))
    }
}

private data class Payment(
    val date: String,
    val name: String,
    val about: String,
    val amount: String,
    val after: String,
    val standing: Standing? = null,
    val struck: Boolean = false,
    val note: String = "",
)

private val PAYMENTS =
    listOf(
        Payment("5 Feb", "Corner shop", "Everyday card → Corner shop", "-12.30", "1,240.50"),
        Payment("3 Feb", "Credit card", "Everyday account → Credit card", "-640.00", "1,252.80", note = "Saving"),
        Payment(
            "1 Feb",
            "A hotel with a very long name that goes on and on, Bristol",
            "Holidays",
            "-48.10",
            "1,892.80",
            note = "fee 0.80",
        ),
        Payment("31 Jan", "Card bill", "The bank says 650.00, and the card 640.00", "-650.00", "", Standing.DIFFERS),
        Payment("31 Jan", "Bus", "declined", "-1.75", "", struck = true),
        Payment("30 Jan", "Acme Ltd", "Salary", "1850.00", "2,040.90"),
    )

@Composable
internal fun ListSheet() {
    SheetColumn {
        FilterBar(
            search = "",
            onSearch = {},
            hint = "Search or filter…",
            applied = listOf(AppliedFilter("Since 28 January") {}, AppliedFilter("GBP") {}),
        ) {
            PickerButton("Account", { PickerRows(emptyList()) })
            PickerButton("Dates", { PickerRows(emptyList()) })
            PickerButton("Category", { PickerRows(emptyList()) })
        }
        Notice("Saved", action = action("Undo"))
        RowList(
            PAYMENTS,
            key = { it.name },
            modifier = Modifier.height(380.dp),
            chosen = "Corner shop",
            heading = { if (it.date.endsWith("Feb")) "February" else "January" },
        ) {
            ListRow(
                it.name,
                about = it.about,
                standing = it.standing,
                date = "${it.date} 2026",
                amounts = listOf(pounds(it.amount)),
                note = it.note,
                after = it.after,
                chosen = it.name == "Corner shop",
                struck = it.struck,
                onClick = {},
            )
        }
        ListRow("Weekly shop, Tesco", about = "Groceries", amounts = listOf(pounds("-50.00")), ticked = true, onClick = {})
        ListRow("Bus", about = "no category", amounts = listOf(pounds("-1.75")), ticked = false, onClick = {})
        LinkRow("3 of ours that are empty and unused", onClick = {}, says = "2,216")
    }
}

private data class Month(
    val name: String,
    val ours: String,
    val theirs: String,
)

private val MONTHS = listOf(Month("January", "-1204.00", "-1204.00"), Month("February", "-980.50", "-1030.50"))

private val MONTH_COLUMNS =
    listOf(
        TableColumn<Month>("Month", weight = 1.4f) { Words(it.name, style = Theme.type.name) },
        TableColumn("Here", atEnd = true) { AmountText(pounds(it.ours)) },
        TableColumn("The statement", atEnd = true) { AmountText(pounds(it.theirs)) },
    )

@Composable
internal fun TableSheet() {
    SheetColumn {
        Section("By month", aside = "GBP") {
            Table(MONTH_COLUMNS, MONTHS, key = { it.name }, chosen = "February", onChoose = {})
        }
        Folded("Why", open = false, onToggle = {}, says = "2 sources say so") {}
        Folded("History", open = true, onToggle = {}, says = "14") {
            Words("Added from may.csv", Modifier.padding(vertical = 6.dp))
        }
        Choices(listOf("Transactions", "About"), "Transactions", {}, { it })
    }
}

@Composable
internal fun FormSheet() {
    SheetColumn {
        Form(action("Save", enabled = false), onCancel = {}) {
            Picker("From", "Everyday card", { PickerRows(emptyList()) })
            AmountInput("64,0", {}, "GBP", hint = "card.pdf says 69.00")
            DateInput("14 March 2026", {}, TODAY, onClear = {})
            TextInput("", {}, "Description", placeholder = "What it was for")
            PasswordInput("secret", {}, "Password", error = "That password doesn't open it")
            TickBox("Remove it from this device after uploading", ticked = true, onChange = {})
            Choices(listOf("It was a fee", "May.csv is wrong: it was 640.00"), "It was a fee", {}, { it }, upright = true)
        }
        PickerMenu(
            PickerRows(
                pinned = listOf(PickerRow("+ Create a category") {}),
                options =
                    listOf(
                        PickerRow("Eating out", marked = true) {},
                        PickerRow("Groceries", detail = "Food") {},
                        PickerRow("Holidays") {},
                    ),
            ),
            highlighted = 2,
            maxOptions = MAX_PICKER_OPTIONS,
            width = 320.dp,
        ) {}
    }
}

@Composable
internal fun StatesSheet() {
    SheetColumn {
        Empty("Nothing has been added", actions = listOf(action("Add a file"), action("Add a payment")))
        Loading(done = 0.4f, stop = action("Stop"))
        WorkingOut()
        Problem("That part of the list couldn't be read", retry = action("Try again"))
        Notice("This database is locked: a newer copy is in the cloud.", action = action("Choose", enabled = false))
        DialogSheet(
            "This changes more than this payment",
            buttons = { DialogButtons(action("Don't save"), action("Save")) },
        ) {
            Words("Card bill, 5 May: 640.00 GBP, as you changed it")
            Words("Payment received, 2 May: 640.00 GBP")
            Words("These will be one payment.")
        }
    }
}

@Composable
internal fun PhoneSheet() {
    SheetColumn {
        PageHeading("Everyday account", actions = listOf(action("Change")))
        Answer(listOf(pounds("1240.50", Signs.BALANCE)), about = "After 5 February 2026")
        Verdict(Standing.AGREES, "Agrees with 31 January")
        TableRow(MONTH_COLUMNS, MONTHS[1])
        for (payment in PAYMENTS.take(3)) {
            ListRow(payment.name, about = payment.about, amounts = listOf(pounds(payment.amount)), after = payment.after)
        }
    }
}

@Composable
internal fun PageSheet() {
    DetailPage(
        "Acme Ltd",
        modifier = Modifier.fillMaxSize().background(Theme.colours.ground),
        facts = listOf("employee 7", "paid 28 February", "month 11"),
        back = action("Back"),
        answer = { Answer(listOf(pounds("2480.00", Signs.NONE)), about = "Net pay") },
        verdict =
            listOf(
                VerdictLine(Standing.AGREES, "The bank received the net pay on 28 February"),
                VerdictLine(Standing.DIFFERS, "Month 10 is missing", actions = listOf(action("Fill in"))),
            ),
        why = FoldedPart("The PDF") { Words("The line of each figure is marked") },
        history = FoldedPart("2 changes") { Words("Added") },
    ) {
        item {
            Section("Earnings and deductions") {
                AmountPart("Salary", pounds("3000.00", Signs.NONE))
                AmountPart("Income tax", pounds("-520.00", Signs.BALANCE))
            }
        }
    }
}
