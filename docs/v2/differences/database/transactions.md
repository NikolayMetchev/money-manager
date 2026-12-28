# Differences from `main`: transactions, legs and sub-legs

Status: **for review**. Part of the [database differences](README.md). The design is
[here](../../design/database/transactions.md).

## The difference in one picture

On `main` a transaction has exactly two ends. Anything with a third is split into several transactions, which are then
linked by relationships, and the parts that would count twice are excluded. A £101 payment that includes a £1 fee:

```mermaid
flowchart LR
    subgraph main["main: 2 transactions and 1 relationship"]
        T1["transfer<br/>Bank → Payee 100"]
        T2["transfer<br/>Bank → Bank Fees 1"]
        T1 -- "relationship: fee" --- T2
    end
    subgraph v2["v2: 1 transaction"]
        X["Bank −101<br/>Payee +100<br/>Bank Fees +1"]
    end
    main ~~~ v2
```

A payslip is the extreme case. On `main` every printed line is its own transfer through a `Payroll: …` account, the
earnings are excluded, and each is linked to the gross pay. In v2 it is one transaction.

## Tables

| `main` | v2 |
|---|---|
| `transfer`, `trade` | `ledger_transaction` + `leg` |
| `excluded` attribute (-1), on either kind | `void_transaction`, for what did not happen. Most uses disappear ([below](#exclusion-reasons)) |
| Breakdown items as excluded transfers | `sub_leg` |
| Relationship types `fee`, `pass-through`, `conversion`, `breakdown` | Gone: they are legs or sub-legs of one transaction |
| `BalanceLegsSelect`: four queries joined by `UNION ALL` | One query over `leg` |
| `account_row_source`: 13 `LEFT JOIN`s, 10 of them to find fee, pass-through and breakdown links | Those 10, and the two that fetch a transfer's or a trade's ends, have nothing left to look up |
| Deleting an account cascades to its transfers and trades | Refused while any leg uses the account |

Observations, overrides and audit tables also come in transfer and trade pairs on `main`. They are covered in
[sources, records and history](records.md).

### Relation to #1788

[#1788](https://github.com/NikolayMetchev/money-manager/issues/1788) recommends one wide row with `from` and `to` columns,
and names a posting table as the alternative, set aside because a fee as a third leg changes what the built-in strategies
import. v2 takes the posting table. #1788 removes the duplicate tables, but fees, conduits, conversions and payslips would
still be several linked transactions. A changed import is acceptable here, within [limits](README.md#what-must-not-change).

## Relationship types

| Type on `main` | v2 |
|---|---|
| `fee` | Legs |
| `pass-through` | Legs |
| `conversion` | Legs |
| `breakdown` | Sub-legs |
| `reconciled` | Some uses go: those where one source splits a movement the other doesn't. The rest [go with matching](../import-engine/README.md#rule-by-rule) |
| `reversal` | [`record_refund` and `decision_refund`](../../design/database/transactions.md#refunds): a refund is a separate event |
| `reconciliation-match` | Goes: [comparison sources](reconciliation.md) are compared, and only what a person settled is stored |

## Exclusion reasons

`main` uses one attribute for two different things: "this did not happen" and "this is a detail of something already
counted". Only the first survives.

| Excluded on `main` | v2 |
|---|---|
| Declined payments, rows deleted at the source, rows ignored in reconciliation, transactions a person excludes | Void |
| Breakdown items | Sub-legs |
| A manual entry already contained in its record's amount | Legs: the record's amount is split |
| Both halves of a reversal a person marked as reversed | Not decided: both did happen, and they cancel out anyway |
| The other source's record of a movement already counted | A [record](../../design/database/records.md) of the same transaction |
| P60 figures, year-to-date figures, gross taxable pay | Not transactions, but [stated totals](../../design/database/reconciliation.md#stated-figures) |

## Feature by feature

"Settled" means the design covers it. "Open" means something must be decided or designed first.

### Fees: settled

- **`main`:** a second transfer, linked by `fee`. An importer working from a source that splits the fee out also passes the
  amount *another* source would show, so that the two can be matched.
- **v2:** a leg on the fee account. The bank's leg is already the amount its statement shows, so that hint isn't needed.
- **Changes:** where the bank prints one line of £101, its account shows one row rather than two.

### Trades and their fees: settled

- **`main`:** a `trade` row, with the fee as a separate transfer.
- **v2:** one transaction. Its rate is what is left over per asset, so it excludes the fee.
- **Changes:** [exchange orders](#exchange-orders-settled) link to transactions rather than to `trade` rows.

### Card payments in another currency: settled

- **`main`:** a trade on the card account (GBP to USD), then a transfer of the USD to the merchant.
- **v2:** one exchange: Card −80 GBP, Merchant +100 USD.
- **Changes:** the card account no longer shows USD arriving and leaving. `ForeignAmount.movedAt`, which dates the two
  halves differently, gives each leg its own date.

### Conversions and dust sweeps: settled

- **`main`:** when a source can't say which coin became which, every row is a transfer through an intermediate account,
  linked in pairs by `conversion`.
- **v2:** one exchange with a leg per coin. There is no pairing to invent and no intermediate account.

### Pass-through accounts (Curve, PayPal): settled

- **`main`:** a chain of transfers linked by `pass-through`. When the conduit's own statement names the real payee, the
  legs of the chain beyond it are excluded in favour of that statement.
- **v2:** one transaction, in which the conduit's legs add up to zero. It has none until the conduit's own file is added: the
  card's claim then only [says that it went through](../import-engine/strategies.md). A better source replaces legs instead of
  excluding transactions.
- **How:** each account's own records give that account's legs, with their own dates. Removing one source rebuilds the
  transaction from the rest.
- **Payments that one source splits** and another doesn't are added up in [step 5 of
  matching](../../design/import-engine/matching.md#steps). A refund among the parts counts against the rest.
- **PayPal's export** lists the money a card paid in and the payment it paid for as two records, in the same second, and
  nothing in it says which paid for which when several share that second. So they are two transactions, the card to PayPal and
  PayPal to the shop, and nothing links them.
- **Curve's export** records the card, Curve and the merchant in one record, money in and out of Curve. It is [matched as
  two halves](../../design/import-engine/matching.md#a-payment-through-other-accounts), so the card's statement meets the money
  in and another conduit's statement the money out, and all of it is one transaction.

### Breakdowns: settled

- **`main`:** each item is an excluded transfer linked to its whole. Saving one takes three writes, with a clean-up path
  in case the second fails.
- **v2:** rows in `sub_leg`, saved in one write.
- **Changes:** items can no longer be opened as transactions, matched or searched for as transactions. The transactions
  list shows them under their leg, as it does now, but does not list them as rows of the account.

### Payslips: settled

- **`main`:** one transfer per line, through a `Payroll: <employer> #<number>` account that nets to zero.
- **v2:** one transaction per payslip, with a leg each for the employer, HMRC, the pension and the bank. Earnings, tax and
  National Insurance are sub-legs. Net pay is on the Unidentified account until the bank reports it. The payroll account
  goes.
- **Changes:**
  - HMRC shows one row per payslip. Income tax and National Insurance are details inside it, unless each has its own account.
  - Gross pay is a printed figure to check against, not a movement.
  - A misread payslip is refused. On `main` each line balances by itself, so a year-to-date total read as pay is counted.
- **How:** the Payslips tab finds them by the employment that their [figures](../../design/database/attributes.md#figures) and
  stated totals name, and not by attributes.

### P60s and year-to-date figures: moved

These are now part of [reconciliation](reconciliation.md#p60s-and-year-to-date-figures-settled).

### Manual entries: settled

- **`main`:** the amount a person types becomes a new transfer linked to the record.
- **v2:** it changes the record's legs. A Binance withdrawal of 1.0 that includes a 0.0005 fee becomes Binance −1.0,
  destination +0.9995, Binance Fees +0.0005.
- **Changes:** the destination now receives 0.9995, which is what its own records say. On `main` it receives 1.0, with the
  fee shown but excluded.
- **How:** the amount is a record from the person, so reading the source again doesn't lose it. See
  [gaps](../../design/database/reconciliation.md#gaps).

### Koinly's `Parent ID`, and other rows that name a parent: settled

- **`main`:** `LegAssembly.Linked` links any rows to an anchor row.
- **v2:** one record, as the rows have one key. A staking reward and the gas paid to claim it are one transaction. For
  payslips the rows are sub-legs.

### Refunds: settled

- **`main`:** a person can link two transactions as a `reversal`.
- **v2:** [one kind of link](../../design/database/transactions.md#refunds), from a refund to its purchase. A source can give
  it too.

### Exchange orders: settled

- **`main`:** `exchange_order`, with a row for each trade that filled it, and an audit of its own.
- **v2:** [records of an order](../../design/database/orders.md), from each source that lists it. The older ones are its
  history, so it needs no audit table.
- **Changes:** files that name the order of a trade lead to it too, and not only the API.

### Categories: settled

- **`main`:** an account has one.
- **v2:** [a payment has one](../../design/database/categories.md), and a person gives it.
- **Changes:** one answer for a shop no longer covers all of its payments. Giving many at once, and suggesting what the shop's
  last payment had, make up for some of that.

### Transactions list: open

This is continued in the [UI design](../../design/ui/transactions.md).

- **`main`:** every row has one other account.
- **v2:** a row can have several. Proposal: name the single other account when there is one, leaving fee accounts out and
  showing the fee beside the amount. Otherwise say "3 accounts", and open the row to show the legs.
- **Open:** an account with several legs in one transaction gets a row for each, as its statement does. Filters that name
  one other account need a new shape.
- **The JSON output** (`docs/cli-json.md`) has one `counterpartyAccount` for each transaction. It becomes a [list of
  legs](../../design/ui/README.md#front-ends), which is a new `schemaVersion`.

### Editing a transaction: settled

- **`main`:** the editor has one from, one to and one amount. A trade's fields can't be edited.
- **v2:** the same simple form when there are two legs, and a leg editor otherwise. Trades become editable.
- **How:** a change is stored as a [decision](../../design/database/history.md#correcting-a-value) that holds the right value.
  The records stay as they are.
- **Changes:** a corrected amount or date can also make a record match another, which an edit on `main` never does.

## What gets harder

- **Matching.** Today a record has two ends to compare. Comparing sets of legs is harder, and it is the largest risk in
  this design. Matching [one line to one leg](../../design/database/records.md#from-records-to-transactions) is what keeps it
  manageable, and split payments, included fees and trades that were filled in parts each need a rule of their own.
- **Constraints.** `main` can reject a self-transfer in SQL. The balance rules here can only be checked by the writer and
  an integrity check.
- **"From" and "to".** Code and people both think of a payment as A → B. That stays true for two legs, so it should be a
  helper over legs, not a second way of storing them.
- **Zero amounts.** Some sources report movements of 0. A signed 0 has no direction, so from and to can only be told from
  the order of the legs.

Speed is not expected to suffer. In a quick test with 300,000 two-leg transactions in SQLite, reading every leg took 0.65 s
against 0.77 s for `main`'s transfer queries.
