# Differences from `main`: accounts and people

Status: **for review**. Part of the [database differences](README.md). The design is in
[entities](../../design/database/entities.md), for what accounts and people share with assets, and in [accounts and
people](../../design/database/accounts.md).

## Tables

| `main` | v2 |
|---|---|
| `account.name`, which no two accounts may share | `entity.name`, which they may |
| `account.opening_date` | Nothing. The app shows the first payment's date |
| `account.category_id` | Nothing. A category [belongs to a payment](../../design/database/categories.md) |
| `account.revision_id`, and that of every other table here | Nothing. A `change` dates every edit |
| `account_mapping` | A typed `entity_record_name` for exact names, `decision_entity_pattern` for the rest |
| `account_attribute`: sort code, account number, external ids, `card-last4`, wallet addresses | `entity_record_identifier` |
| `account_attribute`: `counterparty-name-key`, the built-in counterparty type | `entity_record_name` |
| `account_attribute`: `fee-account-for`, `location` | `account_fee_account`, `account_location` |
| `account_attribute_api_owner` | `entity_record`, which says the source of every name and identifier |
| `person.first_name`, `middle_name`, `last_name` | `entity.name` |
| `person_alias` | `entity_record_name` |
| `person_attribute`: external ids | `entity_record_identifier` |
| `person_account_ownership` | `account_record_owner` |
| `account_merge` and the seven `account_merge_…` tables, `person_merge` and the three `person_merge_…` tables | `decision_entity_merge`, one row for each merge |
| `account_audit`, `person_audit`, the audits of their attributes and of ownership, and their triggers | `entity_history` |
| `entity_source`, for accounts and people | `entity_record`, with a cell or a JSON path for each fact |
| `pass_through_account` | `account_record_through`, a [fact of the account](../import-engine/strategies.md#paypal-and-curve-on-other-cards-statements-settled) |
| Nothing | `entity_history_source` |
| Nothing | `person_favourite` |

## Feature by feature

### Audit of accounts and people: settled

- **`main`:** a table and triggers for each kind of row, each with its own revisions. What caused a change is kept elsewhere,
  in `entity_source`.
- **v2:** one list for each account and each person, with the sources of each fact.
- **Changes:** a merge appears in the history of both accounts. On `main` it has to be pieced together.
- **Changes:** every old value can be searched for.

### Where a name or a number comes from: settled

- **`main`:** an account has the source that created it, and one for each edit. A single sort code doesn't.
- **v2:** each name, identifier and owner leads to every source that gives it, and to the exact cell or JSON path. Typed ones
  lead to a source of kind `PERSON`.
- **Changes:** accounts that an API lists need no tables or pipeline of their own.

### Merging accounts and people: settled

- **`main`:** rewrites every reference and remembers each one, so that it can be undone. Undoing reads the audit trail to
  bring back what was deleted.
- **v2:** a redirect, as proposed in [#1791](https://github.com/NikolayMetchev/money-manager/issues/1791).
- **Changes:** fee accounts need nothing special. Fees are worked out again, and go to the fee account of the one that stays.
- **Changes:** a merge is a decision, so undoing it is like undoing any other.
- **Stays:** two accounts that paid each other can't be merged.

### Account mappings: settled

- **`main`:** patterns for one strategy or for all, applied by the CSV importer.
- **v2:** names and patterns of an account, for every source.
- **Changes:** a mapping for one strategy becomes a name at [one
  institution](../../design/import-engine/accounts.md#one-name-at-two-institutions), so it covers the bank's CSV and its PDF
  alike.
- **Changes:** a person can say that a name does *not* mean an account.

### Owners: settled

- **`main`:** typed by a person, or created for payees that are people.
- **v2:** the same, and a statement can also name its holder.
- **Changes:** the favourite owners' accounts are what the filtered screens start with.

### Accounts with the same name: settled

- **`main`:** refuses a second one, so importers have to vary the name.
- **v2:** allows it. Screens, `mm` and the JSON output must show what tells them apart, and a name given on the command line
  can mean several.

### Opening date: settled

- **`main`:** every account must have one. An importer can't know it, so for most accounts it is later than their first
  payment.
- **v2:** goes. Someone who wants to keep the real date can add it as an attribute.

### Screens that filter by owner: settled in outline

- **v2:** [one filter for the whole app](../../design/ui/README.md#finding-things), which starts with the favourites. Search
  ignores it.

## What gets harder

- **The shared tables have general names.** A query for accounts has to say `kind = 'ACCOUNT'`, or join `account`. Without
  that it also finds people and assets.
- **An account has no facts of its own,** so removing a file can take a name or an identifier away from an account, and
  lines of other files may then be recognised differently. That is right, but it has to be shown in the import's report.
- **Following merges** is easy to forget. Only recognising accounts does it, and everything after that sees the final account.
- **Strategies must report places.** The rules that work out a name or a number have to pass on which columns or paths they
  read.

## Worklist

- [ ] Review the [entities](../../design/database/entities.md) and [accounts and people](../../design/database/accounts.md)
      designs
- [ ] Check which built-in strategies can read a statement's holder
- [ ] A test that replays the history after every kind of edit and import
