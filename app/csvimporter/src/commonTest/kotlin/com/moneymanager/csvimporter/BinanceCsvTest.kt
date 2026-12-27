package com.moneymanager.csvimporter

import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.Standing
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

class BinanceCsvTest {
    @Test
    fun `a signed deposit withdrawal reward and standalone fee use their own accounts`() =
        runTest {
            val rows =
                """
                User_ID,UTC_Time,Account,Operation,Coin,Change,Remark
                123,2025-01-01 10:00:00,Spot,Deposit,BTC,0.02,
                123,2025-01-02 10:00:00,Spot,Withdraw,BTC,-0.01,
                123,2025-01-03 10:00:00,Spot,Staking Rewards,BTC,1E-8,
                123,2025-01-04 10:00:00,Spot,Fee,BTC,-0.00001,
                """.trimIndent()
            val batch = assertIs<FileReading.Read>(readFile(SourceFile("export.csv", rows.encodeToByteArray()), NOW)).file.batch
            assertTrue(batch.unread.isEmpty())
            val records = batch.records
            assertEquals(
                listOf("0.02", "-0.01", "0.00000001", "-0.00001"),
                records.map { record ->
                    record.lines
                        .single { it.standing == Standing.Own }
                        .amount
                        .toString()
                },
            )
            val other =
                records.take(3).map { record ->
                    assertIs<LineAccount.Reported>(record.lines.single { it.standing == Standing.Claimed }.account)
                        .record.names
                        .singleOrNull()
                        ?.value
                }
            assertEquals(listOf(null, null, "Binance Staking Rewards"), other)
            assertIs<LineAccount.FeeOf>(
                records
                    .last()
                    .lines
                    .single { it.standing == Standing.Claimed }
                    .account,
            )
        }

    @Test
    fun `multiple fills in the same second form one trade with its fee`() =
        runTest {
            val rows =
                """
                User_ID,UTC_Time,Account,Operation,Coin,Change,Remark
                123,2025-01-01 10:00:00,Spot,Transaction Spend,USDT,-100,
                123,2025-01-01 10:00:00,Spot,Transaction Buy,BTC,0.01,
                123,2025-01-01 10:00:00,Spot,Transaction Fee,USDT,-1,
                123,2025-01-01 10:00:00,Spot,Transaction Spend,USDT,-100,
                123,2025-01-01 10:00:00,Spot,Transaction Buy,BTC,0.01,
                123,2025-01-01 10:00:00,Spot,Transaction Fee,USDT,-1,
                """.trimIndent()
            val batch = assertIs<FileReading.Read>(readFile(SourceFile("export.csv", rows.encodeToByteArray()), NOW)).file.batch
            assertTrue(batch.unread.isEmpty())
            val record = batch.records.single()
            assertEquals(listOf("-202", "0.02"), record.lines.filter { it.standing == Standing.Own }.map { it.amount.toString() })
            val fees = record.lines.filter { it.account is LineAccount.FeeOf }
            assertEquals(listOf("1", "1"), fees.map { it.amount.toString() })
            assertTrue(record.lines.filter { it.standing == Standing.Own }.all { it.exchanged })
        }

    @Test
    fun `a legacy six column Binance export is not recognised`() =
        runTest {
            val csv = "UTC_Time,Account,Operation,Coin,Change,Remark\n2025-01-01 10:00:00,Spot,Deposit,BTC,1,"
            assertEquals(FileReading.NotRecognised, readFile(SourceFile("legacy.csv", csv.encodeToByteArray()), NOW))
        }

    private companion object {
        val NOW = Instant.parse("2026-01-01T00:00:00Z")
    }
}
