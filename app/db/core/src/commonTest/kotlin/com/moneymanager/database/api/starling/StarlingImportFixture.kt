package com.moneymanager.database.api.starling
import com.moneymanager.test.database.DbTest
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

internal const val STARLING_IMPORT_ACCOUNT_UID = "11111111-1111-1111-1111-111111111111"
internal const val STARLING_IMPORT_CATEGORY_UID = "22222222-2222-2222-2222-222222222222"
private const val NEXT_CURSOR = "33333333-3333-3333-3333-333333333333"

private const val ACCOUNTS_JSON =
    """
{
  "accounts": [
    {
      "accountUid": "$STARLING_IMPORT_ACCOUNT_UID",
      "accountType": "PRIMARY",
      "defaultCategory": "$STARLING_IMPORT_CATEGORY_UID",
      "currency": "GBP",
      "createdAt": "2021-01-01T00:00:00.000Z",
      "name": "Personal"
    }
  ]
}
    """.trimIndent()

/** The own account's bank details, as returned by Starling's per-account identifiers endpoint. */
internal const val STARLING_IMPORT_IDENTIFIERS_JSON =
    """
{
  "accountIdentifier": "55556666",
  "bankIdentifier": "099999",
  "iban": "GB00SRLG09999955556666",
  "bic": "SRLGGB2L"
}
    """.trimIndent()

/**
 * One outgoing and one incoming feed item. The direction (IN/OUT) — not the amount sign — determines
 * which side is the user's account; amounts are integer minor units. The MERCHANT counterparty is not
 * a person; the SENDER one is, so it should gain a linked person/owner.
 */
internal const val STARLING_IMPORT_FEED_JSON =
    """
{
  "feedItems": [
    {
      "feedItemUid": "f1",
      "categoryUid": "$STARLING_IMPORT_CATEGORY_UID",
      "amount": { "currency": "GBP", "minorUnits": 1250 },
      "direction": "OUT",
      "transactionTime": "2024-06-03T09:15:00.000Z",
      "reference": "COFFEE SHOP",
      "counterPartyType": "MERCHANT",
      "counterPartyUid": "cp-coffee",
      "counterPartyName": "Coffee Shop"
    },
    {
      "feedItemUid": "f2",
      "categoryUid": "$STARLING_IMPORT_CATEGORY_UID",
      "amount": { "currency": "GBP", "minorUnits": 50000 },
      "direction": "IN",
      "transactionTime": "2024-06-02T14:30:00.000Z",
      "reference": "SALARY",
      "counterPartyType": "SENDER",
      "counterPartyUid": "cp-acme",
      "counterPartyName": "ACME Ltd",
      "counterPartySubEntityIdentifier": "040004",
      "counterPartySubEntitySubIdentifier": "12345678"
    }
  ]
}
    """.trimIndent()

/**
 * Two incoming feed items from what Starling reports as two different counterparties (distinct
 * counterPartyUid and counterPartyName) but the SAME bank account (sub-entity sort code + account
 * number). They must collapse into a single counterparty account, since the uid is per-payment.
 */
internal const val FEED_SAME_BANK_JSON =
    """
{
  "feedItems": [
    {
      "feedItemUid": "f1",
      "categoryUid": "$STARLING_IMPORT_CATEGORY_UID",
      "amount": { "currency": "GBP", "minorUnits": 1000 },
      "direction": "IN",
      "transactionTime": "2024-06-02T14:30:00.000Z",
      "reference": "PAYMENT ONE",
      "counterPartyType": "SENDER",
      "counterPartyUid": "cp-one",
      "counterPartyName": "ACME Ltd",
      "counterPartySubEntityIdentifier": "040004",
      "counterPartySubEntitySubIdentifier": "12345678"
    },
    {
      "feedItemUid": "f2",
      "categoryUid": "$STARLING_IMPORT_CATEGORY_UID",
      "amount": { "currency": "GBP", "minorUnits": 2000 },
      "direction": "IN",
      "transactionTime": "2024-06-03T14:30:00.000Z",
      "reference": "PAYMENT TWO",
      "counterPartyType": "SENDER",
      "counterPartyUid": "cp-two",
      "counterPartyName": "ACME Limited",
      "counterPartySubEntityIdentifier": "040004",
      "counterPartySubEntitySubIdentifier": "12345678"
    }
  ]
}
    """.trimIndent()

/**
 * Two settled items plus one DECLINED item. Declined feed items never moved money, so they are
 * imported (for the record) but excluded from balances — mirroring Monzo's `decline_reason` handling.
 */
