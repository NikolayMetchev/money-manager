package com.moneymanager.ui.monzo
import com.moneymanager.apiimporter.discoverApiCounterpartiesToCreate
import com.moneymanager.apiimporter.downloadApiSessionAccounts
import com.moneymanager.apiimporter.downloadApiSessionTransactions
import com.moneymanager.apiimporter.importApiSessionTransactions
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AuditType
import com.moneymanager.domain.model.DeviceInfo
import com.moneymanager.domain.model.JsonPath
import com.moneymanager.domain.model.Person
import com.moneymanager.domain.model.PersonId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.rules.ForeignAmount
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.model.rules.StrategyRule
import com.moneymanager.domain.model.rules.ValueExpr
import com.moneymanager.rest.ApiSessionTrafficRecorder
import com.moneymanager.rest.createApiClient
import com.moneymanager.test.database.DbTest
import com.moneymanager.test.database.createAccount
import com.moneymanager.test.database.createPerson
import com.moneymanager.test.database.hasDisplayValue
import com.moneymanager.test.database.updateAccount
import com.moneymanager.test.database.upsertCurrencyByCode
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Anonymised Monzo account used across fixtures.
 * Fields not relevant to the import are omitted; the parser only reads:
 *   id, description (accounts) / created, amount, currency, description,
 *   merchant.name, counterparty.name (transactions).
 */
private const val ACCOUNT_ID = "acc_00009TEST000000000001"
private const val ACCOUNT_DESCRIPTION = "user_00009TEST000000user"

private const val ACCOUNTS_JSON =
    """
{
  "accounts": [
    {
      "id": "$ACCOUNT_ID",
      "closed": false,
      "created": "2022-01-01T00:00:00.000Z",
      "description": "$ACCOUNT_DESCRIPTION",
      "type": "uk_retail",
      "currency": "GBP"
    }
  ]
}
    """.trimIndent()

private const val SHARED_OWNER_SECOND_ACCOUNT_ID = "acc_00009TEST000000000099"

private const val ACCOUNTS_WITH_SHARED_OWNER_ID_JSON =
    """
{
  "accounts": [
    {
      "id": "$ACCOUNT_ID",
      "closed": false,
      "created": "2022-01-01T00:00:00.000Z",
      "description": "$ACCOUNT_DESCRIPTION",
      "type": "uk_retail",
      "currency": "GBP",
      "owners": [
        { "user_id": "user_shared_001", "preferred_name": "Alice Example" }
      ]
    },
    {
      "id": "$SHARED_OWNER_SECOND_ACCOUNT_ID",
      "closed": false,
      "created": "2022-01-02T00:00:00.000Z",
      "description": "joint_00009TEST000000001",
      "type": "uk_retail",
      "currency": "GBP",
      "owners": [
        { "user_id": "user_shared_001", "preferred_name": "Alice Smith" }
      ]
    }
  ]
}
    """.trimIndent()

/** One ordinary transaction per shared-owner account, so neither is pruned for lack of activity. */
private const val SHARED_OWNER_FIRST_ACCOUNT_ACTIVITY_JSON =
    """
{
  "transactions": [
    {
      "id": "tx_00009TEST_SHAREDOWNER1",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-03T09:15:00.000Z",
      "amount": -1250,
      "currency": "GBP",
      "description": "COFFEE SHOP LTD LONDON GBR",
      "merchant": { "name": "Coffee Shop Ltd" },
      "counterparty": {}
    }
  ]
}
    """.trimIndent()

private const val SHARED_OWNER_SECOND_ACCOUNT_ACTIVITY_JSON =
    """
{
  "transactions": [
    {
      "id": "tx_00009TEST_SHAREDOWNER2",
      "account_id": "$SHARED_OWNER_SECOND_ACCOUNT_ID",
      "created": "2024-06-04T09:15:00.000Z",
      "amount": -2500,
      "currency": "GBP",
      "description": "SOME OTHER SHOP LONDON GBR",
      "merchant": { "name": "Some Other Shop" },
      "counterparty": {}
    }
  ]
}
    """.trimIndent()

/**
 * Four anonymised transactions plus one declined transaction:
 *   tx1 – outgoing payment to a merchant  (amount negative, merchant.name set)
 *   tx2 – incoming payment from a person  (amount positive, counterparty.name set)
 *   tx3 – outgoing direct debit           (amount negative, description only)
 *   tx4 – zero-amount card verification   (amount zero)
 *   tx5 – DECLINED outgoing payment       (decline_reason set — must be skipped)
 */
private const val TRANSACTIONS_PAGE_1_JSON =
    """
{
  "transactions": [
    {
      "id": "tx_00009TEST000000000001",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-03T09:15:00.000Z",
      "amount": -1250,
      "currency": "GBP",
      "description": "COFFEE SHOP LTD LONDON GBR",
      "merchant": { "name": "Coffee Shop Ltd" },
      "counterparty": {}
    },
    {
      "id": "tx_00009TEST000000000002",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-02T14:30:00.000Z",
      "amount": 50000,
      "currency": "GBP",
      "description": "Sent from Alice",
      "merchant": null,
      "counterparty": { "name": "Alice Example" }
    },
    {
      "id": "tx_00009TEST000000000003",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-01T08:00:00.000Z",
      "amount": -9999,
      "currency": "GBP",
      "description": "EXAMPLE DIRECT DEBIT",
      "merchant": null,
      "counterparty": {}
    },
    {
      "id": "tx_00009TEST000000000004",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-05-31T10:00:00.000Z",
      "amount": 0,
      "currency": "GBP",
      "description": "CRV*Card Verification",
      "merchant": null,
      "counterparty": {}
    },
    {
      "id": "tx_00009TEST000000000005",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-05-30T12:00:00.000Z",
      "amount": -30000,
      "currency": "GBP",
      "description": "DECLINED PAYMENT ATTEMPT",
      "decline_reason": "INVALID_PIN",
      "merchant": { "name": "Some Merchant" },
      "counterparty": {}
    }
  ]
}
    """.trimIndent()

private const val EMPTY_TRANSACTIONS_JSON = """{ "transactions": [] }"""

private const val TRANSACTIONS_WITH_COUNTERPARTY_IDS_JSON =
    """
{
  "transactions": [
    {
      "id": "tx_00009TEST000000000020",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-04T09:15:00.000Z",
      "amount": -1250,
      "currency": "GBP",
      "description": "PAYMENT TO ALICE",
      "merchant": null,
      "counterparty": { "id": "cp_alice_001", "name": "Alice" }
    },
    {
      "id": "tx_00009TEST000000000021",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-05T09:15:00.000Z",
      "amount": 2500,
      "currency": "GBP",
      "description": "PAYMENT FROM ALICE SMITH",
      "merchant": null,
      "counterparty": { "id": "cp_alice_001", "name": "Alice Smith" }
    }
  ]
}
    """.trimIndent()

private const val TRANSACTIONS_WITH_BANK_COUNTERPARTY_JSON =
    """
{
  "transactions": [
    {
      "id": "tx_00009TEST000000000030",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-04T09:15:00.000Z",
      "amount": -1250,
      "currency": "GBP",
      "description": "PAYWARD LTD",
      "merchant": null,
      "counterparty": { "account_number": "29900313", "name": "PAYWARD LTD", "sort_code": "041307" }
    },
    {
      "id": "tx_00009TEST000000000031",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-05T09:15:00.000Z",
      "amount": -2500,
      "currency": "GBP",
      "description": "Payward Ltd.",
      "merchant": null,
      "counterparty": { "account_number": "29900313", "name": "Payward Ltd.", "sort_code": "041307" }
    }
  ]
}
    """.trimIndent()

private const val TRANSACTIONS_WITH_PERSONAL_COUNTERPARTY_JSON =
    """
{
  "transactions": [
    {
      "id": "tx_00009TEST000000000040",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-06T09:15:00.000Z",
      "amount": -1250,
      "currency": "GBP",
      "description": "Sent to John Doe",
      "merchant": null,
      "counterparty": {
        "account_number": "12345678",
        "beneficiary_account_type": "Personal",
        "name": "John Doe",
        "sort_code": "040404",
        "user_id": "anonuser_95515c2ea95c19a58aad7b"
      }
    },
    {
      "id": "tx_00009TEST000000000041",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-07T09:15:00.000Z",
      "amount": 2500,
      "currency": "GBP",
      "description": "Received from John Doe",
      "merchant": null,
      "counterparty": {
        "account_number": "87654321",
        "beneficiary_account_type": "Personal",
        "name": "John Q. Doe",
        "sort_code": "050505",
        "user_id": "anonuser_95515c2ea95c19a58aad7b"
      }
    }
  ]
}
    """.trimIndent()

