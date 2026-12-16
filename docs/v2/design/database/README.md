# Database design: transactions, legs and sub-legs

Status: **for review**. This page covers only how a transaction is stored. Where its values come from (imports, matching,
hand edits) and its history are separate designs, still to be written.

## The model

- A **transaction** is one event: a payment, a trade, a payday.
- A **leg** is one account's balance changing in one asset because of that event. A transaction has two or more legs.
- A **sub-leg** explains part of a leg: an item on a receipt, an earning on a payslip. It never changes a balance.

```mermaid
flowchart LR
    T["<b>Transaction</b><br/>Weekly shop"]
    T --> L1["<b>Leg</b><br/>Bank: −50.00 GBP"]
    T --> L2["<b>Leg</b><br/>Tesco: +50.00 GBP"]
    L2 --> S1["<b>Sub-leg</b><br/>Groceries: 32.00"]
    L2 --> S2["<b>Sub-leg</b><br/>Wine: 20.00"]
    L2 --> S3["<b>Sub-leg</b><br/>Multibuy saving: −2.00"]
```

Three sentences carry the whole design:

1. **Balances are the sum of legs.** No other table counts, and no leg has to be filtered out because it is a detail of
   another one.
2. **Legs balance.** Money that leaves one account arrives in another, inside the same transaction.
3. **Sub-legs explain.** They have no account and no asset of their own, so they cannot be counted by mistake.

## Schema

```mermaid
erDiagram
    ledger_transaction ||--|{ leg : "has 2 or more"
    ledger_transaction ||--o| void_transaction : "did not happen"
    leg ||--o{ sub_leg : "is explained by"
    leg ||--o| leg_description : "has its own wording"
    account ||--o{ leg : "changes by"
    asset ||--o{ leg : "is measured in"

    ledger_transaction {
        INTEGER id PK
        INTEGER timestamp
        TEXT description
    }
    leg {
        INTEGER id PK
        INTEGER transaction_id FK
        INTEGER position
        INTEGER account_id FK
        INTEGER asset_id FK
        TEXT amount "signed"
    }
    sub_leg {
        INTEGER id PK
        INTEGER leg_id FK
        INTEGER position
        TEXT description
        TEXT amount "signed, in the leg's asset"
    }
    leg_description {
        INTEGER leg_id PK
        TEXT description
    }
    void_transaction {
        INTEGER transaction_id PK
        TEXT reason
    }
```

```sql
-- One event. (TRANSACTION is an SQL keyword, hence the prefix.)
CREATE TABLE ledger_transaction (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    timestamp INTEGER NOT NULL,
    description TEXT NOT NULL
);

-- One account's balance changing in one asset. amount is a signed decimal string in the asset's smallest unit:
-- positive into the account, negative out of it. position orders the legs for display.
CREATE TABLE leg (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    transaction_id INTEGER NOT NULL,
    position INTEGER NOT NULL,
    account_id INTEGER NOT NULL,
    asset_id INTEGER NOT NULL,
    amount TEXT NOT NULL
        CHECK ((amount GLOB '[0-9]*' OR amount GLOB '-[1-9]*') AND substr(amount, 2) NOT GLOB '*[^0-9]*'),
    FOREIGN KEY (transaction_id) REFERENCES ledger_transaction(id) ON DELETE CASCADE,
    -- RESTRICT: deleting an account must never remove one side of a transaction.
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE RESTRICT,
    FOREIGN KEY (asset_id) REFERENCES asset(id) ON DELETE RESTRICT,
    UNIQUE (transaction_id, position)
);

CREATE INDEX idx_leg_account ON leg(account_id, asset_id);

-- A leg's own wording, where it differs from the transaction's ("Income tax" on a payslip).
CREATE TABLE leg_description (
    leg_id INTEGER PRIMARY KEY NOT NULL,
    description TEXT NOT NULL CHECK (length(trim(description)) > 0),
    FOREIGN KEY (leg_id) REFERENCES leg(id) ON DELETE CASCADE
);

-- Part of a leg, explained. amount has the leg's asset and the leg's sign convention. There is deliberately no account
-- or asset column: a sub-leg is not a movement.
CREATE TABLE sub_leg (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    leg_id INTEGER NOT NULL,
    position INTEGER NOT NULL,
    description TEXT NOT NULL CHECK (length(trim(description)) > 0),
    amount TEXT NOT NULL
        CHECK ((amount GLOB '[0-9]*' OR amount GLOB '-[1-9]*') AND substr(amount, 2) NOT GLOB '*[^0-9]*'),
    FOREIGN KEY (leg_id) REFERENCES leg(id) ON DELETE CASCADE,
    UNIQUE (leg_id, position)
);

-- A transaction that is recorded but did not happen (a declined payment). It is shown and never counted.
CREATE TABLE void_transaction (
    transaction_id INTEGER PRIMARY KEY NOT NULL,
    reason TEXT NOT NULL CHECK (length(trim(reason)) > 0),
    FOREIGN KEY (transaction_id) REFERENCES ledger_transaction(id) ON DELETE CASCADE
);
```

