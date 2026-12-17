package com.moneymanager.core.model

sealed interface EntityIdentifier

/** The engine puts each into one form. */
sealed interface AccountIdentifier : EntityIdentifier {
    data class BankAccount(
        val country: String,
        val bankCode: String,
        val number: String,
    ) : AccountIdentifier

    data class Iban(
        val value: String,
    ) : AccountIdentifier

    data class CardLastFour(
        val digits: String,
    ) : AccountIdentifier

    /** A provider's own account id, a wallet address. */
    data class Other(
        val type: String,
        val value: String,
        val shareable: Boolean = false,
    ) : AccountIdentifier
}

sealed interface EntityRecord {
    val names: List<Fact<String>>
    val identifiers: List<Fact<EntityIdentifier>>
}

/** Empty if the source says nothing about the account. */
data class AccountRecord(
    override val names: List<Fact<String>>,
    override val identifiers: List<Fact<AccountIdentifier>>,
    /** The people the source says own it: the holder of a statement, or the friend who was paid. */
    val owners: List<Fact<PersonRecord>> = emptyList(),
    /** How others write that money goes through it to somebody else: 'PAYPAL \*(.+)'. */
    val through: List<Fact<String>> = emptyList(),
) : EntityRecord

data class PersonRecord(
    override val names: List<Fact<String>>,
    override val identifiers: List<Fact<PersonIdentifier>> = emptyList(),
) : EntityRecord

/** Never empty: an amount is always of something. */
data class AssetRecord(
    override val names: List<Fact<String>> = emptyList(),
    override val identifiers: List<Fact<AssetIdentifier>> = emptyList(),
    /** At most one of each. */
    val kind: Fact<AssetKind>? = null,
    val decimals: Fact<Int>? = null,
) : EntityRecord

enum class AssetKind { CURRENCY, CRYPTO, SECURITY, PROPERTY }

/** "Monzo user id" and its value. */
data class PersonIdentifier(
    val type: String,
    val value: String,
) : EntityIdentifier

sealed interface AssetIdentifier : EntityIdentifier {
    /** The source says that it is a currency. */
    data class CurrencyCode(
        val code: String,
    ) : AssetIdentifier

    /** The source says that it is a ticker. Other assets can have the same one. */
    data class Ticker(
        val value: String,
    ) : AssetIdentifier

    /** "Kraken asset code". The source doesn't say what sort of code it is. Shareable if the provider gives an id as well. */
    data class ProviderCode(
        val type: String,
        val code: String,
        val shareable: Boolean = false,
    ) : AssetIdentifier

    /** An ISIN, a contract address, a provider's id. */
    data class Other(
        val type: String,
        val value: String,
    ) : AssetIdentifier
}
