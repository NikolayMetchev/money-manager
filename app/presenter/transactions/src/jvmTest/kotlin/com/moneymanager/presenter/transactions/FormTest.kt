package com.moneymanager.presenter.transactions

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.Ledger
import com.moneymanager.database.integrityProblems
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.createCategory
import com.moneymanager.importer.createEntity
import com.moneymanager.presenter.parts.SaveQueues
import com.moneymanager.presenter.parts.Saves
import com.moneymanager.query.DetailQueries
import com.moneymanager.query.TransactionDetail
import com.moneymanager.tasks.TaskManager
import com.moneymanager.test.database.PAID_TIME
import com.moneymanager.test.database.PaidFile
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val TODAY = LocalDate(2026, 12, 20)

private class FormWorld(
    ledger: Ledger,
    scope: CoroutineScope,
) {
    val database = ledger.database
    private var later = Instant.parse("2026-12-20T00:00:00Z").toEpochMilliseconds()
    val stamp = { Instant.fromEpochMilliseconds(++later).onTestDevice() }
    val pages = TransactionPages(ledger, stamp, SaveQueues(scope, TaskManager(scope)), TimeZone.UTC)
    val details = DetailQueries(database)
    var refusals = emptyMap<Long, String>()

    suspend fun asset(code: String): Long =
        pages
            .choices()
            .assets
            .firstOrNull { it.symbol == code }
            ?.id ?: database.createEntity(EntityKind.ASSET, code, stamp())

    suspend fun known(name: String): FormAccount.Known {
        val found = pages.choices().accounts.firstOrNull { it.name == name }
        val id = found?.let { (it.key as AccountKey.Linked).id }
        return FormAccount.Known(id ?: database.createEntity(EntityKind.ACCOUNT, name, stamp()), name)
    }

    suspend fun settled(): Saves<Long, List<String>> {
        var state = pages.saves.state.first { !it.busy || it.asking != null }
        while (state.asking != null) {
            pages.saves.answer(true)
            state = pages.saves.state.first { !it.busy }
        }
        refusals = state.refused
        return state
    }

    suspend fun transactions(): List<Long> =
        database.read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.transaction_id }
            .distinct()

    suspend fun open(id: Long?) = assertNotNull(pages.openForm(id, TODAY))

    /** Saves [change] of the transaction [id], or adds one, and returns it. */
    suspend fun save(
        id: Long?,
        everywhere: AccountScope? = null,
        change: suspend (PaymentForm) -> PaymentForm,
    ): TransactionDetail {
        val before = transactions().toSet()
        val open = open(id)
        val form = change(open.form)
        val names = pages.choices().assets.associate { it.id to it.symbol }
        val problems = pages.problems(open, form, TODAY) { names[it].orEmpty() }
        assertTrue(problems.none, problems.toString())
        pages.save(open, form, TODAY, everywhere)
        settled()
        assertEquals(emptyMap(), refusals)
        val made = id ?: (transactions() - before).first()
        return assertNotNull(details.transaction(made))
    }

    suspend fun import(file: PaidFile): TransactionDetail {
        val before = transactions().toSet()
        database.applyRequest(ImportRequest(listOf(file.batch()), stamp()))
        return assertNotNull(details.transaction((transactions() - before).single()))
    }
}

private fun TransactionDetail.ends() =
    legs
        .map { "${it.leg.account.name} ${it.leg.amount} ${it.leg.asset.symbol}" }
        .sorted()

class FormTest {
    private fun world(test: suspend FormWorld.() -> Unit) =
        runTest {
            withTestLedger { ledger ->
                val database = ledger.database
                FormWorld(ledger, backgroundScope).test()
                assertEquals(emptyList(), database.integrityProblems())
            }
        }

    private suspend fun FormWorld.payment(code: String = "GBP"): TransactionDetail {
        val asset = asset(code)
        return save(null) {
            it
                .copy(date = "2026-12-01", description = "Dinner")
                .from(FormAccount.Typed("Wallet"))
                .to(FormAccount.Typed("Corner Shop"))
                .amount("4.50")
                .asset(asset)
        }
    }

    private fun line(
        account: FormAccount,
        amount: String,
        asset: Long,
    ) = FormLine(account, amount, asset)

