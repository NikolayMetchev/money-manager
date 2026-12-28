package com.moneymanager.sampledata

import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest

private val SHOPS =
    listOf(
        "Grocer",
        "Bakery",
        "Coffee Stand",
        "Petrol Station",
        "Rail Company",
        "Bus Company",
        "Electricity Supplier",
        "Gas Supplier",
        "Water Company",
        "Broadband",
        "Mobile Network",
        "Streaming Service",
        "Gym",
        "Pharmacy",
        "Bookshop",
        "Hardware Store",
        "Clothes Shop",
        "Restaurant",
        "Takeaway",
        "Cinema",
    )

/** Payments a file, as a few years of statements come. */
private const val PER_FILE = 1_000

/** The oldest and newest everyday payments, in days before today: older than the examples, so the two never meet. */
private const val NEWEST = 400
private const val OLDEST = 2_200

private const val DEAREST = 121L
private const val SALARY_EVERY = 100
private const val SAVING_EVERY = 25

/** The bulk of a sample: ordinary payments of one bank and card, all added in one request so matching runs once. */
internal suspend fun SampleContext.addEveryday(size: SampleSize) {
    val count = size.everydayPayments
    if (count == 0) return
    val files =
        (0 until count).chunked(PER_FILE).mapIndexed { number, chunk ->
            val rows =
                chunk.map { index ->
                    val day = dates.daysAgo(OLDEST - ((index.toLong() * (OLDEST - NEWEST)) / count).toInt())
                    val pence = randomAmount(random, 2, 1, DEAREST).toString()
                    val shop = SHOPS[random.nextInt(SHOPS.size)]
                    when {
                        index % SALARY_EVERY == 0 -> {
                            MonzoRow("tx_e$index", day.slashed(), "Faster payment", "Previous Employer", "1900.00", "Pay $index")
                        }

                        index % SAVING_EVERY == 0 -> {
                            MonzoRow("tx_e$index", day.slashed(), "Faster payment", "Rainy Day Pot", "-$pence", "Saving $index")
                        }

                        else -> {
                            MonzoRow("tx_e$index", day.slashed(), "Card payment", shop, "-$pence", "$shop $index")
                        }
                    }
                }
            everydayFile(number, rows)
        }
    apply(ImportRequest(files, now))
}

private suspend fun SampleContext.everydayFile(
    number: Int,
    rows: List<MonzoRow>,
): FileBatch = read("everyday-${number + 1}.csv", monzoCsv(rows), "Monzo")