private const val TRANSACTIONS_WITH_MIDDLE_NAME_COUNTERPARTY_JSON =
    """
{
  "transactions": [
    {
      "id": "tx_00009TEST000000000042",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-08T09:15:00.000Z",
      "amount": 1250,
      "currency": "GBP",
      "description": "Received from Nikolay",
      "merchant": null,
      "counterparty": {
        "account_number": "11223344",
        "beneficiary_account_type": "Personal",
        "name": "NIKOLAY IVANOV METCHEV",
        "sort_code": "060606",
        "user_id": "anonuser_middle_name_variant"
      }
    }
  ]
}
    """.trimIndent()

/**
 * Three outgoing payments to the SAME real person, each carrying a DIFFERENT throwaway `anonuser_…`
 * user id and NO bank details (no sort_code/account_number). The names differ only by casing and a
 * middle name. Because the ephemeral ids cannot key the account, all three must collapse onto one
 * counterparty account matched by the normalised name key.
 */
private const val TRANSACTIONS_WITH_EPHEMERAL_COUNTERPARTY_JSON =
    """
{
  "transactions": [
    {
      "id": "tx_00009TEST000000000060",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-10T09:15:00.000Z",
      "amount": -1250,
      "currency": "GBP",
      "description": "Sent to Olga",
      "merchant": null,
      "counterparty": { "name": "Olga Zakharenko", "user_id": "anonuser_aaa", "beneficiary_account_type": "Personal" }
    },
    {
      "id": "tx_00009TEST000000000061",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-11T09:15:00.000Z",
      "amount": -2500,
      "currency": "GBP",
      "description": "Sent to OLGA",
      "merchant": null,
      "counterparty": { "name": "OLGA ZAKHARENKO", "user_id": "anonuser_bbb", "beneficiary_account_type": "Personal" }
    },
    {
      "id": "tx_00009TEST000000000062",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-12T09:15:00.000Z",
      "amount": -3750,
      "currency": "GBP",
      "description": "Sent to Olga M",
      "merchant": null,
      "counterparty": { "name": "Olga M Zakharenko", "user_id": "anonuser_ccc", "beneficiary_account_type": "Personal" }
    }
  ]
}
    """.trimIndent()

/**
 * A LATER import of the same person via yet another ephemeral id, with a spelling ("Olga Ivanna
 * Zakharenko") that never appeared in [TRANSACTIONS_WITH_EPHEMERAL_COUNTERPARTY_JSON]. Reconciling
 * onto the existing account therefore proves the match is by the persisted name key, not the exact name.
 */
private const val TRANSACTIONS_WITH_EPHEMERAL_COUNTERPARTY_SECOND_IMPORT_JSON =
    """
{
  "transactions": [
    {
      "id": "tx_00009TEST000000000063",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-20T09:15:00.000Z",
      "amount": -4000,
      "currency": "GBP",
      "description": "Sent to Olga again",
      "merchant": null,
      "counterparty": { "name": "Olga Ivanna Zakharenko", "user_id": "anonuser_ddd", "beneficiary_account_type": "Personal" }
    }
  ]
}
    """.trimIndent()

private const val TRANSACTIONS_WITH_ATM_WITHDRAWALS_JSON =
    """
{
  "transactions": [
    {
      "id": "tx_00009TEST000000000040",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-06T09:15:00.000Z",
      "amount": -20000,
      "currency": "GBP",
      "description": "3-5 QUEENS ROAD LONDON GBR",
      "category": "cash",
      "merchant": null,
      "counterparty": {},
      "atm_fees_detailed": { "fee_amount": 0, "withdrawal_amount": -20000, "withdrawal_currency": "GBP" }
    },
    {
      "id": "tx_00009TEST000000000041",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-07T10:00:00.000Z",
      "amount": -10000,
      "currency": "GBP",
      "description": "123 HIGH STREET LONDON GBR",
      "category": "cash",
      "merchant": null,
      "counterparty": {},
      "labels": ["withdrawal.atm.domestic-eea"]
    }
  ]
}
    """.trimIndent()

private const val TRANSACTIONS_WITH_ATM_WITHDRAWALS_FOLLOW_UP_JSON =
    """
{
  "transactions": [
    {
      "id": "tx_00009TEST000000000042",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-08T11:00:00.000Z",
      "amount": -5000,
      "currency": "GBP",
      "description": "ATM CASH WITHDRAWAL",
      "category": "cash",
      "merchant": null,
      "counterparty": {},
      "metadata": { "mcc": "6011" }
    }
  ]
}
    """.trimIndent()

private const val TRANSACTIONS_WITH_ATM_AND_COUNTERPARTY_IDS_JSON =
    """
{
  "transactions": [
    {
      "id": "tx_00009TEST000000000050",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-06T09:15:00.000Z",
      "amount": -20000,
      "currency": "GBP",
      "description": "BARCLAYS ATM LONDON",
      "category": "cash",
      "merchant": null,
      "counterparty": { "id": "atm_barclays_001" },
      "atm_fees_detailed": { "fee_amount": 0, "withdrawal_amount": -20000, "withdrawal_currency": "GBP" }
    },
    {
      "id": "tx_00009TEST000000000051",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-07T10:00:00.000Z",
      "amount": -10000,
      "currency": "GBP",
      "description": "NATWEST ATM MANCHESTER",
      "category": "cash",
      "merchant": null,
      "counterparty": { "id": "atm_natwest_001" },
      "labels": ["withdrawal.atm.domestic-eea"]
    }
  ]
}
    """.trimIndent()

/**
 * A single ordinary (non-ATM) outgoing payment in the exact shape Monzo's real API returns: the
 * `atm_fees_detailed` key is present on every transaction but set to JSON `null` unless it is an
 * actual ATM withdrawal. The built-in ATM rule must NOT match this, or every payment becomes an ATM.
 */
private const val TRANSACTION_WITH_NULL_ATM_FEES_JSON =
    """
{
  "transactions": [
    {
      "id": "tx_00009TEST000000000050",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-06-03T09:15:00.000Z",
      "amount": -1250,
      "currency": "GBP",
      "description": "COFFEE SHOP LTD LONDON GBR",
      "merchant": { "name": "Coffee Shop Ltd" },
      "counterparty": {},
      "metadata": {},
      "labels": null,
      "atm_fees_detailed": null
    }
  ]
}
    """.trimIndent()

/**
 * A foreign ATM withdrawal that carries a non-zero `atm_fees_detailed.fee_amount` (£3.50), the shape
 * Monzo returns when a cash withdrawal exceeds the fee-free allowance. The withdrawal itself is routed
 * to the consolidated ATM counterparty by the built-in rules; the fee must import as its own movement
 * into the "Monzo Fees" account, linked to the withdrawal via a `fee` relationship.
 */
private const val TRANSACTION_WITH_ATM_FEE_JSON =
    """
{
  "transactions": [
    {
      "id": "tx_00009TEST_ATM_FEE_001",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-08-01T10:00:00.000Z",
      "amount": -20000,
      "currency": "GBP",
      "description": "FOREIGN ATM MADRID ESP",
      "category": "cash",
      "merchant": null,
      "counterparty": {},
      "atm_fees_detailed": { "fee_amount": 350, "withdrawal_amount": -20000, "withdrawal_currency": "GBP" }
    }
  ]
}
    """.trimIndent()

/**
 * A page that contains only declined transactions — no settled tx at all.
 * Used to verify that an all-declined page does not prematurely stop pagination.
 */
private const val DECLINED_ONLY_PAGE_JSON =
    """
{
  "transactions": [
    {
      "id": "tx_00009TEST000000000010",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-04-15T09:00:00.000Z",
      "amount": -5000,
      "currency": "GBP",
      "description": "DECLINED ATTEMPT 1",
      "decline_reason": "INSUFFICIENT_FUNDS",
      "merchant": { "name": "Shop A" },
      "counterparty": {}
    },
    {
      "id": "tx_00009TEST000000000011",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-04-14T10:00:00.000Z",
      "amount": -1000,
      "currency": "GBP",
      "description": "DECLINED ATTEMPT 2",
      "decline_reason": "INVALID_PIN",
      "merchant": { "name": "Shop B" },
      "counterparty": {}
    }
  ]
}
    """.trimIndent()