No column is nullable: a fact that only some rows have is its own table.

## Rules

| # | Rule | Enforced by |
|---|---|---|
| 1 | A transaction has at least two legs, on at least two different (account, asset) pairs. | Writer |
| 2 | In every asset, the legs add up to zero, unless the transaction exchanges that asset. | Writer |
| 3 | An exchange gives at least one asset and receives at least one. The writer is told what is exchanged, and refuses the transaction if the legs say otherwise. | Writer |
| 4 | A sub-leg is never counted. | Schema: it has no account |
| 5 | A transaction is void as a whole, never one leg at a time. | Schema: keyed by transaction |
| 6 | Legs are written and replaced as a set, in one database transaction. | Writer |

SQLite cannot check rules 1 to 3. Amounts are decimal strings too large for its integers, and it has no constraint that
waits for the last leg to be inserted. They belong to the one component that writes transactions, and to an integrity
check that tests and database maintenance run over every row.

**Why rule 3 needs the exchange to be declared.** In a trade, two assets legitimately don't add up to zero. Suppose a
trade also charges a £5 fee and the importer forgets the fee account's leg:

| Account | Asset | Amount |
|---|---|---|
| Binance | BTC | −1 |
| Binance | ETH | +15 |
| Binance | GBP | −5 |

Looking at the legs alone, this could be an exchange of BTC *and* GBP for ETH, so the mistake passes. If the importer
declares "BTC for ETH", GBP has to add up to zero and the mistake is refused. The declaration isn't stored, because once
checked it is exactly what the legs leave over.

## What counts as one leg

**A leg is one line on its own account's statement.** Where an account has no statement (a shop, a fee account), it gets
one leg for each separate thing it was paid for.

This decides the cases that would otherwise be a matter of taste. It also means a statement line and a leg match one to
one, so an account's running balance can be compared with its statement line by line.

A £100 payment with a £1 fee, where the bank prints **one** line of £101:

| Leg | Account | Amount |
|---|---|---|
| 1 | Bank | −101.00 |
| 2 | Payee | +100.00 |
| 3 | Bank Fees | +1.00 |

The same payment where the bank prints **two** lines:

| Leg | Account | Amount |
|---|---|---|
| 1 | Bank | −100.00 |
| 2 | Bank *(Transfer fee)* | −1.00 |
| 3 | Payee | +100.00 |
| 4 | Bank Fees | +1.00 |

A fee needs no marker of its own: it is the leg on a fee account.

## What counts as one transaction

**Legs belong together when none of them would have happened without the others.**

| One transaction | Separate transactions, linked |
|---|---|
| A payment and its fee | A purchase and its later refund |
| A trade and its fee, in any asset | An exchange order and each of its fills |
| A card payment passing through Curve and PayPal | A PayPal top-up, and a purchase made days later |
| A payslip: gross pay, tax, pension, net pay | A payslip and the year's P60 |

## Leg or sub-leg?

**If it changes the balance of an account we track, it is a leg. If it only says what a leg was for, it is a sub-leg.**

- Sub-legs hang off the leg whose amount they explain, usually the counterparty's. With a £1 card fee, the bank's leg is
  −51 and the shop's is +50; the receipt explains the shop's leg.
- Sub-legs need not add up to their leg. A person may itemise only the wine. What is left over is worked out and shown as
  "not itemised", never stored.
- There is one level. A sub-leg has no sub-legs, because no document we read needs it. If one does, `sub_leg` can gain a
  parent table without touching legs or balances.

## Worked examples

### A trade, with the fee in a third asset

Buy 15 ETH for 1 BTC, with a 0.02 BNB fee.

| Leg | Account | Asset | Amount |
|---|---|---|---|
| 1 | Binance | BTC | −1 |
| 2 | Binance | ETH | +15 |
| 3 | Binance | BNB | −0.02 |
| 4 | Binance Fees | BNB | +0.02 |

BNB adds up to zero. BTC and ETH are what is left over, so this is an exchange at 15 ETH per BTC. If the fee were 0.001
BTC, leg 1 would be −1.001 BTC and the fee account's +0.001 BTC: what is left over is still 1 BTC for 15 ETH, so the rate
never includes the fee.

