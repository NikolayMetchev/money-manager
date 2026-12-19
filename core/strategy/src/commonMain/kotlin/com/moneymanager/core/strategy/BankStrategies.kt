package com.moneymanager.core.strategy

import com.moneymanager.core.model.Standing
import com.moneymanager.core.strategy.Value.Capture
import com.moneymanager.core.strategy.Value.Column
import com.moneymanager.core.strategy.Value.Literal
import com.moneymanager.core.strategy.Value.SelectedAccount

val bankStrategies: List<CsvStrategy> =
    listOf(
        CsvStrategy(
            name = "Monzo CSV",
            columns = setOf("Transaction ID", "Date", "Time", "Type", "Name", "Amount", "Currency", "Local currency", "Description"),
            conditions =
                listOf(
                    Condition(Column("Type"), Literal("Faster payment")),
                    Condition(Column("Currency"), Column("Local currency")),
                ),
            date = Column("Date"),
            dateOrder = DateOrder.DAY_FIRST,
            utcTime = Column("Time"),
            description = Column("Description"),
            asset = Column("Currency"),
            attributes =
                mapOf(
                    "Bank's category" to Column("Category"),
                    "Notes and tags" to Column("Notes and #tags"),
                    "Merchant address" to Column("Address"),
                    "Receipt" to Column("Receipt"),
                    "Transaction type" to Column("Type"),
                ),
            lines =
                listOf(
                    LineRule(Standing.Own, SelectedAccount, Column("Amount")),
                    LineRule(Standing.Claimed, Column("Name"), Column("Amount"), negate = true),
                ),
        ),
        CsvStrategy(
            name = "Marcus CSV",
            columns = setOf("TransactionDate", "Description", "Value", "AccountBalance", "AccountName", "AccountNumber"),
            conditions = emptyList(),
            date = Column("TransactionDate"),
            dateOrder = DateOrder.BASIC_ISO,
            description = Column("Description"),
            asset = Literal("GBP"),
            lines =
                listOf(
                    LineRule(Standing.Own, Literal("Marcus"), Column("Value")),
                    LineRule(
                        Standing.Claimed,
                        Capture(Column("Description"), "(?:Transfer from|Withdrawal to)\\s+(\\d+)", "Account "),
                        Column("Value"),
                        negate = true,
                    ),
                ),
        ),
    )
