# Transactions, legs and sub-legs

Status: **for review**. Part of the [database design](README.md). Where a transaction's values come from is in
[sources and records](records.md).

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

The matcher can produce a movement from an account or asset name before it has a ledger ID for that name. A leg stores
the movement's text so it can be rebuilt and queried without creating a ledger entity merely to satisfy a foreign key.
When the matcher supplies IDs, the writer stores them in `leg_account` and `leg_asset`. Reads use those links to identify
resolved movements and fall back to the stored text for unresolved ones, including Unidentified.

The foreign keys protect resolved links. SQLite also allows an unlinked name and does not check that stored text agrees
with a linked entity's current name. Account queries use separate paths for linked and unlinked legs. Asset filters that
combine the ID and text into one key cannot use an index on either column to look up that key.

```mermaid
erDiagram
    ledger_transaction ||--|{ leg : "has 2 or more"
    ledger_transaction ||--o| void_transaction : "did not happen"
    leg ||--o{ sub_leg : "is explained by"
    leg ||--o| leg_account : "has an account link"
    leg ||--o| leg_asset : "has an asset link"
    account ||--o{ leg_account : "identifies"
    asset ||--o{ leg_asset : "identifies"

    ledger_transaction {
        INTEGER id PK
        TEXT event_date
        INTEGER timestamp
        INTEGER date_only
        TEXT description
    }
    leg {
        INTEGER id PK
        INTEGER transaction_id FK
        TEXT account
        TEXT asset
        TEXT amount "signed"
        TEXT event_date
        INTEGER timestamp
        INTEGER date_only
    }
    leg_account {
        INTEGER leg_id PK, FK
        INTEGER account_id FK
    }
    leg_asset {
        INTEGER leg_id PK, FK
        INTEGER asset_id FK
    }
    sub_leg {
        INTEGER id PK
        INTEGER leg_id FK
        INTEGER position
        TEXT description
        TEXT amount "signed, in the leg's asset"
    }
    void_transaction {
        INTEGER transaction_id PK
        TEXT reason
    }
```

```sql
-- One event. (TRANSACTION is an SQL keyword, hence the prefix.) Its date is that of its earliest leg.
CREATE TABLE ledger_transaction (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    event_date TEXT NOT NULL,
    timestamp INTEGER NOT NULL,
    date_only INTEGER NOT NULL CHECK (date_only IN (0, 1)),
    description TEXT NOT NULL
);

CREATE TABLE leg (
    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
    transaction_id INTEGER NOT NULL REFERENCES ledger_transaction(id) ON DELETE CASCADE,
    account TEXT NOT NULL,
    asset TEXT NOT NULL,
    amount TEXT NOT NULL,
    -- What the account's own statement says, else the transaction's.
    event_date TEXT NOT NULL,
    timestamp INTEGER NOT NULL,
    date_only INTEGER NOT NULL CHECK (date_only IN (0, 1))
);
CREATE INDEX idx_leg_transaction ON leg(transaction_id);
CREATE INDEX idx_leg_account ON leg(account, asset);

CREATE TABLE leg_account (
    leg_id INTEGER PRIMARY KEY NOT NULL REFERENCES leg(id) ON DELETE CASCADE,
    account_id INTEGER NOT NULL REFERENCES account(id) ON DELETE RESTRICT
);
CREATE INDEX idx_leg_account_entity ON leg_account(account_id);

CREATE TABLE leg_asset (
    leg_id INTEGER PRIMARY KEY NOT NULL REFERENCES leg(id) ON DELETE CASCADE,
    asset_id INTEGER NOT NULL REFERENCES asset(id) ON DELETE RESTRICT
);
CREATE INDEX idx_leg_asset ON leg_asset(asset_id);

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

-- A leg no record supports, such as a fee nobody states, and how it was worked out: "worked out: 1 was sent, and 0.9995
-- arrived".
CREATE TABLE leg_worked_out (
    leg_id INTEGER PRIMARY KEY NOT NULL,
    explanation TEXT NOT NULL CHECK (length(trim(explanation)) > 0),
    FOREIGN KEY (leg_id) REFERENCES leg(id) ON DELETE CASCADE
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
declares "BTC for ETH", GBP has to add up to zero and the mistake is refused. The records
[keep the declaration](records.md#schema), as transactions are built from them again. A transaction doesn't, because once
checked it is exactly what its legs leave over.

## What counts as one leg

**A transaction has one leg per account and asset, unless the account's own statement prints several lines for it.** Then
it has one leg per line.

A shop, HMRC or a fee account has no statement here, so it always gets one leg. What that leg was made of is for its
sub-legs to say. Where there is a statement, its lines and the account's legs match one to one, so the running balance can
be compared with the statement line by line.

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

| One transaction | Separate transactions |
|---|---|
| A payment and its fee | A purchase and its later refund |
| A trade and its fee, in any asset | Two trades that fill one [order](orders.md) |
| A staking reward, and the gas paid to claim it | |
| A card payment passing through Curve and PayPal | A PayPal top-up, and a purchase made days later |
| A payslip: pay, tax, pension, net pay | A payslip and the year's P60 |

### Refunds

A refund is an event of its own, weeks after the purchase. One link says which purchase it is for, so that
[Spending](../ui/spending.md) can take it off what was spent.

```sql
-- The source says that this event refunds another, which it names by one of that one's identifiers.
CREATE TABLE record_refund (
    record_id INTEGER NOT NULL,
    type_id INTEGER NOT NULL,
    value TEXT NOT NULL CHECK (length(trim(value)) > 0),
    PRIMARY KEY (record_id, type_id, value),
    FOREIGN KEY (record_id) REFERENCES transaction_record(id) ON DELETE CASCADE,
    FOREIGN KEY (type_id) REFERENCES transaction_identifier_type(id) ON DELETE RESTRICT
) WITHOUT ROWID;

