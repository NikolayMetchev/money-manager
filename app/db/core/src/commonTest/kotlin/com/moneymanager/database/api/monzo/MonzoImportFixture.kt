package com.moneymanager.database.api.monzo
import com.moneymanager.test.database.DbTest

/**
 * Anonymised Monzo account used across fixtures.
 * Fields not relevant to the import are omitted; the parser only reads:
 *   id, description (accounts) / created, amount, currency, description,
 *   merchant.name, counterparty.name (transactions).
 */
internal const val ACCOUNT_ID = "acc_00009TEST000000000001"
private const val ACCOUNT_DESCRIPTION = "user_00009TEST000000user"

internal const val ACCOUNTS_JSON =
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

internal const val SHARED_OWNER_SECOND_ACCOUNT_ID = "acc_00009TEST000000000099"

internal const val ACCOUNTS_WITH_SHARED_OWNER_ID_JSON =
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
internal const val SHARED_OWNER_FIRST_ACCOUNT_ACTIVITY_JSON =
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

internal const val SHARED_OWNER_SECOND_ACCOUNT_ACTIVITY_JSON =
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
internal const val TRANSACTIONS_PAGE_1_JSON =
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

internal const val EMPTY_TRANSACTIONS_JSON = """{ "transactions": [] }"""

internal const val TRANSACTIONS_WITH_COUNTERPARTY_IDS_JSON =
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

internal const val TRANSACTIONS_WITH_BANK_COUNTERPARTY_JSON =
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

internal const val TRANSACTIONS_WITH_PERSONAL_COUNTERPARTY_JSON =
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

internal const val TRANSACTIONS_WITH_MIDDLE_NAME_COUNTERPARTY_JSON =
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
internal const val TRANSACTIONS_WITH_EPHEMERAL_COUNTERPARTY_JSON =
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
internal const val TRANSACTIONS_WITH_EPHEMERAL_COUNTERPARTY_SECOND_IMPORT_JSON =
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

internal const val TRANSACTIONS_WITH_ATM_WITHDRAWALS_JSON =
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

internal const val TRANSACTIONS_WITH_ATM_WITHDRAWALS_FOLLOW_UP_JSON =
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

internal const val TRANSACTIONS_WITH_ATM_AND_COUNTERPARTY_IDS_JSON =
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
internal const val TRANSACTION_WITH_NULL_ATM_FEES_JSON =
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
internal const val TRANSACTION_WITH_ATM_FEE_JSON =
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
internal const val DECLINED_ONLY_PAGE_JSON =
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
internal const val SETTLED_AFTER_DECLINED_PAGE_JSON =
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
internal const val TRANSACTIONS_WITH_LOCAL_CURRENCY_JSON =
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
internal const val PERSONAL_ACCOUNT_ID = "acc_00009TEST_PERSONAL01"
internal const val PERSONAL_OWN_USER_ID = "user_00009TEST_PERSONALown"
internal const val REWARDS_ACCOUNT_ID = "acc_00009TEST_REWARDS001"
internal const val JOINT_ACCOUNT_ID = "acc_00009TEST_JOINT00001"

internal const val THREE_ACCOUNTS_JSON =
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
internal const val SELF_TRANSFER_TO_JOINT_JSON =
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
internal const val PERSONAL_ACCOUNT_ACTIVITY_JSON =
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
internal const val REWARDS_ACTIVITY_JSON =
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

internal abstract class MonzoImportFixture : DbTest() {
    override val installBuiltInStrategies: Boolean = true
}
