package com.moneymanager.csvimporter

import com.moneymanager.apiimporter.readDownload
import com.moneymanager.apiimporter.replay
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.Standing
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

class MonzoTest {
    @Test
    fun `CSV distinguishes a Monzo customer from a faster payment and keeps the identifier`() =
        runTest {
            val csv =
                """
                Transaction ID,Date,Time,Type,Name,Amount,Currency,Local amount,Local currency,Description
                tx_1,01/01/2025,09:00:00,Monzo-to-Monzo,Alice Example,-12,GBP,-12,GBP,Sent
                tx_2,01/01/2025,09:01:00,Faster payment,Alice Example,15,GBP,15,GBP,Received
                tx_3,01/01/2025,09:02:00,Card payment,EXAMPLE SHOP,-8,GBP,-10,EUR,Purchase
                """.trimIndent()
            val account = AccountRecord(listOf(Fact("Monzo")), emptyList())
            val reading = assertIs<FileReading.Read>(readFile(SourceFile("monzo.csv", csv.encodeToByteArray(), account), NOW))
            val records = reading.file.batch.records
            assertTrue(
                reading.file.batch.unread
                    .isEmpty(),
            )
            val customer = assertIs<LineAccount.Reported>(records[0].lines.single { it.standing == Standing.Claimed }.account).record
            assertEquals("Monzo Alice Example", customer.names.single().value)
            assertEquals(
                "Alice Example",
                customer.owners
                    .single()
                    .value.names
                    .single()
                    .value,
            )
            assertEquals("tx_1", records[0].identifiers.single().value)
            val ordinary = assertIs<LineAccount.Reported>(records[1].lines.single { it.standing == Standing.Claimed }.account).record
            assertEquals("Alice Example", ordinary.names.single().value)
            assertTrue(ordinary.owners.isEmpty())
            assertEquals(listOf("-8", "10"), records[2].lines.map { it.amount.toString() })
            assertTrue(records[2].lines.all { it.exchanged })
        }

    @Test
    fun `API replay keeps account scope and minor units and bank details and foreign fees and declines`() {
        val strategy = builtInStrategies.single { it.name == "Monzo" }
        val answers =
            listOf(
                "https://api.monzo.com/accounts" to ACCOUNTS,
                "https://api.monzo.com/transactions?account_id=personal&limit=100" to
                    """
                    {"transactions":[
                      {"id":"tx_1","created":"2025-01-01T10:00:00Z","amount":-1250,"currency":"GBP",
                       "description":"Payment","counterparty":{"name":"Example","sort_code":"001122","account_number":"12345678"}},
                      {"id":"tx_2","created":"2025-01-01T10:01:00Z","amount":-1250,"currency":"GBP",
                       "description":"Cash","local_amount":-1500,"local_currency":"EUR","atm_fees_detailed":{"fee_amount":50}},
                      {"id":"tx_3","created":"2025-01-01T10:02:00Z","amount":-350,"currency":"GBP","description":"Decline","decline_reason":"INSUFFICIENT_FUNDS"}
                    ]}
                    """.trimIndent(),
            )
        val download = strategy.replay(answers, NOW)
        assertTrue(download.errors.isEmpty())
        val output = strategy.readDownload(download.exchanges)
        assertTrue(output.unread.isEmpty())
        val records = output.records
        assertEquals(3, records.size)
        val own = records[0].lines.single { it.standing == Standing.Own }
        assertEquals("-12.5", own.amount.toString())
        val ownAccount = assertIs<LineAccount.Reported>(own.account).record
        assertEquals("Monzo", ownAccount.names.single().value)
        assertEquals(
            "Alice Example",
            ownAccount.owners
                .single()
                .value.names
                .single()
                .value,
        )
        val other = assertIs<LineAccount.Reported>(records[0].lines.single { it.standing == Standing.Claimed }.account).record
        assertTrue(other.identifiers.any { it.value == AccountIdentifier.BankAccount("GB", "001122", "12345678") })
        val fee = records[1].lines.single { it.account is LineAccount.FeeOf }
        assertEquals("0.5", fee.amount.toString())
        assertEquals(
            "15",
            records[1]
                .lines
                .single { it.standing == Standing.Claimed && it.exchanged }
                .amount
                .toString(),
        )
        assertIs<com.moneymanager.domain.model.Outcome.Declined>(records[2].outcome)
    }

