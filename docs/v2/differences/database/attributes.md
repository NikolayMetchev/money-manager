# Differences from `main`: attributes

Status: **for review**. Part of the [database differences](README.md). The design is
[here](../../design/database/attributes.md).

## The difference in one picture

On `main`, an attribute is the place for any fact without a column. Four kinds of fact share it.

```mermaid
flowchart LR
    A["Attributes on <code>main</code>"] --> B["Details from the source<br/>category, mandate"]
    A --> C["The source's own ids<br/>koinly-id, wise-id"]
    A --> D["Other amounts and dates<br/>foreign amount, posted date"]
    A --> E["Things the app acts on<br/>excluded, payslip-line"]
    B --> B2["<b>Attributes</b>"]
    C --> C2["<code>record_transaction_identifier</code>"]
    D --> D2["Attributes, or the design for<br/>payments in two currencies"]
    E --> E2["A table each"]
```

Code on `main` finds these facts by a fixed id or name. A strategy or a person who writes an attribute with such a name
changes what the app does.

## Tables

| `main` | v2 |
|---|---|
| `attribute_type` | `attribute_name`. There are no built-in rows with fixed ids |
| `observation_attribute` | `record_attribute` |
| `transfer_attribute`, `trade_attribute` | Nothing. A transaction shows its records' attributes |
| `transfer_attribute_override`, `trade_attribute_override` | `decision_attribute` |
| `transfer_attribute_removal`, `trade_attribute_removal` | `decision_attribute_removed` |
| `account_attribute`, `person_attribute` | The same names, but only for what a person typed |
| `transfer_attribute_audit`, `trade_attribute_audit` | `transaction_version` |
| `account_attribute_audit`, `person_attribute_audit` | [`account_history`, `person_history`](accounts.md#tables) |
| `group_key`, which ties a sort code to its account number | Nothing. The two are one identifier, of the type `Bank account` |
| `account_attribute_api_owner` | Nothing. An identifier comes from a record, and goes with it |

## Attributes the app acts on

### On transactions

| `main` | v2 |
|---|---|
| `excluded` | `void_record`, `decision_void`, or [not needed](transactions.md#exclusion-reasons) |
| `unidentified-counterparty` | A claim with no account |
| `timestamp-approximate` | `record_date_only` |
| `manual-entry` | `record_gap` |
| `curve-funding-card`, `wise-card-last4`, `barclaycard-card-number` | `account_description_identifier` |
| `payslip`, `p60` | The subject of a figure or a stated total |
| `payslip-line`, `p60-line` | `record_line_figure`, `record_sub_line_figure`, or the figure of a stated total |
| `payslip-period` | The period of the payslip's stated totals. The wording, `Month 8`, is an attribute |
| `p60-tax-code`, `p60-ni-letter`, `p60-ni-bands` | Attributes. A form filled in from an earlier P60 copies all of them, without knowing what they are |
| Any attribute a strategy marks as a unique identifier | `record_transaction_identifier`, with a `transaction_identifier_type` |

### On accounts and people

None of those that `main` writes by itself is a plain detail:

| `main` | v2 |
|---|---|
| `account-sort-code`, `account-account-number`, `account-external-id`, `exchange-account-external-id`, `blockchain-wallet-address`, `card-last4` | Identifiers of an account, each with an `account_identifier_type` |
| `counterparty-name-key` | A name of an account |
| The external ids of people | Identifiers of a person |
| `fee-account-for`, `location` | [`account_fee_account`, `account_location`](accounts.md#tables) |
| `reconciliation-source`, `reconciliation-auto-link-declined` | [`source_book`, `decision_book_account_none`](reconciliation.md#tables) |
| The built-in counterparty type | A name of an account |

## Strategies

| `main` | v2 |
|---|---|
| `RuleAction.Attribute` | The record's attributes |
| The same, with `uniqueIdentifier` | The record's identifiers |
| `ownedAttributeValues`: which attributes a re-import may remove | Nothing. Reading a source again replaces what its records say, and never touches a decision |

## Feature by feature

### Details of a transaction: settled

- **`main`:** lists every attribute, including ids and the app's own markers.
- **v2:** lists attributes, and the identifiers separately. Each can say which record it came from.
- **Changes:** names lose the source's prefix. `wise-category` and `curve-category` are both `Category`, and
  `santander-transaction-type` is `Transaction type`.

### Editing an attribute: settled

- **`main`:** an override for that transaction, which a re-import keeps.
- **v2:** a decision about one of its records, which can be undone.
- **Changes:** marking a transaction as excluded is no longer an attribute edit. It is `decision_void`.

### Trades: settled

- **`main`:** trades have attribute tables of their own, with fewer abilities than those of transfers.
- **v2:** a trade is a transaction like any other.
- **Changes:** when the rows of a trade each have a remark, one of them is the attribute. The others are in the source rows.

### Payslips and P60s: settled

- **`main`:** the Payslips and P60 tabs are built from attributes, read by name.
- **v2:** they are built from stated totals and figures.

### History: settled

- **`main`:** every attribute has its own rows in an audit table, written by triggers. They outnumber the attributes
  themselves.
- **v2:** one earlier version of a transaction for each change that altered it. Accounts and people have
  [a history](accounts.md#feature-by-feature) of single facts, where an edited attribute is two rows.

## What gets harder

- **Reading a transaction's attributes** means going from its legs to their records, and then to its decisions. A search by
  attribute goes the other way. Both have indexes, but they should be measured on a large database.
- **The rule needs defending.** The quickest way to add a feature will always be to give an attribute a special meaning.

## Worklist

- [ ] Review the [attributes](../../design/database/attributes.md) design
- [ ] Choose a name for each attribute that the built-in strategies write, and drop those nobody would read
- [ ] Measure searching by attribute on a large database
- [ ] Check the payslip figures against real year-to-date totals