/**
 * A page with one settled transaction that follows the all-declined page.
 * The import must reach and process this page.
 */
private const val SETTLED_AFTER_DECLINED_PAGE_JSON =
    """
{
  "transactions": [
    {
      "id": "tx_00009TEST000000000012",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-04-13T08:00:00.000Z",
      "amount": -2500,
      "currency": "GBP",
      "description": "SETTLED AFTER DECLINED",
      "merchant": { "name": "Shop C" },
      "counterparty": {}
    }
  ]
}
    """.trimIndent()

/**
 * A page with two transactions containing local_amount / local_currency fields:
 *   tx_foreign – spent €14.47 abroad; account charged £12.50 (local != account currency)
 *   tx_domestic – a domestic GBP transaction where local_currency == currency
 *
 * Used to verify that the API importer uses the local amount/currency when they differ
 * from the account currency, matching the behaviour of the CSV import.
 */
private const val TRANSACTIONS_WITH_LOCAL_CURRENCY_JSON =
    """
{
  "transactions": [
    {
      "id": "tx_00009TEST_FOREIGN_001",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-07-01T10:00:00.000Z",
      "amount": -1250,
      "currency": "GBP",
      "local_amount": -1447,
      "local_currency": "EUR",
      "description": "FOREIGN SPEND",
      "merchant": { "name": "Paris Cafe" },
      "counterparty": {}
    },
    {
      "id": "tx_00009TEST_DOMESTIC_001",
      "account_id": "$ACCOUNT_ID",
      "created": "2024-07-02T10:00:00.000Z",
      "amount": -5000,
      "currency": "GBP",
      "local_amount": -5000,
      "local_currency": "GBP",
      "description": "DOMESTIC SPEND",
      "merchant": { "name": "London Shop" },
      "counterparty": {}
    }
  ]
}
    """.trimIndent()

/**
 * Mirrors the real three-account shape a Monzo user with a rewards opt-in and a joint account sees:
 * a personal `uk_retail` account with bank details, a bank-detail-less `uk_rewards` pseudo-account
 * (cashback opt-in), and a `uk_retail_joint` account with two owners. Used to verify that an account
 * with no activity is never created, and that the rewards account is named "Monzo Rewards" rather than
 * colliding with the personal account's plain "Monzo" name.
 */
private const val PERSONAL_ACCOUNT_ID = "acc_00009TEST_PERSONAL01"
private const val PERSONAL_OWN_USER_ID = "user_00009TEST_PERSONALown"
private const val REWARDS_ACCOUNT_ID = "acc_00009TEST_REWARDS001"
private const val JOINT_ACCOUNT_ID = "acc_00009TEST_JOINT00001"

private const val THREE_ACCOUNTS_JSON =
    """
{
  "accounts": [
    {
      "id": "$PERSONAL_ACCOUNT_ID",
      "closed": false,
      "created": "2022-01-01T00:00:00.000Z",
      "description": "$PERSONAL_OWN_USER_ID",
      "type": "uk_retail",
      "currency": "GBP",
      "account_number": "74006361",
      "sort_code": "040004"
    },
    {
      "id": "$REWARDS_ACCOUNT_ID",
      "closed": false,
      "created": "2023-01-01T00:00:00.000Z",
      "description": "rewardsoptin_00009TESTrewards",
      "type": "uk_rewards",
      "currency": "GBP"
    },
    {
      "id": "$JOINT_ACCOUNT_ID",
      "closed": false,
      "created": "2024-01-01T00:00:00.000Z",
      "description": "Joint account between user_a and user_b",
      "type": "uk_retail_joint",
      "currency": "GBP",
      "account_number": "90841534",
      "sort_code": "040003",
      "owners": [
        { "user_id": "$PERSONAL_OWN_USER_ID", "preferred_name": "Nikolay Metchev" },
        { "user_id": "user_00009TEST_PARTNERown", "preferred_name": "Olga Zakharenko" }
      ]
    }
  ]
}
    """.trimIndent()

/**
 * A self-transfer to the joint account, in the exact shape Monzo's real API returns: `counterparty`
 * carries `account_id` (the joint account's own external id) and `user_id` (the account holder's OWN
 * Monzo user id — not `anonuser_`-prefixed), but no `id`. Used to verify the counterparty resolves onto
 * the joint own-account intent rather than minting a new "user:<id>" counterparty account.
 */
private const val SELF_TRANSFER_TO_JOINT_JSON =
    """
{
  "transactions": [
    {
      "id": "tx_00009TEST_SELFXFER01",
      "account_id": "$PERSONAL_ACCOUNT_ID",
      "created": "2024-06-05T09:15:00.000Z",
      "amount": -100000,
      "currency": "GBP",
      "description": "Nikolay Metchev & Olga Zakharenko",
      "merchant": null,
      "counterparty": {
        "account_id": "$JOINT_ACCOUNT_ID",
        "name": "Nikolay Metchev & Olga Zakharenko",
        "preferred_name": "Nikolay Metchev & Olga Zakharenko",
        "user_id": "$PERSONAL_OWN_USER_ID"
      }
    }
  ]
}
    """.trimIndent()

/** A single ordinary transaction on the personal account, unrelated to the joint/rewards accounts. */
private const val PERSONAL_ACCOUNT_ACTIVITY_JSON =
    """
{
  "transactions": [
    {
      "id": "tx_00009TEST_PERSONAL001",
      "account_id": "$PERSONAL_ACCOUNT_ID",
      "created": "2024-06-05T09:15:00.000Z",
      "amount": -1250,
      "currency": "GBP",
      "description": "COFFEE SHOP LTD LONDON GBR",
      "merchant": { "name": "Coffee Shop Ltd" },
      "counterparty": {}
    }
  ]
}
    """.trimIndent()

/** A single transaction on the rewards pseudo-account, so it must actually be created (and named). */
private const val REWARDS_ACTIVITY_JSON =
    """
{
  "transactions": [
    {
      "id": "tx_00009TEST_REWARDS001",
      "account_id": "$REWARDS_ACCOUNT_ID",
      "created": "2024-06-05T09:15:00.000Z",
      "amount": 150,
      "currency": "GBP",
      "description": "Cashback reward",
      "merchant": null,
      "counterparty": {}
    }
  ]
}
    """.trimIndent()

class MonzoImportE2ETest : DbTest() {
    override val installBuiltInStrategies: Boolean = true

    @Test
    fun `downloaded transactions are imported with correct API audit source on accounts and transfers`() =
        runDbTest {
            // GIVEN — device and session
            val deviceId =
                repositories.deviceRepository.getOrCreateDevice(
                    DeviceInfo.Jvm("test-machine", "Test OS"),
                )
            val now = Instant.fromEpochMilliseconds(1_700_000_000_000L)
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = now,
                    expiresAt = null,
                )