    @Test
    fun `an exchange is added with a fee in a third coin and is shown as one`() =
        world {
            val account = known("Coin exchange")
            val btc = asset("BTC")
            val eth = asset("ETH")
            val bnb = asset("BNB")
            val added =
                save(null) {
                    it.copy(
                        date = "2026-12-01",
                        description = "Swap",
                        more = true,
                        exchange = true,
                        gave = listOf(line(account, "1", btc)),
                        received = listOf(line(account, "15", eth)),
                        fees = listOf(FormFee(account, "0.02", bnb)),
                    )
                }
            assertEquals(
                listOf(
                    "Coin exchange -0.02 BNB",
                    "Coin exchange -1 BTC",
                    "Coin exchange 15 ETH",
                    "Coin exchange Fees 0.02 BNB",
                ),
                added.ends(),
            )
            val form = open(added.id).form
            assertTrue(form.exchange)
            assertEquals("0.02", form.fees.single().amount)

            val changed = save(added.id) { it.copy(received = listOf(it.received.single().copy(amount = "16"))) }
            assertTrue("Coin exchange 16 ETH" in changed.ends(), changed.ends().toString())
            val renamed = save(added.id) { it.copy(description = "Swapped") }
            assertEquals(changed.ends(), renamed.ends())
        }

    @Test
    fun `an exchange of one currency for itself is refused`() =
        world {
            val account = known("Wallet")
            val pound = asset("GBP")
            val open = open(null)
            val form =
                open.form.copy(
                    date = "2026-12-01",
                    more = true,
                    exchange = true,
                    gave = listOf(line(account, "1", pound)),
                    received = listOf(line(account, "2", pound)),
                )
            assertEquals("An exchange gives one thing for another", pages.problems(open, form, TODAY).whole)
        }

    @Test
    fun `what doesn't add up is said and put right`() =
        world {
            val pound = asset("GBP")
            val everyday = known("Everyday card")
            val luigi = known("Luigi's")
            val bar = known("Bar Roma")
            val open = open(null)
            val form =
                open.form.copy(
                    date = "2026-12-01",
                    more = true,
                    gave = listOf(line(everyday, "60", pound)),
                    received = listOf(line(luigi, "40", pound), line(bar, "15", pound)),
                )
            val missing = form.missing().single()
            assertEquals("5 GBP was given, and nobody received it.", missingSentence(missing, "GBP"))
            assertEquals("5 GBP was given, and nobody received it.", pages.problems(open, form, TODAY) { "GBP" }.whole)

            assertEquals("45", form.putRight(missing, PutRight.GiveTo(0)).received[0].amount)
            assertEquals(FormAccount.Nobody, form.putRight(missing, PutRight.Nobody).received[2].account)
            val fee = form.putRight(missing, PutRight.Fee)
            assertEquals("55", fee.gave.single().amount)
            assertEquals(listOf(FormFee(everyday, "5", pound)), fee.fees)
            assertEquals(emptyList(), fee.missing())

            val added = save(null) { fee.copy(description = "Night out") }
            assertEquals(
                listOf(
                    "Bar Roma 15 GBP",
                    "Everyday card -5 GBP",
                    "Everyday card -55 GBP",
                    "Everyday card Fees 5 GBP",
                    "Luigi's 40 GBP",
                ),
                added.ends(),
            )
            val opened = open(added.id).form
            assertEquals(listOf("55"), opened.gave.map { it.amount })
            assertEquals(listOf("5"), opened.fees.map { it.amount })
        }

    @Test
    fun `an account is added to what a file says and can be taken away again`() =
        world {
            val paid = import(PaidFile("Everyday card", "-60", "LUIGIS 0412", "Luigi's"))
            val pound = asset("GBP")
            val bar = known("Bar Roma")
            val changed =
                save(paid.id) {
                    it.copy(
                        more = true,
                        received = listOf(it.received.single().copy(amount = "45"), line(bar, "15", pound)),
                    )
                }
            assertEquals(listOf("Bar Roma 15 GBP", "Everyday card -60 GBP", "Luigi's 45 GBP"), changed.ends())
            val opened = open(changed.id)
            val added = opened.form.received.single { it.account?.name == "Bar Roma" }
            assertEquals(setOf(added.leg), opened.added)
            val luigi = opened.form.received.single { it.account?.name == "Luigi's" }
            assertEquals("Everyday card.csv says 60", opened.corrections.single { it.at == FieldAt.Amount(luigi.leg!!) }.says)

            val back =
                save(changed.id) { form ->
                    val putBack = opened.corrections.single().putBack(form)
                    putBack.copy(received = putBack.received.filter { it.account?.name != "Bar Roma" })
                }
            assertEquals(listOf("Everyday card -60 GBP", "Luigi's 60 GBP"), back.ends())
        }

