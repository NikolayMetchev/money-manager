package com.moneymanager.ui.screens.accounts

/** What can be added to an account, and the words for its choice. */
internal enum class FactKind(
    val label: String,
) {
    NAME("Another name"),
    BANK("Sort code and account number"),
    IBAN("IBAN"),
    CARD("Last four digits of a card"),
    NUMBER("Account number"),
    OWNER("Owner"),
    FEES("Where fees go"),
    LOCATION("Location"),
    PATTERN("Any name like"),
    INSTITUTION("What an institution calls it"),
    THROUGH("Money goes through it"),
    DETAIL("Detail"),
}
