package com.moneymanager.screens.look

/** A number as it is written, with its sign, and the asset it is in. */
internal class Figure(
    val number: String,
    val asset: String,
) {
    val comesIn get() = number.startsWith("+")
}

/** How something stands with what else is known. Each has a sign and words of its own, never only a colour. */
internal enum class Standing {
    AGREES,
    DIFFERS,
    UNEXPLAINED,
    NOT_CHECKED,
}

internal class Account(
    val name: String,
    val keeper: String,
    val holdings: List<Figure>,
    val standing: Standing,
    val says: String,
    val checked: String = "",
    val chosen: Boolean = false,
)

internal class AccountGroup(
    val title: String,
    val accounts: List<Account>,
)

/** A line of a list of transactions: a payment, or what a statement says between two of them. */
internal sealed interface Line {
    class Payment(
        val date: String,
        val title: String,
        val about: String,
        val amounts: List<Figure>,
        val after: String = "",
        val fee: String = "",
        val standing: Standing = Standing.AGREES,
        val chosen: Boolean = false,
    ) : Line

    class Statement(
        val date: String,
        val says: String,
        val difference: String,
    ) : Line
}

internal class Verdict(
    val standing: Standing,
    val title: String,
    val reason: String,
    val putRight: String = "",
    val alternative: String = "",
)

/** One account's part of a transaction. */
internal class Side(
    val account: String,
    val figure: Figure,
    val according: String,
    val madeOf: List<Pair<String, Figure>> = emptyList(),
)

internal class Folded(
    val title: String,
    val says: String,
)

internal class AccountPage(
    val title: String,
    val facts: List<String>,
    val balance: Figure,
    val asOf: String,
    val verdict: Verdict,
    val lines: List<Line>,
    val earlier: String,
    val folded: List<Folded>,
)

internal class TransactionPage(
    val title: String,
    val facts: List<String>,
    val answer: List<Figure>,
    val rate: String,
    val verdict: Verdict,
    val gave: List<Side>,
    val received: List<Side>,
    val folded: List<Folded>,
)

internal const val PERSON = "Robin Achterberg"
internal const val LEFT_OUT = "3 accounts have no owner"

private const val JOINT = "Joint account with Sam Okonkwo-Fairweather"
private const val SAVER = "Rainham Fixed Rate Saver, to March 2028"
private const val HOTEL = "Hotel Zum Goldenen Hirschen, Freiburg"
private const val COINS = "Kestrel Exchange"

/** What every direction draws: made up, and chosen to be difficult. */
internal object Content {
    val transactionFilters = listOf("Since 15 November", "Any asset", "Any amount")

    val accounts =
        listOf(
            AccountGroup(
                "Everyday",
                listOf(
                    Account(
                        name = JOINT,
                        keeper = "Rainham & District Building Society",
                        holdings = listOf(Figure("2,918.77", "GBP")),
                        standing = Standing.DIFFERS,
                        says = "12.60 more than the statement of 14 November",
                        checked = "14 Nov",
                        chosen = true,
                    ),
                    Account(
                        name = "Northgate Current",
                        keeper = "Northgate Bank",
                        holdings = listOf(Figure("1,240.50", "GBP")),
                        standing = Standing.AGREES,
                        says = "Agreed on 30 November",
                        checked = "30 Nov",
                    ),
                    Account(
                        name = "Halden Travel",
                        keeper = "Halden, 4 more currencies are empty",
                        holdings = listOf(Figure("312.08", "GBP"), Figure("1,845.20", "EUR"), Figure("64,000", "JPY")),
                        standing = Standing.AGREES,
                        says = "Agreed on 2 December",
                        checked = "2 Dec",
                    ),
                    Account(
                        name = "Halden Credit Card",
                        keeper = "Halden",
                        holdings = listOf(Figure("−486.15", "GBP")),
                        standing = Standing.AGREES,
                        says = "Agreed on 21 November",
                        checked = "21 Nov",
                    ),
                ),
            ),
            AccountGroup(
                "Savings and coins",
                listOf(
                    Account(
                        name = SAVER,
                        keeper = "Rainham & District Building Society",
                        holdings = listOf(Figure("8,250.00", "GBP")),
                        standing = Standing.AGREES,
                        says = "Agreed on 30 November",
                        checked = "30 Nov",
                    ),
                    Account(
                        name = COINS,
                        keeper = "Kestrel, 31 more coins are empty",
                        holdings = listOf(Figure("1.482093571836402917", "ETH"), Figure("220.45", "GBP")),
                        standing = Standing.NOT_CHECKED,
                        says = "No statement yet",
                    ),
                ),
            ),
            AccountGroup(
                "Not explained yet",
                listOf(
                    Account(
                        name = "Unidentified",
                        keeper = "2 payments",
                        holdings = listOf(Figure("75.00", "GBP"), Figure("19.50", "EUR")),
                        standing = Standing.UNEXPLAINED,
                        says = "Nobody has said where this went",
                    ),
                ),
            ),
        )