    @Test
    fun `a fee that the statement's amount holds is taken out of what arrived`() =
        world {
            val paid = import(PaidFile("Everyday card", "-650", "CARD PAYMENT", "Card"))
            val everyday = known("Everyday card")
            val pound = asset("GBP")
            val changed =
                save(paid.id) {
                    it.copy(
                        more = true,
                        gave = listOf(it.gave.single().copy(amount = "640")),
                        received = listOf(it.received.single().copy(amount = "640")),
                        fees = listOf(FormFee(everyday, "10", pound)),
                    )
                }
            assertEquals(
                listOf("Card 640 GBP", "Everyday card -650 GBP", "Everyday card Fees 10 GBP"),
                changed.ends(),
            )
            val opened = open(changed.id).form
            assertEquals("640", opened.gave.single().amount)
            assertEquals("10", opened.fees.single().amount)
        }

    @Test
    fun `what an amount was made of is typed apart from what a file says`() =
        world {
            val paid = import(PaidFile("Everyday card", "-50", "TESCO", "Tesco"))
            val changed =
                save(paid.id) {
                    it
                        .withPart(part = FormPart("Groceries", "32"))
                        .withPart(part = FormPart("Wine", "20"))
                        .withPart(part = FormPart("Saving", "-2"))
                }
            val tesco = changed.legs.single { it.leg.account.name == "Tesco" }
            assertEquals(
                listOf("Groceries" to "32", "Wine" to "20", "Saving" to "-2"),
                tesco.parts.map { it.description to it.amount.toString() },
            )
            assertEquals(paid.ends(), changed.ends())
            val line = open(changed.id).form.received.single()
            assertEquals("It adds up.", partsSentence(line, "GBP"))

            val fewer =
                save(changed.id) { it.copy(received = listOf(it.received.single().copy(parts = listOf(FormPart("Groceries", "46"))))) }
            val left = open(fewer.id).form.received.single()
            assertEquals("4 GBP isn't itemised.", partsSentence(left, "GBP"))
            assertEquals(FormPart("The rest", "4"), left.rest())

            val none = save(fewer.id) { it.copy(received = listOf(it.received.single().copy(parts = emptyList()))) }
            assertEquals(emptyList(), none.legs.flatMap { it.parts })
            assertEquals(1, none.records.size)
        }

    @Test
    fun `a corrected description and date say what the file says and are put back`() =
        world {
            val paid = import(PaidFile("Everyday card", "-60", "LUIGIS 0412", "Luigi's"))
            save(paid.id) { it.copy(description = "Dinner with Jo", date = "2026-11-30") }
            val opened = open(paid.id)
            assertEquals(
                listOf("Everyday card.csv says 1 December 2026", "Everyday card.csv says LUIGIS 0412"),
                opened.corrections.map { it.says },
            )
            val back = save(paid.id) { form -> opened.corrections.fold(form) { before, correction -> correction.putBack(before) } }
            assertEquals("LUIGIS 0412", back.description)
            assertEquals("2026-12-01", back.date)
            assertEquals(emptyList(), open(paid.id).corrections)
        }

    @Test
    fun `a changed account asks whether all the payments that name it move too`() =
        world {
            val first = import(PaidFile("Everyday card", "-60", "JO SAVINGS 1", "JO SAVINGS"))
            val second = import(PaidFile("Everyday card", "-20", "JO SAVINGS 2", "JO SAVINGS", LocalDate(2026, 11, 1), source = "November"))
            val jo = known("Jo")
            val open = open(first.id)
            val form = open.form.to(jo)
            val question = assertNotNull(pages.accountScope(open, form))
            assertEquals(2, question.count)
            assertEquals("JO SAVINGS", question.old.name)
            assertNull(question.statement)

            save(first.id, everywhere = question) { it.to(jo) }
            assertEquals(
                listOf("Everyday card -20 GBP", "Jo 20 GBP"),
                assertNotNull(details.transaction(second.id)).ends(),
            )
        }