            // Mock engine: returns fixed JSON per URL shape
            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> ACCOUNTS_JSON
                            url.contains("/transactions") && !url.contains("before=") -> TRANSACTIONS_PAGE_1_JSON
                            url.contains("/transactions") && url.contains("before=") -> EMPTY_TRANSACTIONS_JSON
                            else -> error("Unexpected request: $url")
                        }
                    respond(
                        content = json,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }

            val apiClient =
                createApiClient(
                    trafficRecorder =
                        ApiSessionTrafficRecorder(
                            sessionId = sessionId,
                            importEngine = repositories.importEngine,
                        ),
                    engine = mockEngine,
                )
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }

            // WHEN — download then import
            downloadApiSessionAccounts(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val importResult =
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )

            // THEN — import counts (declined tx5 is stored but marked excluded)
            assertEquals(5, importResult.transactionCount, "Should have imported 5 transactions (declined tx stored as excluded)")
            assertEquals(0, importResult.errorCount, "Should have no import errors")

            // --- Account audit ---
            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val monzoAccount = allAccounts.single { it.name == "Monzo" }

            val accountAuditEntries = repositories.auditRepository.getAuditHistoryForAccount(monzoAccount.id)
            assertEquals(1, accountAuditEntries.size, "Monzo account should have exactly one audit entry (INSERT)")

            val accountAudit = accountAuditEntries.single()
            assertEquals(AuditType.INSERT, accountAudit.auditType)
            val accountSource = accountAudit.source
            assertNotNull(accountSource, "Account audit entry must have a source")
            val accountApiSource = accountSource.source
            assertIs<Source.Api>(accountApiSource, "Account source should be API")
            assertEquals(sessionId, accountApiSource.sessionId)
            assertEquals(JsonPath("$.accounts[0]"), accountApiSource.jsonPath)

            // The accounts list is request #1; its request_id must be present
            val accountsRequestId = accountApiSource.requestId
            assertNotNull(accountsRequestId, "Account source must reference the API request")

            // --- Transfer audit ---
            val transfers =
                repositories.transactionRepository
                    .getTransactionsByAccount(monzoAccount.id)
                    .first()
            assertEquals(5, transfers.size, "Should have 5 transfers for the Monzo account (including declined tx stored as excluded)")
            assertEquals(
                1,
                transfers.count { transfer -> transfer.attributes.any { it.attributeType.name == "excluded" } },
                "Declined tx5 should be stored carrying the \"excluded\" attribute",
            )

            // Zero-amount transaction should use the Void counterparty account
            val voidAccount = allAccounts.find { it.name == "Void" }
            assertNotNull(voidAccount, "Void counterparty account should be created for zero-amount transactions")
            val zeroTransfer = transfers.single { it.amount.isZero() }
            assertEquals(
                voidAccount.id,
                zeroTransfer.targetAccountId,
                "Zero-amount transaction target should be the Void counterparty",
            )

            transfers.forEachIndexed { index, transfer ->
                val auditEntries = repositories.auditRepository.getAuditHistoryForTransfer(transfer.id)
                assertEquals(
                    1,
                    auditEntries.size,
                    "Transfer ${transfer.id} should have exactly one audit entry (INSERT)",
                )
                val txAudit = auditEntries.single()
                assertEquals(AuditType.INSERT, txAudit.auditType)
                val txSource = txAudit.source
                assertNotNull(txSource, "Transfer audit entry must have a source")
                val txApiSource = txSource.source
                assertIs<Source.Api>(txApiSource, "Transfer $index source should be API")
                assertEquals(
                    sessionId,
                    txApiSource.sessionId,
                    "Transfer $index source session should match the download session",
                )
                val path = txApiSource.jsonPath?.value
                assertNotNull(path, "Transfer $index source must have a json_path")
                assert(path.startsWith("$.transactions[")) {
                    "Transfer $index json_path '$path' should be a $.transactions[N] path"
                }
            }

            // Verify each transaction maps to a distinct json_path
            val jsonPaths =
                transfers
                    .mapNotNull { t ->
                        val entry = repositories.auditRepository.getAuditHistoryForTransfer(t.id).single()
                        (entry.source?.source as? Source.Api)?.jsonPath
                    }.toSet()
            assertEquals(5, jsonPaths.size, "Each transaction should have a distinct json_path")

            // --- Counterparty account audit ---
            // Every counterparty account created during import must also have an API entity source.
            // Previously these had no source, causing "Source data missing" in the audit UI.
            val counterpartyAccounts = allAccounts.filter { it.id != monzoAccount.id }
            assertTrue(counterpartyAccounts.isNotEmpty(), "Should have created counterparty accounts")
            counterpartyAccounts.forEach { counterparty ->
                val auditEntries = repositories.auditRepository.getAuditHistoryForAccount(counterparty.id)
                assertEquals(1, auditEntries.size, "${counterparty.name} should have exactly one audit entry")
                val cpAudit = auditEntries.single()
                val cpSource = cpAudit.source
                assertNotNull(cpSource, "${counterparty.name} audit must have a source — not 'Source data missing'")
                val cpApiSource = cpSource.source
                assertIs<Source.Api>(cpApiSource, "${counterparty.name} source should be API")
                assertEquals(sessionId, cpApiSource.sessionId)
                // The json_path points to the counterparty section of the transaction
                val cpJsonPath = cpApiSource.jsonPath?.value
                assertNotNull(cpJsonPath, "${counterparty.name} must have API json_path details")
                assert(cpJsonPath.matches(Regex("""^\$\.transactions\[\d+]\.counterparty$"""))) {
                    "${counterparty.name} json_path '$cpJsonPath' should be a $.transactions[N].counterparty path"
                }
            }
        }

    @Test
    fun `pagination continues past a page that contains only declined transactions`() =
        runDbTest {
            val deviceId =
                repositories.deviceRepository.getOrCreateDevice(
                    DeviceInfo.Jvm("test-machine", "Test OS"),
                )
            val now = Instant.fromEpochMilliseconds(1_700_000_000_000L)
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = now,
                    expiresAt = null,
                )

            // Page sequence:
            //   page 1 (no before=)                         → all-declined page
            //   page 2 (before=2024-04-14T10:00:00.000Z)    → one settled transaction
            //   page 3 (before=2024-04-13T08:00:00.000Z)    → empty → stop
            var transactionRequestCount = 0
            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> {
                                ACCOUNTS_JSON
                            }

                            url.contains("/transactions") -> {
                                transactionRequestCount++
                                when (transactionRequestCount) {
                                    1 -> DECLINED_ONLY_PAGE_JSON
                                    2 -> SETTLED_AFTER_DECLINED_PAGE_JSON
                                    else -> EMPTY_TRANSACTIONS_JSON
                                }
                            }

                            else -> {
                                error("Unexpected request: $url")
                            }
                        }
                    respond(
                        content = json,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }

            val apiClient =
                createApiClient(
                    trafficRecorder =
                        ApiSessionTrafficRecorder(
                            sessionId = sessionId,
                            importEngine = repositories.importEngine,
                        ),
                    engine = mockEngine,
                )
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }

            downloadApiSessionAccounts(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val importResult =
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )

            // Pagination must have continued past the all-declined page to reach the settled tx
            assertEquals(3, transactionRequestCount, "Should have fetched 3 transaction pages (declined, settled, empty)")
            // 2 declined + 1 settled = 3 total imported; declined ones carry the "excluded" attribute
            assertEquals(3, importResult.transactionCount, "All 3 transactions should be imported (2 declined as excluded + 1 settled)")
            assertEquals(0, importResult.errorCount)

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val monzoAccount = allAccounts.single { it.name == "Monzo" }
            val transfers =
                repositories.transactionRepository
                    .getTransactionsByAccount(monzoAccount.id)
                    .first()
            assertEquals(3, transfers.size, "All 3 transactions (2 excluded + 1 settled) should be stored as transfers")
            val settledTransfer = transfers.single { it.attributes.none { attr -> attr.attributeType.name == "excluded" } }
            assertTrue(settledTransfer.amount.hasDisplayValue("25.00"))
        }

    @Test
    fun `counterparty id creates one account attribute and prevents duplicate counterparty accounts`() =
        runDbTest {
            val deviceId =
                repositories.deviceRepository.getOrCreateDevice(
                    DeviceInfo.Jvm("test-machine", "Test OS"),
                )
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                    expiresAt = null,
                )
            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> ACCOUNTS_JSON
                            url.contains("/transactions") && !url.contains("before=") -> TRANSACTIONS_WITH_COUNTERPARTY_IDS_JSON
                            url.contains("/transactions") && url.contains("before=") -> EMPTY_TRANSACTIONS_JSON
                            else -> error("Unexpected request: $url")
                        }
                    respond(
                        content = json,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val apiClient =
                createApiClient(
                    trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                    engine = mockEngine,
                )
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }
                    .let { strategy ->
                        strategy.copy(
                            config =
                                strategy.config.mapBankTransactionMappings { copy(counterpartyIdField = "counterparty.id") },
                        )
                    }

            downloadApiSessionAccounts(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val importResult =
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )

            assertEquals(2, importResult.transactionCount)
            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val monzoAccount = allAccounts.single { it.name == "Monzo" }
            val counterpartyAccounts = allAccounts.filter { it.id != monzoAccount.id }
            assertEquals(1, counterpartyAccounts.size, "The same counterparty.id should create one account")
            val counterpartyAttributes =
                counterpartyAccounts
                    .flatMap { account ->
                        repositories.accountAttributeRepository.getByAccount(account.id).first()
                    }.filter { it.attributeType.name == "account-external-id" }
            assertEquals(1, counterpartyAttributes.size, "account-external-id should be stored once as an account attribute")
            assertEquals("cp_alice_001", counterpartyAttributes.single().value)
        }

    @Test
    fun `account owners with same external user id create one person with monzo-external-id attribute`() =
        runDbTest {
            val deviceId =
                repositories.deviceRepository.getOrCreateDevice(
                    DeviceInfo.Jvm("test-machine", "Test OS"),
                )
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                    expiresAt = null,
                )
            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> {
                                ACCOUNTS_WITH_SHARED_OWNER_ID_JSON
                            }

                            url.contains("/transactions") && url.contains(ACCOUNT_ID) && !url.contains("before=") -> {
                                SHARED_OWNER_FIRST_ACCOUNT_ACTIVITY_JSON
                            }

                            url.contains("/transactions") && url.contains(SHARED_OWNER_SECOND_ACCOUNT_ID) && !url.contains("before=") -> {
                                SHARED_OWNER_SECOND_ACCOUNT_ACTIVITY_JSON
                            }

                            url.contains("/transactions") -> {
                                EMPTY_TRANSACTIONS_JSON
                            }

                            else -> {
                                error("Unexpected request: $url")
                            }
                        }
                    respond(
                        content = json,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val apiClient =
                createApiClient(
                    trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                    engine = mockEngine,
                )
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }

            downloadApiSessionAccounts(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val importResult =
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )

            assertEquals(1, importResult.personCount)

            val allPeople = repositories.personRepository.getAllPeople().first()
            assertEquals(1, allPeople.size, "Same owner.user_id must map to one person even when names differ")
            val personExternalIdAttr =
                repositories.personAttributeRepository
                    .getByPerson(allPeople.single().id)
                    .first()
                    .single { it.attributeType.name == "monzo-external-id" }
            assertEquals("user_shared_001", personExternalIdAttr.value)

            val ownerships =
                repositories.personAccountOwnershipRepository
                    .getOwnershipsByPerson(allPeople.single().id)
                    .first()
            assertEquals(2, ownerships.size, "Shared owner.user_id should be linked to both imported accounts")
        }

    @Test
    fun `counterparty bank details are used when configured counterparty id is absent`() =
        runDbTest {
            val deviceId =
                repositories.deviceRepository.getOrCreateDevice(
                    DeviceInfo.Jvm("test-machine", "Test OS"),
                )
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                    expiresAt = null,
                )
            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> ACCOUNTS_JSON
                            url.contains("/transactions") && !url.contains("before=") -> TRANSACTIONS_WITH_BANK_COUNTERPARTY_JSON
                            url.contains("/transactions") && url.contains("before=") -> EMPTY_TRANSACTIONS_JSON
                            else -> error("Unexpected request: $url")
                        }
                    respond(
                        content = json,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val apiClient =
                createApiClient(
                    trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                    engine = mockEngine,
                )
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }
                    .let { strategy ->
                        strategy.copy(
                            config =
                                strategy.config.mapBankTransactionMappings {
                                    copy(
                                        counterpartyIdField = "counterparty.account_id",
                                    )
                                },
                        )
                    }

            downloadApiSessionAccounts(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            importApiSessionTransactions(
                apiSessionRepository = repositories.apiSessionRepository,
                currencyRepository = repositories.currencyRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val monzoAccount = allAccounts.single { it.name == "Monzo" }
            val counterpartyAccounts = allAccounts.filter { it.id != monzoAccount.id }
            assertEquals(1, counterpartyAccounts.size, "Matching bank details should create one counterparty account")
            val counterpartyAttrs =
                repositories.accountAttributeRepository
                    .getByAccount(counterpartyAccounts.single().id)
                    .first()
            assertEquals(
                "bank:041307:29900313",
                counterpartyAttrs.single { it.attributeType.name == "account-external-id" }.value,
            )
            // The bank identity is ALSO persisted as sort-code / account-number attributes (not only the
            // synthetic external-id), so a later import of another provider can bank-match this account by
            // attribute — this is what makes cross-provider reconciliation order-independent.
            assertEquals("041307", counterpartyAttrs.single { it.attributeType.name == "account-sort-code" }.value)
            assertEquals("29900313", counterpartyAttrs.single { it.attributeType.name == "account-account-number" }.value)
        }

    @Test
    fun `personal counterparties create one owner person keyed by external id`() =
        runDbTest {
            val deviceId =
                repositories.deviceRepository.getOrCreateDevice(
                    DeviceInfo.Jvm("test-machine", "Test OS"),
                )
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                    expiresAt = null,
                )
            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> ACCOUNTS_JSON
                            url.contains("/transactions") && !url.contains("before=") -> TRANSACTIONS_WITH_PERSONAL_COUNTERPARTY_JSON
                            url.contains("/transactions") && url.contains("before=") -> EMPTY_TRANSACTIONS_JSON
                            else -> error("Unexpected request: $url")
                        }
                    respond(
                        content = json,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val apiClient =
                createApiClient(
                    trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                    engine = mockEngine,
                )
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }
                    .let { strategy ->
                        strategy.copy(
                            config =
                                strategy.config.mapBankTransactionMappings { copy(counterpartyIdField = "counterparty.id") },
                        )
                    }

            downloadApiSessionAccounts(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val importResult =
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )
            assertEquals(2, importResult.transactionCount, "Should import both personal-counterparty transactions")
            assertEquals(1, importResult.personCount, "Should create one person for the shared external id")
            assertEquals(0, importResult.errorCount, "Should not produce import errors")

            val people = repositories.personRepository.getAllPeople().first()
            val matchingPeople =
                people.filter { person ->
                    repositories.personAttributeRepository
                        .getByPerson(person.id)
                        .first()
                        .any { it.attributeType.name == "monzo-external-id" && it.value == "anonuser_95515c2ea95c19a58aad7b" }
                }
            assertTrue(matchingPeople.isNotEmpty())
            val person = matchingPeople.first()
            assertEquals("John Doe", person.fullName)
            val personExternalId =
                repositories.personAttributeRepository
                    .getByPerson(person.id)
                    .first()
                    .singleOrNull { it.attributeType.name == "monzo-external-id" }
                    ?: error("Expected monzo-external-id on imported person, but found none")
            assertEquals("anonuser_95515c2ea95c19a58aad7b", personExternalId.value)

            val ownerships =
                repositories.personAccountOwnershipRepository
                    .getOwnershipsByPerson(person.id)
                    .first()
            assertEquals(2, ownerships.size, "Expected the person to own both counterparty accounts")
            val ownedAccounts =
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .filter { it.id in ownerships.map { ownership -> ownership.accountId }.toSet() }
            assertEquals(2, ownedAccounts.size)
            val ownedAttributesByAccountId =
                ownedAccounts.associate { account ->
                    account.id to repositories.accountAttributeRepository.getByAccount(account.id).first()
                }
            assertTrue(
                ownedAttributesByAccountId.values.any { attrs ->
                    attrs.any {
                        it.attributeType.name == "account-sort-code" &&
                            it.value == "040404"
                    } &&
                        attrs.any {
                            it.attributeType.name == "account-account-number" &&
                                it.value == "12345678"
                        }
                },
                "Expected the first personal counterparty account attributes to be preserved",
            )
            assertTrue(
                ownedAttributesByAccountId.values.any { attrs ->
                    attrs.any {
                        it.attributeType.name == "account-sort-code" &&
                            it.value == "050505"
                    } &&
                        attrs.any {
                            it.attributeType.name == "account-account-number" &&
                                it.value == "87654321"
                        }
                },
                "Expected the second personal counterparty account attributes to be preserved",
            )
        }

    @Test
    fun `personal counterparty import matches existing person ignoring middle names`() =
        runDbTest {
            repositories.personRepository.createPerson(
                Person(
                    id = PersonId(0L),
                    firstName = "Nikolay",
                    middleName = null,
                    lastName = "Metchev",
                ),
            )
            val deviceId =
                repositories.deviceRepository.getOrCreateDevice(
                    DeviceInfo.Jvm("test-machine", "Test OS"),
                )
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                    expiresAt = null,
                )
            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> ACCOUNTS_JSON
                            url.contains("/transactions") && !url.contains("before=") -> TRANSACTIONS_WITH_MIDDLE_NAME_COUNTERPARTY_JSON
                            url.contains("/transactions") && url.contains("before=") -> EMPTY_TRANSACTIONS_JSON
                            else -> error("Unexpected request: $url")
                        }
                    respond(
                        content = json,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val apiClient =
                createApiClient(
                    trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                    engine = mockEngine,
                )
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }
                    .let { strategy ->
                        strategy.copy(
                            config =
                                strategy.config.mapBankTransactionMappings { copy(counterpartyIdField = "counterparty.id") },
                        )
                    }

            downloadApiSessionAccounts(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val importResult =
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )

            assertEquals(0, importResult.personCount, "Middle-name variants should match the existing first/last person")
            val people = repositories.personRepository.getAllPeople().first()
            assertEquals(1, people.size)
            assertEquals("Nikolay Metchev", people.single().fullName)
        }

    @Test
    fun `atm withdrawals with counterparty ids consolidate into one account and are excluded from discovery`() =
        runDbTest {
            val deviceId =
                repositories.deviceRepository.getOrCreateDevice(
                    DeviceInfo.Jvm("test-machine", "Test OS"),
                )
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }
                    .let { strategy ->
                        strategy.copy(
                            config =
                                strategy.config.mapBankTransactionMappings { copy(counterpartyIdField = "counterparty.id") },
                        )
                    }
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                    expiresAt = null,
                )
            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> {
                                ACCOUNTS_JSON
                            }

                            url.contains("/transactions") && !url.contains("before=") -> {
                                TRANSACTIONS_WITH_ATM_AND_COUNTERPARTY_IDS_JSON
                            }

                            url.contains("/transactions") && url.contains("before=") -> {
                                EMPTY_TRANSACTIONS_JSON
                            }

                            else -> {
                                error("Unexpected request: $url")
                            }
                        }
                    respond(
                        content = json,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val apiClient =
                createApiClient(
                    trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                    engine = mockEngine,
                )

            downloadApiSessionAccounts(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val suggestions =
                discoverApiCounterpartiesToCreate(
                    apiSessionRepository = repositories.apiSessionRepository,
                    accountAttributeRepository = repositories.accountAttributeRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                )
            assertEquals(0, suggestions.size, "ATM counterpartyIds must not appear in counterparty discovery")

            importApiSessionTransactions(
                apiSessionRepository = repositories.apiSessionRepository,
                currencyRepository = repositories.currencyRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val atmAccounts =
                allAccounts.filter { account ->
                    repositories.accountAttributeRepository
                        .getByAccount(account.id)
                        .first()
                        .any { it.attributeType.name == "built-in type" && it.value == "ATM" }
                }
            assertEquals(1, atmAccounts.size, "All ATM withdrawals must consolidate into one built-in ATM account")
        }

    @Test
    fun `ordinary payments with a null atm_fees_detailed field are not routed to the ATM account`() =
        runDbTest {
            val deviceId =
                repositories.deviceRepository.getOrCreateDevice(
                    DeviceInfo.Jvm("test-machine", "Test OS"),
                )
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                    expiresAt = null,
                )
            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> {
                                ACCOUNTS_JSON
                            }

                            url.contains("/transactions") && !url.contains("before=") -> {
                                TRANSACTION_WITH_NULL_ATM_FEES_JSON
                            }

                            url.contains("/transactions") && url.contains("before=") -> {
                                EMPTY_TRANSACTIONS_JSON
                            }

                            else -> {
                                error("Unexpected request: $url")
                            }
                        }
                    respond(
                        content = json,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val apiClient =
                createApiClient(
                    trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                    engine = mockEngine,
                )

            downloadApiSessionAccounts(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )
            val importResult =
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )

            assertEquals(1, importResult.transactionCount, "Transaction should be imported")
            assertEquals(0, importResult.errorCount, "Should have no import errors")

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val atmAccounts =
                allAccounts.filter { account ->
                    repositories.accountAttributeRepository
                        .getByAccount(account.id)
                        .first()
                        .any { it.attributeType.name == "built-in type" && it.value == "ATM" }
                }
            assertEquals(0, atmAccounts.size, "A present-but-null atm_fees_detailed field must not create an ATM account")
        }

    @Test
    fun `atm withdrawals reuse one built-in ATM counterparty account even after rename`() =
        runDbTest {
            val deviceId =
                repositories.deviceRepository.getOrCreateDevice(
                    DeviceInfo.Jvm("test-machine", "Test OS"),
                )
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }

            suspend fun importAtmTransactions(
                sessionToken: String,
                transactionsJson: String,
            ) {
                val sessionId =
                    repositories.apiSessionRepository.createSession(
                        deviceId = deviceId,
                        createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                        expiresAt = null,
                    )
                val mockEngine =
                    MockEngine { request ->
                        val url = request.url.toString()
                        val json =
                            when {
                                url.contains("/accounts") -> ACCOUNTS_JSON
                                url.contains("/transactions") && !url.contains("before=") -> transactionsJson
                                url.contains("/transactions") && url.contains("before=") -> EMPTY_TRANSACTIONS_JSON
                                else -> error("Unexpected request: $url")
                            }
                        respond(
                            content = json,
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                val apiClient =
                    createApiClient(
                        trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                        engine = mockEngine,
                    )

                downloadApiSessionAccounts(
                    token = sessionToken,
                    apiClient = apiClient,
                    apiSessionRepository = repositories.apiSessionRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                )
                downloadApiSessionTransactions(
                    token = sessionToken,
                    apiClient = apiClient,
                    apiSessionRepository = repositories.apiSessionRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )
            }

            importAtmTransactions(
                sessionToken = "test-monzo-token-1",
                transactionsJson = TRANSACTIONS_WITH_ATM_WITHDRAWALS_JSON,
            )

            val initialAtmAccount =
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .singleOrNull { account -> account.name.contains("ATM", ignoreCase = true) }
                    ?: error(
                        buildString {
                            appendLine("Expected ATM account")
                            appendLine("Imported accounts:")
                            repositories.accountRepository
                                .getAllAccounts()
                                .first()
                                .forEach { account ->
                                    val attributes =
                                        repositories.accountAttributeRepository
                                            .getByAccount(account.id)
                                            .first()
                                    appendLine("- ${account.name}: ${attributes.joinToString { it.attributeType.name + "=" + it.value }}")
                                }
                        },
                    )

            repositories.accountRepository.updateAccount(
                initialAtmAccount.copy(
                    name = "Renamed ATM",
                ),
            )

            importAtmTransactions(
                sessionToken = "test-monzo-token-2",
                transactionsJson = TRANSACTIONS_WITH_ATM_WITHDRAWALS_FOLLOW_UP_JSON,
            )

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val atmAccounts = allAccounts.filter { account -> account.name.contains("ATM", ignoreCase = true) }
            assertTrue(
                atmAccounts.size >= 2,
                "Expected the ATM import to preserve the renamed account and the follow-up import shape",
            )
            assertTrue(atmAccounts.any { it.name == "Renamed ATM" })
        }

    @Test
    fun `a foreign currency spend is booked in the local currency with the conversion as a trade`() =
        runDbTest {
            val deviceId =
                repositories.deviceRepository.getOrCreateDevice(
                    DeviceInfo.Jvm("test-machine", "Test OS"),
                )
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                    expiresAt = null,
                )

            // Ensure EUR currency exists in the database
            repositories.currencyRepository.upsertCurrencyByCode("EUR", "Euro")

            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> ACCOUNTS_JSON
                            url.contains("/transactions") && !url.contains("before=") -> TRANSACTIONS_WITH_LOCAL_CURRENCY_JSON
                            url.contains("/transactions") && url.contains("before=") -> EMPTY_TRANSACTIONS_JSON
                            else -> error("Unexpected request: $url")
                        }
                    respond(
                        content = json,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val apiClient =
                createApiClient(
                    trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                    engine = mockEngine,
                )
            // Configure the strategy to use local_amount / local_currency fields
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }
                    .let { baseStrategy ->
                        baseStrategy.copy(
                            config =
                                baseStrategy.config.mapBankTransactionMappings {
                                    copy(
                                        rules =
                                            rules +
                                                StrategyRule(
                                                    actions =
                                                        listOf(
                                                            RuleAction.Foreign(
                                                                ForeignAmount(
                                                                    amount = ValueExpr(listOf("local_amount")),
                                                                    currency = ValueExpr(listOf("local_currency")),
                                                                ),
                                                            ),
                                                        ),
                                                ),
                                    )
                                },
                        )
                    }

            downloadApiSessionAccounts(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val importResult =
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )

            assertEquals(2, importResult.transactionCount, "Both transactions should be imported")
            assertEquals(0, importResult.errorCount, "Should have no import errors")

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val monzoAccount = allAccounts.single { it.name == "Monzo" }
            val transfers =
                repositories.transactionRepository
                    .getTransactionsByAccount(monzoAccount.id)
                    .first()
            assertEquals(2, transfers.size)

            // The merchant is paid what it asked for (EUR 14.47); the GBP 12.50 Monzo settled is its conversion.
            val foreignTransfer = transfers.single { it.description == "FOREIGN SPEND" }
            assertEquals("EUR", foreignTransfer.amount.asset.code, "Foreign transfer is booked in the local currency")
            assertTrue(foreignTransfer.amount.hasDisplayValue("14.47"), "Foreign transfer should use the local amount")
            val conversion =
                repositories.tradeRepository
                    .getTradesByAccount(monzoAccount.id)
                    .first()
                    .single()
            assertEquals(monzoAccount.id, conversion.fromAccountId)
            assertEquals(monzoAccount.id, conversion.toAccountId)
            assertTrue(conversion.from.hasDisplayValue("12.50") && conversion.from.asset.code == "GBP")
            assertTrue(conversion.to.hasDisplayValue("14.47") && conversion.to.asset.code == "EUR")

            val domesticTransfer = transfers.single { it.description == "DOMESTIC SPEND" }
            assertEquals("GBP", domesticTransfer.amount.asset.code, "A same-currency local amount changes nothing")
            assertTrue(
                domesticTransfer.amount.hasDisplayValue("50.00"),
                "Domestic transfer should use the main GBP amount",
            )
        }

    @Test
    fun `atm withdrawal fee imports as its own transfer linked to the withdrawal`() =
        runDbTest {
            val deviceId = repositories.deviceRepository.getOrCreateDevice(DeviceInfo.Jvm("test-machine", "Test OS"))
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                    expiresAt = null,
                )

            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> ACCOUNTS_JSON
                            url.contains("/transactions") && !url.contains("before=") -> TRANSACTION_WITH_ATM_FEE_JSON
                            url.contains("/transactions") && url.contains("before=") -> EMPTY_TRANSACTIONS_JSON
                            else -> error("Unexpected request: $url")
                        }
                    respond(
                        content = json,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val apiClient =
                createApiClient(
                    trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                    engine = mockEngine,
                )
            // Use the seeded Monzo strategy unchanged: it already maps the fee via atm_fees_detailed.fee_amount.
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }

            downloadApiSessionAccounts(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val importResult =
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )

            // The fee is a separate movement, so it is not counted as an imported transaction.
            assertEquals(1, importResult.transactionCount, "Only the withdrawal counts as an imported transaction")
            assertEquals(0, importResult.errorCount, "Should have no import errors")

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val monzoAccount = allAccounts.single { it.name == "Monzo" }
            val feeAccount = allAccounts.single { it.name == "Monzo Fees" }

            // The Monzo account has two movements: the £200 withdrawal and the £3.50 fee.
            val transfers =
                repositories.transactionRepository
                    .getTransactionsByAccount(monzoAccount.id)
                    .first()
            assertEquals(2, transfers.size, "Withdrawal plus its fee")

            // Monzo's `amount` (-20000) is gross: it already includes the £3.50 fee, so the fee is carved
            // out (main 19650 + fee 350 = 20000) rather than double-charged.
            val withdrawal = transfers.single { it.description == "FOREIGN ATM MADRID ESP" }
            assertTrue(withdrawal.amount.hasDisplayValue("196.50"), "Fee is carved out of the gross amount")

            val feeTransfer = transfers.single { it.description == "Fee" }
            assertTrue(feeTransfer.amount.hasDisplayValue("3.50"), "Fee transfer carries the atm fee amount")
            assertEquals("GBP", feeTransfer.amount.asset.code)
            assertEquals(monzoAccount.id, feeTransfer.sourceAccountId, "Fee leaves the Monzo account")
            assertEquals(feeAccount.id, feeTransfer.targetAccountId, "Fee goes to the consolidated Monzo Fees account")

            // The withdrawal (id1) links to the fee transfer (id2) via a `fee` relationship.
            val relationship =
                repositories.relationshipRepository
                    .getByTransaction(withdrawal.id)
                    .first()
                    .single()
            assertEquals(withdrawal.id, relationship.primary)
            assertEquals(feeTransfer.id, relationship.related)
            assertEquals("fee", relationship.relationshipType.name)

            // The fee's audit trail points at the JSON object holding the fee (atm_fees_detailed), not the
            // whole transaction nor the bare fee_amount leaf, so the user lands on that node in the viewer.
            val feeSource =
                repositories.auditRepository
                    .getAuditHistoryForTransfer(feeTransfer.id)
                    .single()
                    .source
            val feeApiSource = feeSource?.source
            assertIs<Source.Api>(feeApiSource)
            assertEquals("$.transactions[0].atm_fees_detailed", feeApiSource.jsonPath?.value)
        }

    @Test
    fun `ephemeral anonuser counterparties with the same name collapse into one account`() =
        runDbTest {
            val deviceId =
                repositories.deviceRepository.getOrCreateDevice(
                    DeviceInfo.Jvm("test-machine", "Test OS"),
                )
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                    expiresAt = null,
                )
            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> {
                                ACCOUNTS_JSON
                            }

                            url.contains("/transactions") && !url.contains("before=") -> {
                                TRANSACTIONS_WITH_EPHEMERAL_COUNTERPARTY_JSON
                            }

                            url.contains("/transactions") && url.contains("before=") -> {
                                EMPTY_TRANSACTIONS_JSON
                            }

                            else -> {
                                error("Unexpected request: $url")
                            }
                        }
                    respond(
                        content = json,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val apiClient =
                createApiClient(
                    trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                    engine = mockEngine,
                )
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }

            downloadApiSessionAccounts(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val importResult =
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )
            assertEquals(3, importResult.transactionCount, "All three payments should import")
            assertEquals(0, importResult.errorCount, "Should have no import errors")

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val monzoAccount = allAccounts.single { it.name == "Monzo" }
            val counterpartyAccounts = allAccounts.filter { it.id != monzoAccount.id }
            assertEquals(
                1,
                counterpartyAccounts.size,
                "Ephemeral anonuser ids must not fragment one real person into multiple accounts: $counterpartyAccounts",
            )
        }

    @Test
    fun `ephemeral counterparties reconcile onto one account across separate imports`() =
        runDbTest {
            val deviceId =
                repositories.deviceRepository.getOrCreateDevice(
                    DeviceInfo.Jvm("test-machine", "Test OS"),
                )
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }

            // Runs a full account+transaction import session against the given transactions fixture.
            suspend fun importSession(transactionsJson: String) {
                val sessionId =
                    repositories.apiSessionRepository.createSession(
                        deviceId = deviceId,
                        createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                        expiresAt = null,
                    )
                val mockEngine =
                    MockEngine { request ->
                        val url = request.url.toString()
                        val json =
                            when {
                                url.contains("/accounts") -> ACCOUNTS_JSON
                                url.contains("/transactions") && !url.contains("before=") -> transactionsJson
                                url.contains("/transactions") && url.contains("before=") -> EMPTY_TRANSACTIONS_JSON
                                else -> error("Unexpected request: $url")
                            }
                        respond(
                            content = json,
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                val apiClient =
                    createApiClient(
                        trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                        engine = mockEngine,
                    )
                downloadApiSessionAccounts(
                    token = "test-monzo-token",
                    apiClient = apiClient,
                    apiSessionRepository = repositories.apiSessionRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                )
                downloadApiSessionTransactions(
                    token = "test-monzo-token",
                    apiClient = apiClient,
                    apiSessionRepository = repositories.apiSessionRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )
            }

            // First import creates the "Olga Zakharenko" counterparty (named after the first spelling).
            importSession(TRANSACTIONS_WITH_EPHEMERAL_COUNTERPARTY_JSON)
            // Second, separate import sees the same person under a brand-new ephemeral id and a spelling
            // that never appeared before — it must reconcile via the persisted name key, not the exact name.
            importSession(TRANSACTIONS_WITH_EPHEMERAL_COUNTERPARTY_SECOND_IMPORT_JSON)

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val monzoAccount = allAccounts.single { it.name == "Monzo" }
            val counterpartyAccounts = allAccounts.filter { it.id != monzoAccount.id }
            assertEquals(
                1,
                counterpartyAccounts.size,
                "A second import of the same person must reuse the existing account, not create a duplicate: $counterpartyAccounts",
            )
            val nameKeyAttrs =
                repositories.accountAttributeRepository
                    .getByAccount(counterpartyAccounts.single().id)
                    .first()
                    .filter { it.attributeType.name == "counterparty-name-key" }
            assertEquals("olga zakharenko", nameKeyAttrs.single().value, "Account should carry one normalised name key")
        }

    @Test
    fun `own accounts with no activity are never created and the personal account gets no id suffix`() =
        runDbTest {
            val deviceId = repositories.deviceRepository.getOrCreateDevice(DeviceInfo.Jvm("test-machine", "Test OS"))
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                    expiresAt = null,
                )
            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> {
                                THREE_ACCOUNTS_JSON
                            }

                            url.contains("/transactions") && url.contains(PERSONAL_ACCOUNT_ID) && !url.contains("before=") -> {
                                PERSONAL_ACCOUNT_ACTIVITY_JSON
                            }

                            url.contains("/transactions") -> {
                                EMPTY_TRANSACTIONS_JSON
                            }

                            else -> {
                                error("Unexpected request: $url")
                            }
                        }
                    respond(
                        content = json,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val apiClient =
                createApiClient(
                    trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                    engine = mockEngine,
                )
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }

            downloadApiSessionAccounts(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val importResult =
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )

            assertEquals(1, importResult.transactionCount, "Only the personal account's transaction is downloaded")

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            assertEquals(
                setOf("Monzo", "Coffee Shop Ltd"),
                allAccounts.map { it.name }.toSet(),
                "Only the personal own account and its spend counterparty should be created, the personal " +
                    "account named exactly \"Monzo\" — no id-suffix collision with a pruned rewards/joint account",
            )
        }

    @Test
    fun `a self-transfer to the joint account resolves onto the joint own account not a new counterparty`() =
        runDbTest {
            val deviceId = repositories.deviceRepository.getOrCreateDevice(DeviceInfo.Jvm("test-machine", "Test OS"))
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                    expiresAt = null,
                )
            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> {
                                THREE_ACCOUNTS_JSON
                            }

                            url.contains("/transactions") && url.contains(PERSONAL_ACCOUNT_ID) && !url.contains("before=") -> {
                                SELF_TRANSFER_TO_JOINT_JSON
                            }

                            url.contains("/transactions") -> {
                                EMPTY_TRANSACTIONS_JSON
                            }

                            else -> {
                                error("Unexpected request: $url")
                            }
                        }
                    respond(
                        content = json,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val apiClient =
                createApiClient(
                    trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                    engine = mockEngine,
                )
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }

            downloadApiSessionAccounts(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val importResult =
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )

            assertEquals(1, importResult.transactionCount, "The self-transfer should be imported")
            assertEquals(0, importResult.errorCount)

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            assertEquals(
                setOf("Monzo", "Monzo Joint"),
                allAccounts.map { it.name }.toSet(),
                "Rewards must stay pruned (no activity); the self-transfer's counterparty must reuse the " +
                    "joint own account instead of minting a third account",
            )

            val monzoAccount = allAccounts.single { it.name == "Monzo" }
            val jointAccount = allAccounts.single { it.name == "Monzo Joint" }
            val transfer =
                repositories.transactionRepository
                    .getTransactionsByAccount(monzoAccount.id)
                    .first()
                    .single()
            assertEquals(monzoAccount.id, transfer.sourceAccountId, "Money should leave the personal account")
            assertEquals(
                jointAccount.id,
                transfer.targetAccountId,
                "Money should land on the existing joint own account, not a new counterparty account",
            )
            assertTrue(transfer.amount.hasDisplayValue("1000.00"))

            // Neither account may have been keyed on the account holder's own Monzo user id — that was
            // the bug: the counterparty resolver fell through to "user:<id>" because counterparty.id was
            // absent, and a self-transfer's user_id is the holder's own id (not an ephemeral anonuser_…).
            val allExternalIds =
                allAccounts.flatMap { account ->
                    repositories.accountAttributeRepository
                        .getByAccount(account.id)
                        .first()
                        .filter { it.attributeType.name == "account-external-id" }
                        .map { it.value }
                }
            assertTrue(
                allExternalIds.none { it == "user:$PERSONAL_OWN_USER_ID" },
                "No account should be keyed on the account holder's own user id: $allExternalIds",
            )
        }

    @Test
    fun `a pre-existing bare account of the same name is adopted instead of duplicated`() =
        runDbTest {
            // Mirrors a CSV import (or a manually created account) getting to "Monzo Joint" first, with
            // no bank identity of its own — exactly what the import-directory auto-create-by-name feature
            // produces. The API import must fill in this account's identity/owner attributes rather than
            // forking a second "Monzo Joint".
            val preExisting =
                repositories.accountRepository.createAccount(
                    Account(id = AccountId(0), name = "Monzo Joint", openingDate = Instant.fromEpochMilliseconds(1_700_000_000_000L)),
                )

            val deviceId = repositories.deviceRepository.getOrCreateDevice(DeviceInfo.Jvm("test-machine", "Test OS"))
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                    expiresAt = null,
                )
            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> {
                                THREE_ACCOUNTS_JSON
                            }

                            url.contains("/transactions") && url.contains(PERSONAL_ACCOUNT_ID) && !url.contains("before=") -> {
                                SELF_TRANSFER_TO_JOINT_JSON
                            }

                            url.contains("/transactions") -> {
                                EMPTY_TRANSACTIONS_JSON
                            }

                            else -> {
                                error("Unexpected request: $url")
                            }
                        }
                    respond(
                        content = json,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val apiClient =
                createApiClient(
                    trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                    engine = mockEngine,
                )
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }

            downloadApiSessionAccounts(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )
            importApiSessionTransactions(
                apiSessionRepository = repositories.apiSessionRepository,
                currencyRepository = repositories.currencyRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            assertEquals(
                setOf("Monzo", "Monzo Joint"),
                allAccounts.map { it.name }.toSet(),
                "The API import must not fork a second account for the same name",
            )
            val jointAccount = allAccounts.single { it.name == "Monzo Joint" }
            assertEquals(preExisting, jointAccount.id, "The pre-existing bare account must be adopted, not replaced")

            val jointAttrs = repositories.accountAttributeRepository.getByAccount(jointAccount.id).first()
            assertEquals(
                JOINT_ACCOUNT_ID,
                jointAttrs.single { it.attributeType.name == "account-external-id" }.value,
                "The adopted account must gain Monzo's external id, so future imports match it directly",
            )
            assertTrue(
                jointAttrs.any { it.attributeType.name == "account-sort-code" },
                "The adopted account must gain the joint account's bank details",
            )

            // "including owner": both joint-account owners must be linked to THIS account, the one that
            // pre-existed, not to some other id.
            val allPeople = repositories.personRepository.getAllPeople().first()
            val ownerNames = allPeople.map { it.firstName }.toSet()
            assertTrue(
                ownerNames.containsAll(setOf("Nikolay", "Olga")),
                "Both joint-account owners should be created: $ownerNames",
            )
            val jointOwnerPersonIds =
                allPeople.filter { person ->
                    repositories.personAccountOwnershipRepository
                        .getOwnershipsByPerson(person.id)
                        .first()
                        .any { it.accountId == jointAccount.id }
                }
            assertEquals(2, jointOwnerPersonIds.size, "Both owners must be linked to the pre-existing (adopted) account")
        }

    @Test
    fun `the rewards account is created and named Monzo Rewards when it does carry activity`() =
        runDbTest {
            val deviceId = repositories.deviceRepository.getOrCreateDevice(DeviceInfo.Jvm("test-machine", "Test OS"))
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                    expiresAt = null,
                )
            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> {
                                THREE_ACCOUNTS_JSON
                            }

                            url.contains("/transactions") && url.contains(REWARDS_ACCOUNT_ID) && !url.contains("before=") -> {
                                REWARDS_ACTIVITY_JSON
                            }

                            url.contains("/transactions") -> {
                                EMPTY_TRANSACTIONS_JSON
                            }

                            else -> {
                                error("Unexpected request: $url")
                            }
                        }
                    respond(
                        content = json,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val apiClient =
                createApiClient(
                    trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                    engine = mockEngine,
                )
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }

            downloadApiSessionAccounts(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val importResult =
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )

            assertEquals(1, importResult.transactionCount, "The rewards transaction should be imported")

            val accountNames =
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .map { it.name }
            assertTrue(
                "Monzo Rewards" in accountNames,
                "The rewards account should be created (it has activity) and named distinctly from " +
                    "\"Monzo\", not pruned and not carrying an id suffix: $accountNames",
            )
            assertTrue(
                accountNames.none { it.startsWith("Monzo Joint") },
                "The joint account has no activity in this scenario and must stay pruned: $accountNames",
            )
        }
}
