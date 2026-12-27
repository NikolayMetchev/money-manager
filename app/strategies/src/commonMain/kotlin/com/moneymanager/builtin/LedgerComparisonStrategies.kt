package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Sign
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.firstOf
import com.moneymanager.domain.model.rules.named
import com.moneymanager.domain.model.rules.text

private fun sqliteLedgerRules(code: String): List<Rule> =
    listOf(
        Rule(
            then =
                Then(
                    time =
                        Value.Time(
                            read = text("{posted}"),
                            formats = listOf("yyyy-MM-dd HH:mm:ss.SSS", "yyyy-MM-dd HH:mm:ss", "iso"),
                        ),
                    description = firstOf(text("{description}"), text("{event}")),
                    identifiers = mapOf("Ledger event" to text("{event}")),
                    lines =
                        mapOf(
                            "source" to
                                LinePart(
                                    standing = LineIs.OWN,
                                    account = named("{source}"),
                                    asset = AssetPart(ids = mapOf(code to text("{asset}"))),
                                    amount = text("-{amount}"),
                                ),
                            "target" to
                                LinePart(
                                    standing = LineIs.OWN,
                                    account = named("{target}"),
                                    asset = AssetPart(ids = mapOf(code to firstOf(text("{to_asset}"), text("{asset}")))),
                                    amount = firstOf(text("{received}"), text("{amount}")),
                                ),
                        ),
                ),
        ),
        Rule(
            conditions =
                listOf(
                    Condition(value = text("{to_asset}"), blank = false),
                    Condition(value = text("{to_asset}"), isAny = listOf(text("{asset}")), not = true),
                ),
            then = Then(lines = mapOf("source" to LinePart(exchanged = true), "target" to LinePart(exchanged = true))),
        ),
        Rule(
            conditions = listOf(Condition(value = text("{excluded}"), isAny = listOf(text("1")))),
            then = Then(void = text("Excluded in source ledger")),
        ),
        Rule(
            conditions =
                listOf(
                    Condition(value = text("{amount}"), sign = Sign.POSITIVE, not = true),
                    Condition(value = text("{received}"), sign = Sign.POSITIVE, not = true),
                ),
            then = Then(skip = text("Moves nothing")),
        ),
    )

internal val GNUCASH_SQLITE: Strategy
    get() =
        Strategy(
            name = "GnuCash",
            comparison = "GnuCash",
            recognise =
                Recognise(
                    kind = FileKind.SQLITE,
                    tables = listOf("accounts", "commodities", "splits", "transactions"),
                ),
            query = GNUCASH_QUERY.replace('\n', ' '),
            rowsFrom =
                mapOf(
                    "splits" to listOf(mapOf("guid" to text("{split}")), mapOf("guid" to text("{other}"))),
                    "transactions" to listOf(mapOf("guid" to text("{tx}"))),
                ),
            rules = sqliteLedgerRules("GnuCash asset code"),
        )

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

internal val MONEY_MANAGER_SQLITE: Strategy
    get() =
        Strategy(
            name = "Money Manager",
            comparison = "Money Manager",
            recognise =
                Recognise(
                    kind = FileKind.SQLITE,
                    tables = listOf("account", "transfer", "trade", "transfer_attribute", "trade_attribute"),
                ),
            query = MONEY_MANAGER_QUERY.replace('\n', ' '),
            rowsFrom =
                mapOf(
                    "transfer" to listOf(mapOf("id" to text("{transfer_id}"))),
                    "trade" to listOf(mapOf("id" to text("{trade_id}"))),
                ),
            rules = sqliteLedgerRules("Money Manager asset code"),
        )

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