    @Test
    fun `an account is changed although another record of the amount holds an earlier choice`() {
        for (chosen in 0..2) {
            world {
                val sources = listOf("September", "October", "November")
                sources.forEach {
                    database.applyRequest(
                        ImportRequest(listOf(PaidFile("Everyday card", "1000", "RECEIPT", "J SMITH", source = it).batch()), stamp()),
                    )
                }
                val id = transactions().single()
                val first = assertNotNull(details.transaction(id))
                val gave =
                    first.legs
                        .single { it.leg.amount < BigDecimal.ZERO }
                        .leg.id
                val lines = first.supporting.filter { it.leg == gave }.map { it.line }
                assertEquals(3, lines.size)
                val jo = known("Jo")
                database.applyRequest(
                    ImportRequest(
                        time = stamp(),
                        decisions = listOf(RequestDecision.CorrectAccount(lines[chosen], AnswerAccount.Known(jo.id))),
                    ),
                )
                assertEquals(listOf("Everyday card 1000 GBP", "Jo -1000 GBP"), assertNotNull(details.transaction(id)).ends())

                val sam = known("Sam")
                val changed = save(id) { it.from(sam) }
                assertEquals(listOf("Everyday card 1000 GBP", "Sam -1000 GBP"), changed.ends(), "choice on line $chosen")
            }
        }
    }

    @Test
    fun `changing the account that a statement is for points at the file`() =
        world {
            val paid = import(PaidFile("Everyday card", "-60", "LUIGIS 0412", "Luigi's"))
            val other = known("Joint card")
            val open = open(paid.id)
            val question = assertNotNull(pages.accountScope(open, open.form.from(other)))
            assertEquals("Everyday card.csv", question.statement?.name)
        }

    @Test
    fun `adding looks for the same payment first`() =
        world {
            import(PaidFile("Everyday card", "-50", "TESCO", "Tesco"))
            val pound = asset("GBP")
            val form =
                PaymentForm(date = "2026-12-03")
                    .from(known("Everyday card"))
                    .to(known("Tesco"))
                    .amount("50")
                    .asset(pound)
            assertEquals(
                listOf("Everyday card.csv already lists 50 GBP to Tesco on 1 December 2026"),
                pages.alreadyThere(form, TODAY).map { it.words },
            )
            assertEquals(emptyList(), pages.alreadyThere(form.amount("51"), TODAY))
            assertEquals(emptyList(), pages.alreadyThere(form.copy(date = "2026-12-20"), TODAY))
        }

    @Test
    fun `a typed payment is removed and one that a file says is not`() =
        world {
            val typed = payment()
            val paid = import(PaidFile("Everyday card", "-60", "LUIGIS 0412", "Luigi's"))
            assertEquals(true, pages.actions(typed.id)?.typed)
            assertEquals(false, pages.actions(paid.id)?.typed)

            pages.remove(typed.id)
            settled()
            assertNull(details.transaction(typed.id))
            pages.saves.undo()
            settled()
            assertEquals(2, transactions().size)

            pages.remove(paid.id)
            settled()
            assertEquals(setOf(paid.id), refusals.keys)
        }

    private suspend fun FormWorld.twoDates(): TransactionDetail {
        database.applyRequest(
            ImportRequest(
                listOf(
                    PaidFile("Everyday account", "-640", "CARD PAYMENT", "Everyday card", LocalDate(2026, 12, 5)).batch(),
                    PaidFile("Everyday card", "640", "PAYMENT RECEIVED", "Everyday account", LocalDate(2026, 12, 2)).batch(),
                ),
                PAID_TIME,
            ),
        )
        return assertNotNull(details.transaction(transactions().single()))
    }

    private fun TransactionDetail.dates() = legs.associate { it.leg.account.name to it.leg.date.take(10) }

    @Test
    fun `two sides counted on different days each have their date`() =
        world {
            val paid = twoDates()
            val opened = open(paid.id)
            assertTrue(opened.form.dated)
            assertEquals(
                "2026-12-05",
                opened.form.gave
                    .single()
                    .date,
            )
            assertEquals(
                "2026-12-02",
                opened.form.received
                    .single()
                    .date,
            )

            val changed = save(paid.id) { it.copy(gave = listOf(it.gave.single().copy(date = "2026-12-06"))) }
            assertEquals(mapOf("Everyday account" to "2026-12-06", "Everyday card" to "2026-12-02"), changed.dates())
            val again = open(changed.id)
            val correction = again.corrections.single { it.at is FieldAt.Date }
            assertEquals("Everyday account.csv says 5 December 2026", correction.says)
            val back = save(changed.id) { correction.putBack(it) }
            assertEquals(mapOf("Everyday account" to "2026-12-05", "Everyday card" to "2026-12-02"), back.dates())
        }