internal const val FEED_WITH_DECLINED_JSON =
    """
{
  "feedItems": [
    {
      "feedItemUid": "f1",
      "categoryUid": "$STARLING_IMPORT_CATEGORY_UID",
      "amount": { "currency": "GBP", "minorUnits": 1250 },
      "direction": "OUT",
      "status": "SETTLED",
      "transactionTime": "2024-06-03T09:15:00.000Z",
      "reference": "COFFEE SHOP",
      "counterPartyName": "Coffee Shop"
    },
    {
      "feedItemUid": "f2",
      "categoryUid": "$STARLING_IMPORT_CATEGORY_UID",
      "amount": { "currency": "GBP", "minorUnits": 50000 },
      "direction": "IN",
      "status": "SETTLED",
      "transactionTime": "2024-06-02T14:30:00.000Z",
      "reference": "SALARY",
      "counterPartyName": "ACME Ltd"
    },
    {
      "feedItemUid": "f3",
      "categoryUid": "$STARLING_IMPORT_CATEGORY_UID",
      "amount": { "currency": "GBP", "minorUnits": 200000 },
      "direction": "OUT",
      "status": "DECLINED",
      "transactionTime": "2024-06-04T11:00:00.000Z",
      "reference": "CRYPTO.COM",
      "counterPartyName": "Crypto.com"
    }
  ]
}
    """.trimIndent()

/** A single incoming item from a SENDER counterparty whose name matches the account holder (Ada Lovelace). */
internal const val FEED_HOLDER_COUNTERPARTY_JSON =
    """
{
  "feedItems": [
    {
      "feedItemUid": "f1",
      "categoryUid": "$STARLING_IMPORT_CATEGORY_UID",
      "amount": { "currency": "GBP", "minorUnits": 50000 },
      "direction": "IN",
      "transactionTime": "2024-06-02T14:30:00.000Z",
      "reference": "REPAYMENT",
      "counterPartyType": "SENDER",
      "counterPartyUid": "cp-ada",
      "counterPartyName": "Ada Lovelace"
    }
  ]
}
    """.trimIndent()

private const val ACCOUNT_HOLDER_JSON =
    """
{
  "title": "Ms",
  "firstName": "Ada",
  "lastName": "Lovelace",
  "dateOfBirth": "1990-01-01",
  "email": "ada@example.com"
}
    """.trimIndent()

internal abstract class StarlingImportFixture : DbTest() {
    override val installBuiltInStrategies: Boolean = true

    // Pass a per-test list to capture feed request URLs; kept local so tests stay isolated.
    protected fun mockEngine(
        feedJson: String = STARLING_IMPORT_FEED_JSON,
        feedRequestUrls: MutableList<String>? = null,
        accountsJson: String = ACCOUNTS_JSON,
        identifiersJson: String? = null,
        paginateAndRateLimit: Boolean = false,
    ) = MockEngine { request ->
        val url = request.url.toString()
        val json =
            when {
                url.contains("/account-holder/individual") -> {
                    ACCOUNT_HOLDER_JSON
                }

                url.contains("/identifiers") -> {
                    identifiersJson ?: error("Unexpected identifiers request: $url")
                }

                url.contains("/feed/account/") -> {
                    feedRequestUrls?.add(url)
                    assertTrue(request.url.encodedPath.endsWith("/paginated-transactions"))
                    val start = Instant.parse(assertNotNull(request.url.parameters["minTransactionTimestamp"]))
                    val end = Instant.parse(assertNotNull(request.url.parameters["maxTransactionTimestamp"]))
                    assertTrue(end - start > 365.days)
                    assertEquals(null, request.url.parameters["changesSince"])
                    assertEquals(null, request.url.parameters["limit"])
                    if (paginateAndRateLimit && feedRequestUrls?.size == 1) {
                        return@MockEngine respond("", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "0"))
                    }
                    val items =
                        Json
                            .parseToJsonElement(feedJson)
                            .jsonObject
                            .getValue("feedItems")
                            .jsonArray
                    val inRange =
                        items.filter {
                            Instant.parse(
                                it.jsonObject
                                    .getValue("transactionTime")
                                    .jsonPrimitive.content,
                            ) in
                                start..end
                        }
                    val cursor = request.url.parameters["cursor"]
                    val links = mutableMapOf<String, JsonPrimitive>()
                    val page =
                        when {
                            !paginateAndRateLimit -> {
                                inRange
                            }

                            cursor == null -> {
                                links["next"] = JsonPrimitive("https://other.example/feed?cursor=$NEXT_CURSOR&pageToFetch=NEXT&limit=1")
                                inRange.take(1)
                            }

                            else -> {
                                assertEquals(NEXT_CURSOR, cursor)
                                assertEquals("NEXT", request.url.parameters["pageToFetch"])
                                inRange.drop(1)
                            }
                        }
                    JsonObject(mapOf("feedItems" to JsonArray(page), "links" to JsonObject(links))).toString()
                }

                url.contains("/api/v2/accounts") -> {
                    accountsJson
                }

                else -> {
                    error("Unexpected request: $url")
                }
            }
        respond(content = json, status = HttpStatusCode.OK, headers = headersOf(HttpHeaders.ContentType, "application/json"))
    }
}