CREATE INDEX idx_record_refund_value ON record_refund(type_id, value);

-- The event of the decision's record refunds (1), or doesn't refund (0), the event of this one.
CREATE TABLE decision_refund (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    purchase_record_id INTEGER NOT NULL,
    refund INTEGER NOT NULL CHECK (refund IN (0, 1)),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (purchase_record_id) REFERENCES transaction_record(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_refund_purchase ON decision_refund(purchase_record_id);
```

- **A source says it, or a person does,** and the person has the last word.
- **It links records, not transactions,** as every [decision](history.md#decisions) does. Which transactions those are follows
  from the records.
- **It changes no balance.** Both events happened, and both count.
- **A purchase can have several refunds,** and a refund can be for part of it.
- **If the purchase isn't here yet,** the link waits, and works as soon as its file is added.

It is the only kind of link between transactions, because it is the only one that something uses.

## Leg or sub-leg?

**Legs say where the money went. Sub-legs say what it was for.** One amount is often split both ways: a payslip divides the
same pay between accounts (HMRC, pension, bank) and between reasons (basic pay, overtime).

To place any figure on a document, ask in order:

1. **Does it change an account's balance?** Then it is a leg, or part of one.
2. **Otherwise, which leg does it help add up to?** It is a sub-leg of that one. Overtime explains what the employer paid.
   Income tax explains what HMRC received. With a £1 card fee, the bank's leg is −51 and the shop's is +50, so a £50 receipt
   explains the shop's leg.
3. **If two legs fit, which account issued the document?** It is a sub-leg of that one. Without the fee, a £50 receipt fits
   both Bank −50 and Tesco +50. Tesco issued it.

```mermaid
flowchart TD
    Q1{"Does it change an<br/>account's balance?"}
    Q1 -- yes --> Q2{"Does that account's statement<br/>print it on its own line?"}
    Q2 -- yes --> A["A leg of its own"]
    Q2 -- "no, or no statement" --> B["Part of the account's one leg,<br/>and a sub-leg if worth naming"]
    Q1 -- no --> Q3{"Which leg does it<br/>help add up to?"}
    Q3 -- one --> C["A sub-leg of that leg"]
    Q3 -- "two fit" --> E["A sub-leg of the leg of<br/>whoever issued the document"]
```

- To follow something separately, give it an account. If National Insurance should have its own balance, it needs its own
  account, and then it is a leg.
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

Basic pay £2,700 and overtime £400, of which £100 is sacrificed into a pension. The employer also pays £250 of its own
National Insurance and £60 into the pension. The payslip prints gross pay of £3,000 and net pay of £2,400.

| Leg | Account | Amount | Sub-legs |
|---|---|---|---|
| 1 | Employer | −3,410 | Basic pay −2,700, Overtime −400, Employer NI −250, Employer pension −60 |
| 2 | HMRC | +850 | Income tax +420, Employee NI +180, Employer NI +250 |
| 3 | Pension | +160 | Salary sacrifice +100, Employer pension +60 |
| 4 | Bank | +2,400 | |

```mermaid
flowchart LR
    E["<b>Employer</b><br/>−3,410"]
    P["<b>Payday</b><br/>adds up to 0"]
    H["<b>HMRC</b><br/>+850"]
    N["<b>Pension</b><br/>+160"]
    B["<b>Bank</b><br/>+2,400"]
    E --> P
    P --> H
    P --> N
    P --> B
    S1["Basic pay −2,700<br/>Overtime −400<br/>Employer NI −250<br/>Employer pension −60"] -.-> E
    H -.- S2["Income tax +420<br/>Employee NI +180<br/>Employer NI +250"]
    N -.- S3["Salary sacrifice +100<br/>Employer pension +60"]
```

Solid lines join legs. Dotted lines join sub-legs to the leg they explain.

- **Gross pay is not a leg**, because no account changes by £3,000. It is a subtotal: basic pay and overtime, less the
  sacrifice. The printed figure is kept only to check against.
- **Salary sacrifice needs no negative line.** It is part of the pay, and the pension's leg says where it went.
- **The payslip needs no account of its own.** The transaction is what holds it together.
- **A payslip that doesn't add up is refused.** It prints its own totals, so its importer can tell a misread figure from a
  real one.

## Reading balances

Every leg that counts, for balances and running balances:

```sql
SELECT leg.id, leg.account, leg.asset, leg_account.account_id, leg_asset.asset_id,
       leg.amount, leg.event_date, leg.timestamp
FROM leg
LEFT JOIN leg_account ON leg_account.leg_id = leg.id
LEFT JOIN leg_asset ON leg_asset.leg_id = leg.id
WHERE NOT EXISTS (
    SELECT 1 FROM void_transaction WHERE void_transaction.transaction_id = leg.transaction_id
)
ORDER BY leg.event_date, leg.timestamp, leg.transaction_id, leg.id;
```

The amounts are added up in Kotlin, as SQLite cannot add decimal strings exactly.

### Two dates for one payment

A card bill leaves the bank on 5 January, and the card's statement says it arrived on 2 January. Both are right about their
own account, so each leg keeps its own statement's date:

- **An account's running balance** uses its legs' dates, so it agrees with that account's statement line by line.
- **A person's date** is about one record. It dates the amounts that this record knows about, and no others. A date on the
  record that is the account's own statement wins over one on a record that only names the account, so each side of a
  payment can be given its own.
- **A list of one account** places each transaction by the earliest of that account's amounts in it.
- **Total worth over time** uses the transaction's date for every leg, which is the earliest of them. Otherwise the total
  would be £640 too high from 2 to 5 January.

So on 3 January the accounts, each shown as its own statement has it, don't add up to the total shown. That is the price of
every account agreeing with its statement.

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

**Links of any kind between any two transactions.** Every wish could be met without a new table. But a link that nothing uses
is a note, and an [attribute](attributes.md) holds that.

**A category on a sub-leg,** so that the wine in a weekly shop counts separately. [Categories](categories.md) belong to whole
payments instead.