    @Test
    fun `a fee is paid by an account that is typed with the payment`() =
        world {
            val pound = asset("GBP")
            val card = FormAccount.Typed("Holiday card")
            val added =
                save(null) {
                    it.copy(
                        date = "2026-12-01",
                        description = "Dinner",
                        more = true,
                        gave = listOf(line(card, "40", pound)),
                        received = listOf(line(FormAccount.Typed("Trattoria"), "40", pound)),
                        fees = listOf(FormFee(card, "1.20", pound)),
                    )
                }
            assertEquals(
                listOf("Holiday card -1.2 GBP", "Holiday card -40 GBP", "Holiday card Fees 1.2 GBP", "Trattoria 40 GBP"),
                added.ends(),
            )
            assertEquals(1, pages.choices().accounts.count { it.name == "Holiday card" })
        }

    @Test
    fun `a form says what changed while it was open and keeps what was typed`() =
        world {
            val paid = import(PaidFile("Everyday card", "-60", "LUIGIS 0412", "Luigi's"))
            val food = database.createCategory("Food", null, PAID_TIME)
            val opened = open(paid.id)
            val typed = opened.form.copy(description = "Dinner with Jo")

            save(paid.id) { it.amount("64") }
            pages.categorise(paid.id, food)
            settled()
            val carried = carried(opened, typed, open(paid.id), pages.choices())
            assertEquals(
                listOf("The amount of Everyday card is now 64 GBP", "The amount of Luigi's is now 64 GBP", "The category is now Food"),
                carried.says.sorted(),
            )
            assertEquals("Dinner with Jo", carried.form.description)
            assertEquals("64", carried.form.amount)
            assertEquals(food, carried.form.category)

            pages.save(carried.open, carried.form, TODAY)
            settled()
            val saved = assertNotNull(details.transaction(paid.id))
            assertEquals("Dinner with Jo", saved.description)
            assertEquals(listOf("Everyday card -64 GBP", "Luigi's 64 GBP"), saved.ends())
            assertEquals(food, saved.category?.id)
        }

    @Test
    fun `what was typed of an amount stays when the payment changed meanwhile`() =
        world {
            val paid = import(PaidFile("Everyday card", "-60", "LUIGIS 0412", "Luigi's"))
            val opened = open(paid.id)
            val typed = opened.form.amount("70")
            save(paid.id) { it.copy(description = "Dinner") }
            val carried = carried(opened, typed, open(paid.id), pages.choices())
            assertEquals(listOf("The description is now Dinner"), carried.says)
            assertEquals("70", carried.form.amount)
            assertEquals("Dinner", carried.form.description)
        }

    @Test
    fun `an exchange says its price while it is typed`() =
        world {
            val account = known("Coin exchange")
            val btc = asset("BTC")
            val eth = asset("ETH")
            val form =
                PaymentForm(
                    exchange = true,
                    more = true,
                    gave = listOf(line(account, "1", btc)),
                    received = listOf(line(account, "15", eth)),
                )
            val names = mapOf(btc to "BTC", eth to "ETH")
            assertEquals("1 BTC was 15 ETH", form.price { names.getValue(it) })
        }

    @Test
    fun `a refreshed payment shows its changed dates and keeps what was typed`() {
        val line = FormLine(account = FormAccount.Typed("Card"), leg = 1, date = "2026-12-01")
        val form = PaymentForm(date = "2026-12-01", gave = listOf(line))
        val was = OpenForm(1, form)
        val refreshed = was.copy(form = form.copy(date = "2026-12-02", gave = listOf(line.copy(date = "2026-12-03"))))

        val result = carried(was, form.copy(description = "Dinner"), refreshed, Choices())

        assertEquals(listOf("The date is now 2 December 2026", "The date of Card is now 3 December 2026"), result.says)
        assertEquals("Dinner", result.form.description)
    }
}
