package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.RecordKey
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Sign
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.described
import com.moneymanager.domain.model.rules.firstOf
import com.moneymanager.domain.model.rules.named
import com.moneymanager.domain.model.rules.sum
import com.moneymanager.domain.model.rules.text

private fun koinlyName(column: String): Value =
    Value.Cases(
        read = text("{$column}"),
        cases = listOf(Case(matches = "^([^;]+)", gives = text("$1"))),
    )

private fun koinlyAsset(column: String): AssetPart =
    AssetPart(
        sharedIds = mapOf("Koinly asset code" to koinlyName(column)),
        ids =
            mapOf(
                "Koinly asset id" to
                    Value.Cases(
                        read = text("{$column}"),
                        cases = listOf(Case(matches = "^[^;]+;(.+)$", gives = text("$1"))),
                    ),
            ),
    )

val KOINLY_CSV: Strategy
    get() =
        Strategy(
            name = "Koinly",
            comparison = "Koinly",
            recognise =
                Recognise(
                    kind = FileKind.CSV,
                    columns =
                        listOf(
                            "ID (read-only)",
                            "Date (UTC)",
                            "Type",
                            "Tag",
                            "From Wallet (read-only)",
                            "From Wallet ID",
                            "From Amount",
                            "From Currency",
                            "To Wallet (read-only)",
                            "To Wallet ID",
                            "To Amount",
                            "To Currency",
                            "Fee Amount",
                            "Fee Currency",
                            "Net Worth Amount",
                            "Net Worth Currency",
                            "Fee Worth Amount",
                            "Fee Worth Currency",
                            "Net Value (read-only)",
                            "Fee Value (read-only)",
                            "Value Currency (read-only)",
                            "Deleted",
                            "From Source (read-only)",
                            "To Source (read-only)",
                            "Negative Balances (read-only)",
                            "Missing Rates (read-only)",
                            "Missing Cost Basis (read-only)",
                            "Synced To Accounting At (UTC read-only)",
                            "TxSrc",
                            "TxDest",
                            "TxHash",
                            "Description",
                        ),
                    optional = listOf("Parent ID (read-only)", "Method Name (read-only)"),
                ),
            rules =
                listOf(
                    Rule(
                        then =
                            Then(
                                time = Value.Time(read = text("{Date (UTC)}"), formats = listOf("yyyy-MM-dd HH:mm:ss", "iso")),
                                description =
                                    firstOf(
                                        text("{Description}"),
                                        text("{Method Name (read-only)}"),
                                        text("{Tag}"),
                                        text("{Type}"),
                                    ),
                                identifiers = mapOf("Koinly row" to text("{ID (read-only)}")),
                                attributes =
                                    mapOf(
                                        "Type" to text("{Type}"),
                                        "Tag" to text("{Tag}"),
                                        "Blockchain transaction" to text("{TxHash}"),
                                        "Parent ID" to text("{Parent ID (read-only)}"),
                                        "Method" to text("{Method Name (read-only)}"),
                                    ),
                            ),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Deleted}"),
                                    isAny = listOf(text("true"), text("TRUE"), text("True")),
                                ),
                            ),
                        then = Then(void = text("Deleted in Koinly")),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{From Amount}"), sign = Sign.POSITIVE)),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "from" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = described(AccountPart(name = koinlyName("From Wallet (read-only)"))),
                                                asset = koinlyAsset("From Currency"),
                                                amount = text("-{From Amount}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{To Amount}"), sign = Sign.POSITIVE)),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "to" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = described(AccountPart(name = koinlyName("To Wallet (read-only)"))),
                                                asset = koinlyAsset("To Currency"),
                                                amount = text("{To Amount}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{From Amount}"), sign = Sign.POSITIVE, not = true),
                                Condition(value = text("{To Amount}"), sign = Sign.POSITIVE),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "external" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = described(AccountPart(name = firstOf(text("{Tag}"), text("External")))),
                                                asset = koinlyAsset("To Currency"),
                                                amount = text("-{To Amount}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{To Amount}"), sign = Sign.POSITIVE, not = true),
                                Condition(value = text("{From Amount}"), sign = Sign.POSITIVE),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "external" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = described(AccountPart(name = firstOf(text("{Tag}"), text("External")))),
                                                asset = koinlyAsset("From Currency"),
                                                amount = text("{From Amount}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{From Amount}"), sign = Sign.POSITIVE),
                                Condition(value = text("{To Amount}"), sign = Sign.POSITIVE),
                                Condition(
                                    value = text("{From Currency}"),
                                    isAny = listOf(text("{To Currency}")),
                                    not = true,
                                ),
                            ),
                        then = Then(lines = mapOf("from" to LinePart(exchanged = true), "to" to LinePart(exchanged = true))),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{From Amount}"), sign = Sign.POSITIVE),
                                Condition(value = text("{To Amount}"), sign = Sign.POSITIVE),
                                Condition(value = text("{From Currency}"), isAny = listOf(text("{To Currency}"))),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "difference" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = named("Transfer difference"),
                                                asset = koinlyAsset("From Currency"),
                                                amount = sum(text("{From Amount}"), text("-{To Amount}")),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{Fee Amount}"), sign = Sign.POSITIVE)),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "fee debit" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account =
                                                    described(
                                                        AccountPart(
                                                            name =
                                                                firstOf(
                                                                    koinlyName("From Wallet (read-only)"),
                                                                    koinlyName("To Wallet (read-only)"),
                                                                ),
                                                        ),
                                                    ),
                                                asset = koinlyAsset("Fee Currency"),
                                                amount = text("-{Fee Amount}"),
                                            ),
                                        "fee" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = named("Fees"),
                                                asset = koinlyAsset("Fee Currency"),
                                                amount = text("{Fee Amount}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{From Amount}"), sign = Sign.POSITIVE, not = true),
                                Condition(value = text("{To Amount}"), sign = Sign.POSITIVE, not = true),
                                Condition(value = text("{Fee Amount}"), sign = Sign.POSITIVE, not = true),
                            ),
                        then = Then(skip = text("Moves nothing")),
                    ),
                ),
        )

