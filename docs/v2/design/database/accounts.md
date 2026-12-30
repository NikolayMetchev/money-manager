# Accounts and people

Status: **for review**. Part of the [database design](README.md).

An **account** is anything that money moves in or out of: a bank account, a card, cash, a shop, a tax office. A pension, a
loan and a mortgage are [accounts too](assets.md#an-asset-or-an-account). A **person** can own accounts.

Both are [entities](entities.md). Their names, identifiers, sources, merging and history are described there. This page is
about what only they have.

There are far more accounts of shops than of our own, and most are used once or twice. So an account has to cost nothing to
create, and the few that matter must be easy to find.

## Schema

Schema definitions are in [decisions/Decisions.sq](../../../../app/db/schema/decisions/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/decisions/Decisions.sq),
[decisions/Entities.sq](../../../../app/db/schema/decisions/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/decisions/Entities.sq),
[entities/Entities.sq](../../../../app/db/schema/entities/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/entities/Entities.sq),
[entities/Settings.sq](../../../../app/db/schema/entities/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/entities/Settings.sq),
[records/Entities.sq](../../../../app/db/schema/records/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/records/Entities.sq),
[records/Ledger.sq](../../../../app/db/schema/records/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/records/Ledger.sq),
[sources/Entities.sq](../../../../app/db/schema/sources/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/sources/Entities.sq).

```mermaid
erDiagram
    entity ||--o| account : "is"
    entity ||--o| person : "is"
    account ||--o| account_fee_account : "has its fees in"
    account ||--o| account_location : "is in"
    person ||--o| person_favourite : "is a favourite"
    entity_record_fact ||--o| account_record_owner : "says who owns it"
    account_record_owner }o--|| entity_record : "a person record"
    entity_record_fact ||--o| account_record_through : "says how others write it"
    record_line ||--o{ record_line_through : "passes through"
    record_line_through }o--|| account : ""
    decision ||--o| decision_account_not_owner : "refuses an owner"
    decision_account_not_owner }o--|| account : ""
    decision_account_not_owner }o--|| person : ""
    decision ||--o| decision_account_not_through : "refuses a way through"
    decision_account_not_through }o--|| account : ""
```

## Owners

An account can have several owners, or none. A source can name them: the top of a statement says whose it is, and a payment to
a friend says who they are. A shop has no owner.

**A favourite is a person whose accounts matter most.** Screens that filter by owner start with the accounts of the
favourites, and the filter can be cleared or changed as usual. An account shows if any of its owners is a favourite.

**An account with a statement should have an owner,** or that filter would hide it. If the source doesn't say, the app asks
when the file is added. It lists those still without one, and any filtered screen says how many there are.

## People's names

A person has one name, as it is written. It isn't split into first and last: nothing needs the parts, and splitting goes wrong
for many names.

## Fees

A source says that it charged a fee, not who received it. The fee goes to the fee account of the account that was charged. If
there is none yet, the app makes one, called after it: `Binance Fees`. A person can choose another, and several accounts can
share one. Choosing confirms both accounts, so neither goes by itself. Cleared, the next fee opens a new one.

- **An account has at most one.** It is found by that link, never by its name. An account that a file calls `Binance Fees` is
  another account.
- **The link is what makes it a fee account.** Any leg on one is a fee, whether a source stated it, the app worked it out, or a
  person answered with it.
- **Its name follows its account's** as long as no source or person has given it one. If Binance is renamed to Binance UK,
  its fees go to `Binance UK Fees`, which is the same account. Once a person renames or edits it, it keeps its name.
- **After a merge, fees go to the fee account of the one that stays.** If that has none, to the other's, which is then called
  after the one that stays. Neither link changes, so undoing the merge puts both back. Until then lists leave out a fee account that
  the merge left unused.
- **It goes by itself** once no fee needs it and no person has touched it, like any account that nothing describes, unless its
  account is part of a merge. A fee that isn't counted, as its event is set aside, opens none.
- **Opening one, and its going, are in the history of the account that was charged.**

## Accounts that money passes through

PayPal and Curve pass money on. A card's statement then names both them and the shop: `PAYPAL *UBER`. How it writes this is
the same for every card, so it is stored once, as a pattern that belongs to PayPal's account:

| Account | Pattern | Takes `PAYPAL *UBER` to mean |
|---|---|---|
| PayPal | `PAYPAL \*(.+)` | Through PayPal, to `UBER` |

- **It is a fact with a source, like a name.** Whoever adds a PayPal file gets it from PayPal's strategy. Without one, a
  person can type it.
- **It isn't a [pattern for a name](entities.md#names).** That one says who is meant. This one says who is meant *and* who is
  next.
- **A claim then knows the way the money went,** even if PayPal's own file is never added. How that is used is in [recognising
  accounts](../import-engine/accounts.md#accounts-that-money-passes-through).

## Alternatives rejected

**Owners with a share,** such as half each. Totals for one person would be more exact. But a bank doesn't know of shares, and
neither does a payment. An owner is an owner, and the whole balance counts for each. A share could be added to an owner later.

**Legs for an account that money only passed through,** even without a file of its own. It would show every payment that used
PayPal in PayPal's account. But they would be two made-up legs each time, which add up to nothing. Those payments can be
found without them.

**A separate table for shops and other payees.** The list of accounts would be short without a filter. But the same thing can
be both, such as a friend who later adds their own statement, and a leg would have to point at one of two tables.

**Finding a person's own accounts by their statements.** It would need no owner. But people also import statements for others,
and cash has no statement.