A card payment abroad is the same shape with two legs: Card −80 GBP, Merchant +100 USD. So is sweeping many small coins
into one, with a leg for each coin.

### A payment through other accounts

An Uber ride paid by Curve. Uber took £21.58 and then £0.27 more, so the card's statement has two lines and Uber's has one.

```mermaid
flowchart LR
    Card["<b>Card</b><br/>−21.58<br/>−0.27"]
    Curve["<b>Curve</b><br/>+21.58<br/>+0.27<br/>−21.85"]
    Uber["<b>Uber</b><br/>+21.85"]
    Card --> Curve --> Uber
```

One transaction with six legs. Curve's legs add up to zero, so it ends where it started, and the spending is counted once.

### A payslip

Basic pay £2,700, overtime £400, and £100 of salary sacrificed into a pension.

| Leg | Account | Wording | Amount |
|---|---|---|---|
| 1 | Employer | Gross pay | −3,000 |
| 2 | Employer | Pension contribution | −100 |
| 3 | Pension | | +100 |
| 4 | HMRC | Income tax | +420 |
| 5 | HMRC | National Insurance | +180 |
| 6 | Bank | Net pay | +2,400 |

Leg 1 has three sub-legs: Basic pay −2,700, Overtime −400, Salary sacrifice +100. They add up to −3,000, so the payslip
is fully explained. The payslip needs no account of its own: the transaction itself is what holds it together.

```mermaid
flowchart LR
    E1["<b>Employer</b><br/>Gross pay −3,000"]
    E2["<b>Employer</b><br/>Pension −100"]
    P["<b>Payday</b><br/>adds up to 0"]
    E1 --> P
    E2 --> P
    P --> H1["<b>HMRC</b><br/>Income tax +420"]
    P --> H2["<b>HMRC</b><br/>NI +180"]
    P --> N["<b>Pension</b><br/>+100"]
    P --> B["<b>Bank</b><br/>Net pay +2,400"]
    S1["Basic pay −2,700"] -.-> E1
    S2["Overtime −400"] -.-> E1
    S3["Salary sacrifice +100"] -.-> E1
```

Solid lines are legs. Dotted lines are sub-legs.

## Reading balances

Every leg that counts, for balances and running balances:

```sql
SELECT leg.id, leg.account_id, leg.asset_id, leg.amount, ledger_transaction.timestamp
FROM leg
JOIN ledger_transaction ON ledger_transaction.id = leg.transaction_id
WHERE NOT EXISTS (
    SELECT 1 FROM void_transaction WHERE void_transaction.transaction_id = leg.transaction_id
)
ORDER BY ledger_transaction.timestamp, ledger_transaction.id, leg.position;
```

The amounts are added up in Kotlin, as SQLite cannot add decimal strings exactly.

## Alternatives rejected

**One wide row: `from_*` and `to_*` columns on the transaction.** It needs no join, and it is enough for transfers and
trades. But every event with a third account then becomes several transactions held together by links, and everything that
reads them has to put the event back together.

**Sub-legs as legs with a `parent_leg_id`.** This is one table instead of two, but every balance query must remember to skip
the children, and one that forgets counts them twice. It also needs a nullable column.

**Count the sub-legs and derive the leg.** Then nothing is skipped, but every breakdown must add up exactly, and itemising
a receipt rewrites the legs that balances depend on. A note about a purchase should not be able to change a balance.

**A trading account, so that trades add up to zero too** (as GnuCash does). Rule 2 would have no exception, and the
declaration of rule 3 would be stored as legs. But each trade gains two legs that can be worked out from the others, on an
account that isn't real and must be hidden from lists and totals. It is the strongest alternative, and worth
reconsidering if profit and loss per asset is ever wanted.

## Decisions needed

1. **Can a leg have its own time?** A transfer can leave one account on Friday and arrive in another on Monday, and the two
   statements disagree on the date. *Recommended: yes*, as a table with a row only where a leg's time differs from its
   transaction's: `leg_time(leg_id, timestamp)`. Balances would then order by the leg's time. The catch is that money in
   transit belongs to no account for those days, so total worth dips and recovers.
2. **Should sub-legs have to add up?** *Recommended: no*, as above.
3. **Is one level of sub-legs enough?** *Recommended: yes*, as above.
4. **Should a sub-leg be able to carry a category?** Categories belong to accounts, so "£20 of the Tesco shop was alcohol"
   can be written down but not reported on. *Recommended: not now*. It can be added later as
   `sub_leg_category(sub_leg_id, category_id)` without changing anything above.