    val account =
        AccountPage(
            title = JOINT,
            facts = listOf("Rainham & District Building Society", "20-14-88 · 41902276", "Robin and Sam"),
            balance = Figure("2,918.77", "GBP"),
            asOf = "After the payment of 2 December",
            verdict =
                Verdict(
                    standing = Standing.DIFFERS,
                    title = "12.60 GBP more than its statement",
                    reason = "Its statement of 14 November has Kiosk Central, 12.60. The app doesn’t.",
                    putRight = "Add the payment",
                    alternative = "Open the statement",
                ),
            lines =
                listOf(
                    Line.Payment("2 Dec", SAVER, "Monthly saving", listOf(Figure("−250.00", "GBP")), "2,918.77"),
                    Line.Payment(
                        "30 Nov",
                        "Fenwick & Arkwright Engineering (Holdings) Limited",
                        "Salary, November",
                        listOf(Figure("+1,984.20", "GBP")),
                        "3,168.77",
                    ),
                    Line.Payment("28 Nov", "Larkspur Lettings", "Rent, December", listOf(Figure("−1,450.00", "GBP")), "1,184.57"),
                    Line.Payment("23 Nov", HOTEL, "Two nights", listOf(Figure("−182.40", "GBP")), "2,634.57", fee = "Fee 2.73"),
                    Line.Payment(
                        "17 Nov",
                        "Unidentified",
                        "CASH 4471 HIGH ST",
                        listOf(Figure("−75.00", "GBP")),
                        "2,816.97",
                        standing = Standing.UNEXPLAINED,
                    ),
                    Line.Statement("14 Nov", "The statement says 2,879.37", "Here it is 2,891.97"),
                ),
            earlier = "1,204 earlier transactions",
            folded =
                listOf(
                    Folded("Why", "According to Rainham & District, from 38 files"),
                    Folded("History", "Last changed on 3 December: December.csv was added"),
                ),
        )

    val transactions =
        listOf(
            Line.Payment("2 Dec", "Monthly saving", "Joint account → Rainham Fixed Rate Saver", listOf(Figure("250.00", "GBP"))),
            Line.Payment(
                "1 Dec",
                "Bought ETH",
                COINS,
                listOf(Figure("−500.00", "GBP"), Figure("+0.184093571836402917", "ETH")),
            ),
            Line.Payment(
                "30 Nov",
                "Salary, November",
                "Fenwick & Arkwright Engineering (Holdings) Limited → Joint account",
                listOf(Figure("+1,984.20", "GBP")),
            ),
            Line.Payment("28 Nov", "Rent, December", "Joint account → Larkspur Lettings", listOf(Figure("−1,450.00", "GBP"))),
            Line.Payment(
                "26 Nov",
                "Ferry to Vlieland",
                "Not counted yet: 38.00 left, 36.00 arrived",
                listOf(Figure("−38.00", "EUR")),
                standing = Standing.DIFFERS,
            ),
            Line.Payment(
                "19 Nov",
                "Two nights in Freiburg",
                "Joint account → Hotel Zum Goldenen Hirschen",
                listOf(Figure("−182.40", "GBP")),
                fee = "Fee 2.73",
                chosen = true,
            ),
            Line.Payment(
                "17 Nov",
                "CASH 4471 HIGH ST",
                "Joint account → Unidentified",
                listOf(Figure("−75.00", "GBP")),
                standing = Standing.UNEXPLAINED,
            ),
            Line.Payment("16 Nov", "Weekly shop", "Northgate Current → Greenfinch Market", listOf(Figure("−64.18", "GBP"))),
            Line.Payment("15 Nov", "Kettle, sent back", "Hearth & Home → Halden Credit Card", listOf(Figure("+34.99", "GBP"))),
        )