private fun accointingAsset(
    column: String,
    name: String = "temporaryCurrencyName",
): AssetPart =
    AssetPart(
        ids =
            mapOf(
                "Accointing asset code" to
                    Value.Cases(
                        read = text("{$column}"),
                        cases = listOf(Case(matches = """^(?!\?\?\?$)(.+)$""", gives = text("$1"))),
                    ),
            ),
        name =
            Value.Cases(
                read = text("{$column}"),
                cases = listOf(Case(matches = """^\?\?\?$""", gives = text("{$name}"))),
            ),
    )

val ACCOINTING_EXCEL: Strategy
    get() =
        Strategy(
            name = "Accointing",
            comparison = "Accointing",
            recognise =
                Recognise(
                    kind = FileKind.EXCEL,
                    columns =
                        listOf(
                            "timeExecuted",
                            "type",
                            "boughtQuantity",
                            "boughtCurrency",
                            "boughtCurrencyId",
                            "soldQuantity",
                            "soldCurrency",
                            "soldCurrencyId",
                            "feeQuantity",
                            "feeCurrency",
                            "feeCurrencyId",
                            "classification",
                            "walletName",
                            "walletProvider",
                            "txId",
                            "primaryAddress",
                            "otherAddress",
                            "temporaryCurrencyName",
                            "temporaryFeeCurrencyName",
                            "temporaryBoughtCurrencyTicker",
                            "temporarySoldCurrencyTicker",
                            "temporaryFeeCurrencyTicker",
                            "id",
                            "associatedTransferId",
                            "comments",
                        ),
                    optional = listOf("providerId"),
                ),
            rules =
                listOf(
                    Rule(
                        then =
                            Then(
                                time =
                                    Value.Time(
                                        read = text("{timeExecuted}"),
                                        formats = listOf("d/M/yyyy HH:mm:ss", "d/M/yyyy", "iso"),
                                    ),
                                description = firstOf(text("{comments}"), text("{classification}"), text("{type}")),
                                identifiers = mapOf("Accointing row" to text("{id}")),
                                attributes =
                                    mapOf(
                                        "Type" to text("{type}"),
                                        "Classification" to text("{classification}"),
                                        "Blockchain transaction" to text("{txId}"),
                                        "Associated transfer" to text("{associatedTransferId}"),
                                    ),
                            ),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{classification}"), isAny = listOf(text("ignored")))),
                        then = Then(void = text("Ignored in Accointing")),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{soldQuantity}"), sign = Sign.POSITIVE)),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "sold" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("{walletName}"),
                                                asset = accointingAsset("soldCurrency"),
                                                amount = text("-{soldQuantity}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{boughtQuantity}"), sign = Sign.POSITIVE)),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "bought" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("{walletName}"),
                                                asset = accointingAsset("boughtCurrency"),
                                                amount = text("{boughtQuantity}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{type}"), isAny = listOf(text("deposit"))),
                                Condition(value = text("{boughtQuantity}"), sign = Sign.POSITIVE),
                                Condition(value = text("{associatedTransferId}"), blank = true),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "external" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account =
                                                    described(
                                                        AccountPart(name = firstOf(text("{classification}"), text("External"))),
                                                    ),
                                                asset = accointingAsset("boughtCurrency"),
                                                amount = text("-{boughtQuantity}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{type}"), isAny = listOf(text("withdraw"))),
                                Condition(value = text("{soldQuantity}"), sign = Sign.POSITIVE),
                                Condition(value = text("{associatedTransferId}"), blank = true),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "external" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account =
                                                    described(
                                                        AccountPart(name = firstOf(text("{classification}"), text("External"))),
                                                    ),
                                                asset = accointingAsset("soldCurrency"),
                                                amount = text("{soldQuantity}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{type}"), isAny = listOf(text("withdraw"))),
                                Condition(value = text("{associatedTransferId}"), blank = false),
                            ),
                        then =
                            Then(
                                record = RecordKey(text("transfer {id}")),
                                lines =
                                    mapOf(
                                        "difference" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = named("Transfer difference"),
                                                asset = accointingAsset("soldCurrency"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{type}"), isAny = listOf(text("deposit"))),
                                Condition(value = text("{associatedTransferId}"), blank = false),
                            ),
                        then = Then(record = RecordKey(text("transfer {associatedTransferId}"))),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{soldQuantity}"), sign = Sign.POSITIVE),
                                Condition(value = text("{boughtQuantity}"), sign = Sign.POSITIVE),
                                Condition(value = text("{soldCurrency}"), isAny = listOf(text("{boughtCurrency}"))),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "difference" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = named("Order difference"),
                                                asset = accointingAsset("soldCurrency"),
                                                amount = sum(text("{soldQuantity}"), text("-{boughtQuantity}")),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{soldQuantity}"), sign = Sign.POSITIVE),
                                Condition(value = text("{boughtQuantity}"), sign = Sign.POSITIVE),
                                Condition(
                                    value = text("{soldCurrency}"),
                                    isAny = listOf(text("{boughtCurrency}")),
                                    not = true,
                                ),
                            ),
                        then = Then(lines = mapOf("sold" to LinePart(exchanged = true), "bought" to LinePart(exchanged = true))),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{feeQuantity}"), sign = Sign.POSITIVE)),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "fee debit" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("{walletName}"),
                                                asset =
                                                    accointingAsset(
                                                        "feeCurrency",
                                                        "temporaryFeeCurrencyName",
                                                    ),
                                                amount = text("-{feeQuantity}"),
                                            ),
                                        "fee" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = named("Fees"),
                                                asset = accointingAsset("feeCurrency", "temporaryFeeCurrencyName"),
                                                amount = text("{feeQuantity}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{soldQuantity}"), sign = Sign.POSITIVE, not = true),
                                Condition(value = text("{boughtQuantity}"), sign = Sign.POSITIVE, not = true),
                                Condition(value = text("{feeQuantity}"), sign = Sign.POSITIVE, not = true),
                            ),
                        then = Then(skip = text("Moves nothing")),
                    ),
                ),
        )
