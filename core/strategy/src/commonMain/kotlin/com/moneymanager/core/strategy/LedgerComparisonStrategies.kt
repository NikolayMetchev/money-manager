package com.moneymanager.core.strategy

private fun sqliteLedgerRules(code: String) =
    """[
      { "then": { "time": { "read": "{posted}", "formats": ["yyyy-MM-dd HH:mm:ss.SSS", "yyyy-MM-dd HH:mm:ss", "iso"] },
                   "description": ["{description}", "{event}"], "identifiers": { "Ledger event": "{event}" },
                   "lines": {
                     "source": { "is": "own", "account": { "name": "{source}" }, "asset": { "ids": { "$code": "{asset}" } }, "amount": "-{amount}" },
                     "target": { "is": "own", "account": { "name": "{target}" }, "asset": { "ids": { "$code": ["{to_asset}", "{asset}"] } }, "amount": ["{received}", "{amount}"] }
                   } } },
      { "if": [{ "value": "{to_asset}", "blank": false }, { "value": "{to_asset}", "is": "{asset}", "not": true }],
        "then": { "lines": { "source": { "exchanged": true }, "target": { "exchanged": true } } } },
      { "if": [{ "value": "{excluded}", "is": "1" }], "then": { "void": "Excluded in source ledger" } },
      { "if": [{ "value": "{amount}", "sign": "+", "not": true }, { "value": "{received}", "sign": "+", "not": true }],
        "then": { "skip": "Moves nothing" } }
    ]"""

internal val GNUCASH_SQLITE get() =
    """{
      "name": "GnuCash", "comparison": "GnuCash",
      "recognise": { "kind": "sqlite", "tables": ["accounts", "commodities", "splits", "transactions"] },
      "query": "${GNUCASH_QUERY.replace('\n', ' ')}",
      "rowsFrom": { "splits": [{ "guid": "{split}" }, { "guid": "{other}" }], "transactions": { "guid": "{tx}" } },
      "rules": ${sqliteLedgerRules("GnuCash asset code")}
    }"""

private const val GNUCASH_QUERY =
    """
    WITH RECURSIVE paths(guid, path) AS (
        SELECT guid, '' FROM accounts WHERE parent_guid IS NULL
        UNION ALL
        SELECT a.guid, CASE WHEN p.path = '' THEN a.name ELSE p.path || ':' || a.name END
        FROM accounts a JOIN paths p ON p.guid = a.parent_guid
    ), legs AS (
        SELECT s.guid, s.tx_guid, p.path AS wallet, c.mnemonic AS asset,
               decimal_ratio(s.quantity_num, s.quantity_denom) AS quantity, s.quantity_num AS signed_num,
               count(*) OVER (PARTITION BY s.tx_guid) AS leg_count
        FROM splits s JOIN paths p ON p.guid = s.account_guid
        JOIN accounts a ON a.guid = s.account_guid JOIN commodities c ON c.guid = a.commodity_guid
    ), pairs AS (
        SELECT d.tx_guid AS tx, d.guid AS split, r.guid AS other, d.wallet AS source, r.wallet AS target,
               substr(d.quantity, 2) AS amount, d.asset,
               CASE WHEN r.asset <> d.asset THEN r.quantity END AS received,
               CASE WHEN r.asset <> d.asset THEN r.asset END AS to_asset
        FROM legs d JOIN legs r ON r.tx_guid = d.tx_guid AND r.signed_num > 0
        WHERE d.leg_count = 2 AND d.signed_num < 0 AND
          (d.asset <> r.asset OR substr(d.quantity, 2) = r.quantity)
    ), movements AS (
        SELECT tx AS event, tx, split, other, source, target, amount, asset, received, to_asset FROM pairs
        UNION ALL
        SELECT l.guid, l.tx_guid, l.guid, NULL,
               CASE WHEN l.signed_num < 0 THEN l.wallet ELSE 'Split clearing' END,
               CASE WHEN l.signed_num < 0 THEN 'Split clearing' ELSE l.wallet END,
               ltrim(l.quantity, '-'), l.asset, NULL, NULL
        FROM legs l WHERE NOT EXISTS (SELECT 1 FROM pairs p WHERE p.tx = l.tx_guid)
    )
    SELECT m.*, strftime('%Y-%m-%d %H:%M:%f', t.post_date) AS posted, t.description, 0 AS excluded
    FROM movements m JOIN transactions t ON t.guid = m.tx ORDER BY posted, event
    """

internal val MONEY_MANAGER_SQLITE get() =
    """{
      "name": "Money Manager", "comparison": "Money Manager",
      "recognise": { "kind": "sqlite", "tables": ["account", "transfer", "trade", "transfer_attribute", "trade_attribute"] },
      "query": "${MONEY_MANAGER_QUERY.replace('\n', ' ')}",
      "rowsFrom": { "transfer": { "id": "{transfer_id}" }, "trade": { "id": "{trade_id}" } },
      "rules": ${sqliteLedgerRules("Money Manager asset code")}
    }"""

private const val MONEY_MANAGER_QUERY =
    """
    WITH movements AS (
        SELECT 'transfer ' || id AS event, id AS transfer_id, NULL AS trade_id, timestamp, description,
               source_account_id, target_account_id, amount, asset_id, NULL AS received, NULL AS to_asset_id,
               EXISTS (SELECT 1 FROM transfer_attribute a WHERE a.transaction_id = t.id AND a.attribute_type_id = -1) AS excluded
        FROM transfer t
        UNION ALL
        SELECT 'trade ' || id, NULL, id, timestamp, description, from_account_id, to_account_id,
               from_amount, from_asset_id, to_amount, to_asset_id,
               EXISTS (SELECT 1 FROM trade_attribute a WHERE a.trade_id = t.id AND a.attribute_type_id = -1)
        FROM trade t
    )
    SELECT m.event, m.transfer_id, m.trade_id,
           strftime('%Y-%m-%d %H:%M:%f', m.timestamp / 1000.0, 'unixepoch') AS posted,
           m.description, s.name AS source, t.name AS target, decimal_ratio(m.amount, a.scale_factor) AS amount, a.code AS asset,
           CASE WHEN b.id IS NOT NULL THEN decimal_ratio(m.received, b.scale_factor) END AS received,
           b.code AS to_asset, m.excluded
    FROM movements m JOIN account s ON s.id = m.source_account_id JOIN account t ON t.id = m.target_account_id
    JOIN asset_details a ON a.id = m.asset_id LEFT JOIN asset_details b ON b.id = m.to_asset_id
    ORDER BY m.timestamp, m.event
    """