    /** A payment abroad: three accounts, two assets, a fee, and what the amounts were made of. */
    val hotel =
        TransactionPage(
            title = "Two nights in Freiburg",
            facts = listOf("19 November 2026", "Travel"),
            answer = listOf(Figure("−182.40", "GBP")),
            rate = "210.00 EUR, at 1.1688 EUR for 1 GBP",
            verdict =
                Verdict(
                    standing = Standing.AGREES,
                    title = "It adds up",
                    reason = "The bank and the receipt both say 210.00 EUR. The bank counted it on 23 November.",
                ),
            gave =
                listOf(
                    Side(
                        account = JOINT,
                        figure = Figure("−182.40", "GBP"),
                        according = "According to Rainham & District, 23 November",
                        madeOf = listOf("210.00 EUR at 1.1688" to Figure("−179.67", "GBP"), "Foreign use fee" to Figure("−2.73", "GBP")),
                    ),
                ),
            received =
                listOf(
                    Side(
                        account = HOTEL,
                        figure = Figure("+210.00", "EUR"),
                        according = "According to the receipt, typed by you",
                        madeOf =
                            listOf(
                                "Double room, 2 nights" to Figure("+178.00", "EUR"),
                                "Breakfast" to Figure("+24.00", "EUR"),
                                "City tax" to Figure("+8.00", "EUR"),
                            ),
                    ),
                    Side(
                        account = "Joint account, fees",
                        figure = Figure("+2.73", "GBP"),
                        according = "According to Rainham & District, 23 November",
                    ),
                ),
            folded =
                listOf(
                    Folded("Why", "According to Rainham & District, and a receipt"),
                    Folded("History", "3 changes. You changed the description on 24 November"),
                ),
        )

    val trade =
        TransactionPage(
            title = "Bought ETH",
            facts = listOf("1 December 2026, 21:14", "No category"),
            answer = listOf(Figure("−500.00", "GBP"), Figure("+0.184093571836402917", "ETH")),
            rate = "1 ETH for 2,709.22 GBP",
            verdict = Verdict(Standing.AGREES, "It adds up", "Kestrel’s order and trade agree."),
            gave =
                listOf(
                    Side(
                        account = COINS,
                        figure = Figure("−500.00", "GBP"),
                        according = "According to Kestrel",
                        madeOf = listOf("Paid for ETH" to Figure("−498.75", "GBP"), "Trading fee" to Figure("−1.25", "GBP")),
                    ),
                ),
            received =
                listOf(
                    Side(COINS, Figure("+0.184093571836402917", "ETH"), "According to Kestrel"),
                    Side("$COINS, fees", Figure("+1.25", "GBP"), "According to Kestrel"),
                ),
            folded =
                listOf(
                    Folded("Why", "Kestrel’s download, 2 December"),
                    Folded("History", "Added on 2 December"),
                ),
        )

    /** What most transactions are: one amount, from one account to another. */
    val saving =
        TransactionPage(
            title = "Monthly saving",
            facts = listOf("2 December 2026", "Savings"),
            answer = listOf(Figure("250.00", "GBP")),
            rate = "Between your own accounts",
            verdict = Verdict(Standing.AGREES, "Both accounts say so", "It left one and reached the other on the same day."),
            gave = listOf(Side(JOINT, Figure("−250.00", "GBP"), "According to December.csv")),
            received = listOf(Side(SAVER, Figure("+250.00", "GBP"), "According to Saver.pdf")),
            folded =
                listOf(
                    Folded("Why", "According to both accounts’ statements"),
                    Folded("History", "Added on 3 December"),
                ),
        )
}