    @Test
    fun `API replay only reads the sending side of an own currency exchange`() {
        val strategy = builtInStrategies.single { it.name == "Monzo" }
        val answers =
            listOf(
                "https://api.monzo.com/accounts" to ACCOUNTS,
                "https://api.monzo.com/transactions?account_id=personal" to
                    """{"transactions":[{"id":"tx_in","created":"2025-01-01T10:00:01Z","amount":800,""" +
                    """"currency":"GBP","local_amount":1000,"local_currency":"EUR",""" +
                    """"scheme":"multi_currency_account_conversion","counterparty":{"account_id":"euro"}}]}""",
                "https://api.monzo.com/transactions?account_id=euro" to
                    """{"transactions":[{"id":"tx_out","created":"2025-01-01T10:00:00Z","amount":-1000,""" +
                    """"currency":"EUR","local_amount":-800,"local_currency":"GBP",""" +
                    """"scheme":"multi_currency_account_conversion","counterparty":{"account_id":"personal",""" +
                    """"account_name":"Personal"}}]}""",
            )
        val replay = strategy.replay(answers, NOW)
        assertTrue(replay.errors.isEmpty())
        val output = strategy.readDownload(replay.exchanges)
        assertTrue(output.unread.isEmpty())
        val record = output.records.single()
        assertEquals(listOf("-10", "8"), record.lines.map { it.amount.toString() })
        assertEquals("tx_out", record.identifiers.single().value)
        assertTrue(record.lines.all { it.exchanged })
    }

    @Test
    fun `Monzo continues paging past declined transactions`() =
        runTest {
            val strategy = builtInStrategies.single { it.name == "Monzo" }
            val firstPage =
                (1..100).joinToString(",") { index ->
                    """{"id":"declined_$index","created":"2025-01-02T10:00:00Z","amount":-100,"currency":"GBP",""" +
                        """"description":"Declined","decline_reason":"INSUFFICIENT_FUNDS"}"""
                }
            val server =
                FakeServer { call, _ ->
                    when {
                        call.url.endsWith("/accounts") -> {
                            ok(ACCOUNTS)
                        }

                        call.parameter("account_id") == "euro" -> {
                            ok("""{"transactions":[]}""")
                        }

                        call.parameter("before") == null -> {
                            ok("""{"transactions":[$firstPage]}""")
                        }

                        else -> {
                            ok(
                                """{"transactions":[{"id":"paid","created":"2025-01-01T10:00:00Z","amount":-200,""" +
                                    """"currency":"GBP","description":"Paid"}]}""",
                            )
                        }
                    }
                }
            val download = downloader(strategy, server, NOW, mapOf("token" to "test")).download()
            assertTrue(download.errors.isEmpty())
            assertTrue(server.calls.any { it.parameter("before") == "2025-01-02T10:00:00Z" })
            val output = strategy.readDownload(download.exchanges)
            assertTrue(output.unread.isEmpty())
            assertEquals(101, output.records.size)
            assertEquals(1, output.records.count { it.outcome == com.moneymanager.domain.model.Outcome.Happened })
        }

    @Test
    fun `API distinguishes stable IDs IBANs and ephemeral counterparties`() {
        val strategy = builtInStrategies.single { it.name == "Monzo" }
        val response =
            """
            {"transactions":[
            {"id":"tx1","created":"2025-01-01T10:00:00Z","amount":100,"currency":"GBP","description":"Payment",
             "counterparty":{"name":"Alex Example","account_number":"GB82WEST12345698765432","id":"counterparty_1","user_id":"user_alex","beneficiary_account_type":"Personal"}},
            {"id":"tx2","created":"2025-01-01T10:00:00Z","amount":100,"currency":"GBP","description":"Payment",
             "counterparty":{"name":"Alex Example","account_number":"GB29NWBK60161331926819","id":"counterparty_2","user_id":"anonuser_test","beneficiary_account_type":"Personal"}}
            ]}
            """.trimIndent()
        val replay =
            strategy.replay(
                listOf("https://api.monzo.com/accounts" to ACCOUNTS, "https://api.monzo.com/transactions?account_id=personal" to response),
                NOW,
            )
        val records = strategy.readDownload(replay.exchanges).records

        fun account(index: Int) =
            assertIs<LineAccount.Reported>(records[index].lines.single { it.standing == Standing.Claimed }.account).record
        assertTrue(account(0).identifiers.any { it.value == AccountIdentifier.Iban("GB82WEST12345698765432") })
        assertTrue(account(1).identifiers.any { it.value == AccountIdentifier.Iban("GB29NWBK60161331926819") })
        assertTrue(account(0).identifiers.any { it.value == AccountIdentifier.Other("Monzo counterparty id", "counterparty_1") })
        assertTrue(account(1).identifiers.none { it.value is AccountIdentifier.Other })
        assertEquals(
            "user_alex",
            account(0)
                .owners
                .single()
                .value.identifiers
                .single()
                .value.value,
        )
        assertTrue(
            account(1)
                .owners
                .single()
                .value.identifiers
                .isEmpty(),
        )
    }

    private companion object {
        val NOW = Instant.parse("2026-01-01T00:00:00Z")
        const val ACCOUNTS =
            """{"accounts":[{"id":"personal","type":"uk_retail","currency":"GBP",""" +
                """"owners":[{"preferred_name":"Alice Example","user_id":"user_test"}]},{"id":"euro",""" +
                """"type":"uk_multi_currency_personal_eur","currency":"EUR",""" +
                """"owners":[{"preferred_name":"Alice Example","user_id":"user_test"}]}]}"""
    }
}
