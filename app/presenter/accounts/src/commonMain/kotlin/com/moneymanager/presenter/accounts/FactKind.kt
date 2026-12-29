package com.moneymanager.presenter.accounts

import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.importengineapi.Setting
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome

data class FactField(
    val label: String,
    val placeholder: String = "",
    val hint: String = "",
)

private val countryCode = FactField("Country code", placeholder = "GB")
private val accountNumber = FactField("Account number")

/** The fields and choices for adding information to an account. */
enum class FactKind(
    val label: String,
    val fields: List<FactField> = emptyList(),
    val choiceLabel: String = "",
) {
    NAME("Another name", listOf(FactField("Another name"))),
    BANK("Sort code and account number", listOf(countryCode, FactField("Sort code"), accountNumber)),
    IBAN("IBAN", listOf(FactField("IBAN"))),
    CARD("Last four digits of a card", listOf(FactField("Last four digits"))),
    NUMBER("Account number", listOf(countryCode, accountNumber)),
    OWNER("Owner", listOf(FactField("Name of a new person")), choiceLabel = "Owner"),
    FEES("Where fees go", choiceLabel = "Fees go to"),
    LOCATION("Location", choiceLabel = "Location"),
    PATTERN("Any name like", listOf(FactField("Any name like", hint = "A pattern: it means this account"))),
    INSTITUTION("What an institution calls it", listOf(FactField("Institution"), FactField("What it calls it"))),
    THROUGH(
        "Money goes through it",
        listOf(FactField("How its statements write it (a pattern)", hint = "Money goes through this account, to who is named")),
    ),
    DETAIL("Detail", listOf(FactField("Detail", placeholder = "Branch"), FactField("Value"))),
    ;

    fun choices(
        choices: Choices,
        account: Long,
    ): List<Choice> =
        when (this) {
            OWNER -> choices.people
            FEES -> choices.accounts.filter { it.id != account }
            LOCATION -> choices.locations
            else -> emptyList()
        }

    fun request(
        pages: AccountsPages,
        account: Long,
        fields: List<String>,
        choice: Choice? = null,
    ): FactRequest? {
        val values = fields.map(String::trim)
        val chosenOwner = this == OWNER && choice != null
        if (!chosenOwner && (values.size != this.fields.size || values.any(String::isEmpty))) return null
        val first = values.firstOrNull().orEmpty()

        fun fact(value: TypedFact) = FactRequest { pages.addFact(account, value) }

        fun number(identifier: AccountIdentifier): FactRequest {
            val value = TypedFact.AccountId(identifier)
            return FactRequest(value) { pages.addFact(account, value) }
        }

        return when (this) {
            NAME -> fact(TypedFact.Name(first))
            BANK -> number(AccountIdentifier.BankAccount(country = first, bankCode = values[1], number = values[2]))
            IBAN -> number(AccountIdentifier.Iban(first))
            CARD -> number(AccountIdentifier.CardLastFour(first))
            NUMBER -> number(AccountIdentifier.AccountNumber(country = first, number = values[1]))
            OWNER -> fact(choice?.let { TypedFact.Owner(it.id) } ?: TypedFact.NewOwner(first))
            FEES -> choice?.let { FactRequest { pages.set(account, Setting.FeeAccount(it.id)) } }
            LOCATION -> choice?.let { FactRequest { pages.set(account, Setting.Location(it.id)) } }
            PATTERN -> FactRequest { pages.addPattern(account, first) }
            INSTITUTION -> FactRequest { pages.addInstitutionName(account, first, values[1]) }
            THROUGH -> fact(TypedFact.Through(first))
            DETAIL -> FactRequest { pages.set(account, Setting.Detail(first, values[1])) }
        }
    }
}

class FactRequest(
    val number: TypedFact.AccountId? = null,
    val save: suspend () -> SaveOutcome<Preview>,
)
