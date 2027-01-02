# Exchange orders

Status: **for review**. Part of the [database design](README.md).

An **order** tells an exchange what to buy or sell, and at which price. It moves no money. The trades that fill it do, and
there can be none, one or many.

So an order isn't a transaction, and has no legs. It is something that a source reports, with records of its own.

```mermaid
flowchart LR
    O["<b>Order 8841</b><br/>Buy 3 ETH, at most 2,000 GBP each"]
    R1["<b>Download of 3 May</b><br/>Open"] --> O
    R2["<b>Download of 5 May</b><br/>Filled"] --> O
    O --- T1["<b>Trade</b><br/>1 ETH for 1,990 GBP"]
    O --- T2["<b>Trade</b><br/>2 ETH for 4,000 GBP"]
```

## Schema

Schema definitions are in [base/Ledger.sq](../../../../app/db/schema/base/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/base/Ledger.sq),
[entities/Attributes.sq](../../../../app/db/schema/entities/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/entities/Attributes.sq),
[entities/Categories.sq](../../../../app/db/schema/entities/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/entities/Categories.sq),
[files/Ledger.sq](../../../../app/db/schema/files/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/files/Ledger.sq),
[records/Ledger.sq](../../../../app/db/schema/records/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/records/Ledger.sq),
[sources/Downloads.sq](../../../../app/db/schema/sources/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/sources/Downloads.sq),
[sources/Entities.sq](../../../../app/db/schema/sources/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/sources/Entities.sq),
[sources/Orders.sq](../../../../app/db/schema/sources/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/sources/Orders.sq).

## How it works

- **An order is its number.** Whatever mentions the number is about that order, so there is nothing to match. An order that
  only its trades mention exists too, with no record of its own.
- **An order's number is not an [identifier](records.md#identifiers) of a trade.** If it were, three trades that fill one
  order would be taken for one event.
- **The newest record says what it is like now,** as [for a transaction](records.md#when-records-disagree). The limit is that
  of the newest record which gives one: an export that leaves it out says nothing against it.
- **What it was before is in its older records.** "Open" on 3 May and "Filled" on 5 May are two downloads, both kept, each
  leading to its place in the response. That is its history, so it needs no versions.
- **How much was filled, and at what price on average, is worked out** from its trades. If the exchange states it, that is an
  attribute.
- **It goes when nothing mentions it any more.**
- **Nobody decides anything about an order.** If a person disagrees with a trade, that is a decision about the trade.

## Rules

| # | Rule | Enforced by |
|---|---|---|
| 1 | An order never changes a balance. | Schema: it has no legs |
| 2 | An order's account and assets are recognised like those of a line. | Writer |
| 3 | An order with no record and no trade is deleted. | Writer |

## Alternatives rejected

**An order as a transaction without legs.** It would appear in lists and searches for free. But a transaction means that
something moved, and every balance, total and check would have to leave these out.

**Only the number, as an attribute of each trade.** It is much less to build, and finds the trades of one order. But orders
that were never filled would be lost, and so would the price that was asked for.
