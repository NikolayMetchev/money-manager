# Differences from `main`: transactions, legs and sub-legs

Status: **for review**. The design is [here](../../design/database/README.md). This page says what it replaces, how each
existing feature works under it, and what is not solved yet.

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

Observations, attributes, overrides and audit tables also come in transfer and trade pairs on `main`. They collapse for
the same reason, but belong to the next design.

### Relation to #1788

[#1788](https://github.com/NikolayMetchev/money-manager/issues/1788) recommends one wide row with `from` and `to` columns,
and names a posting table as the alternative, set aside because a fee as a third leg changes what the built-in strategies
import. v2 takes the posting table. #1788 removes the duplicate tables, but fees, conduits, conversions and payslips would
still be several linked transactions. A changed import is acceptable here, within the limits [below](#what-must-not-change).

## Relationship types

| Type on `main` | v2 |
|---|---|
| `fee` | Legs |
| `pass-through` | Legs |
| `conversion` | Legs |
| `breakdown` | Sub-legs |
| `reconciled` | Some uses go: those where one source splits a movement the other doesn't. The rest wait for the observations design |
| `reversal` | Stays: a refund is a separate event |
| `reconciliation-match` | Stays: it links two sets of books |

## Exclusion reasons

`main` uses one attribute for two different things: "this did not happen" and "this is a detail of something already
counted". Only the first survives.

| Excluded on `main` | v2 |
|---|---|
| Declined payments, rows deleted at the source, rows ignored in reconciliation, transactions a person excludes | Void |
| Breakdown items | Sub-legs |
| A manual entry already contained in its record's amount | Legs: the record's amount is split |
| Both halves of a reversal a person marked as reversed | Not decided: both did happen, and they cancel out anyway |
| The other source's record of a movement already counted | Observations design |
| P60 figures, year-to-date figures, gross taxable pay | Not transactions. They need a table of reported figures, like `reported_balance` |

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
- **Changes:** exchange orders link to transactions rather than to `trade` rows.

### Card payments in another currency: settled

- **`main`:** a trade on the card account (GBP to USD), then a transfer of the USD to the merchant.
- **v2:** one exchange: Card −80 GBP, Merchant +100 USD.
- **Changes:** the card account no longer shows USD arriving and leaving. `ForeignAmount.movedAt`, which dates the two
  halves differently, needs a [time per leg](../../design/database/README.md#decisions-needed).

### Conversions and dust sweeps: settled

- **`main`:** when a source can't say which coin became which, every row is a transfer through an intermediate account,
  linked in pairs by `conversion`.
- **v2:** one exchange with a leg per coin. There is no pairing to invent and no intermediate account.

### Pass-through accounts (Curve, PayPal): open

- **`main`:** a chain of transfers linked by `pass-through`. When the conduit's own statement names the real payee, the
  legs of the chain beyond it are excluded in favour of that statement.
- **v2:** one transaction, in which the conduit's legs add up to zero. A better source replaces legs instead of
  excluding transactions.
- **Open:** how a transaction is assembled from several sources' statement lines, and taken apart again when one is
  unimported. Each line also has its own time.

### Breakdowns: settled

- **`main`:** each item is an excluded transfer linked to its whole. Saving one takes three writes, with a clean-up path
  in case the second fails.
- **v2:** rows in `sub_leg`, saved in one write.
- **Changes:** items can no longer be opened as transactions, matched or searched for as transactions. The transactions
  list shows them under their leg, as it does now, but does not list them as rows of the account.

### Payslips: open

- **`main`:** one transfer per line, through a `Payroll: <employer> #<number>` account that nets to zero.
- **v2:** one transaction per payslip, with a leg each for the employer, HMRC, the pension and the bank. Earnings, tax and
  National Insurance are sub-legs. The payroll account goes. The employment and the tax period describe the transaction.
- **Changes:**
  - HMRC shows one row per payslip. Income tax and National Insurance are details inside it, unless each has its own account.
  - Gross pay is a printed figure to check against, not a movement.
  - A misread payslip is refused. On `main` each line balances by itself, so a year-to-date total read as pay is counted.
- **Open:**
  - The Payslips tab finds its lines by a `payslip-line` attribute on each transfer. Sub-legs need an equivalent (earning,
    deduction, employer's contribution), so attributes have to say which of the three levels they belong to.
  - The bank's record of the salary matches one leg of the payslip, not the whole. Matching has to work on legs.
  - The payslip's net pay is known before the bank account it went to. The leg needs a placeholder account until then.

### P60s and year-to-date figures: open

- **`main`:** excluded transfers, so that they can be stored at all.
- **v2:** not transactions. A reported figure belongs to an employment and a tax year, and nothing moves.

### Manual entries: open

- **`main`:** the amount a person types becomes a new transfer linked to the record.
- **v2:** it changes the record's legs. A Binance withdrawal of 1.0 that includes a 0.0005 fee becomes Binance −1.0,
  destination +0.9995, Binance Fees +0.0005.
- **Changes:** the destination now receives 0.9995, which is what its own records say. On `main` it receives 1.0, with the
  fee shown but excluded.
- **Open:** a re-import must keep legs a person added to an imported transaction.

### Koinly's `Parent ID`, and other rows that name a parent: open

`LegAssembly.Linked` links any rows to an anchor row. For payslips that means sub-legs. A staking reward and the gas paid
to claim it could be one transaction or two linked ones: is the reward an event without the gas?

### Transactions list: open

- **`main`:** every row has one other account.
- **v2:** a row can have several. Proposal: name the single other account when there is one, leaving fee accounts out and
  showing the fee beside the amount. Otherwise say "3 accounts", and open the row to show the legs.
- **Open:** an account with several legs in one transaction gets a row for each, as its statement does. Filters and JSON
  output (`docs/cli-json.md`) that name a source and a target need a new shape.

### Editing a transaction: open

- **`main`:** the editor has one from, one to and one amount. A trade's fields can't be edited.
- **v2:** the same simple form when there are two legs, and a leg editor otherwise. Trades become editable.
- **Open:** a person's change is stored per field of a transfer (`transfer_override`). It has to be stored per leg, so a
  leg needs an identity that survives a re-import.

## What gets harder

- **Matching.** Today a record has two ends to compare. Comparing sets of legs is a harder problem, and it is the largest
  risk in this design. Matching one statement line to one leg is what keeps it manageable, so it should be designed next,
  before anything is built.
- **Constraints.** `main` can reject a self-transfer in SQL. The balance rules here can only be checked by the writer and
  an integrity check.
- **"From" and "to".** Code and people both think of a payment as A → B. That stays true for two legs, so it should be a
  helper over legs, not a second way of storing them.
- **Zero amounts.** Some sources report movements of 0. A signed 0 has no direction, so from and to can only be told from
  the order of the legs.

Speed is not expected to suffer. In a quick test with 300,000 two-leg transactions in SQLite, reading every leg took 0.67 s
against 0.74 s for `main`'s transfer queries.

## What must not change

For every built-in strategy, importing the same files into `main` and v2 must give **the same balance for every account
and asset**, except:

- `Payroll: …` accounts and conversion intermediaries, which no longer exist and net to zero where everything matched.
- Accounts that only held money in transit between a trade and a transfer. Their final balance is the same, but not the
  steps on the way.
- Accounts touched by a payslip that was misread, which v2 refuses until it is corrected.
- The destination of a withdrawal whose included fee a person entered by hand, which is corrected as described above.

The number of transactions will differ. Comparing balances gives a test that can be written before the new importer is.

## Worklist

Design, in this order:

- [ ] Review the transactions, legs and sub-legs design, and its [decisions](../../design/database/README.md#decisions-needed)
- [ ] Observations: how statement lines from several sources make one transaction's legs. Covers matching, pass-through
      chains, the payslip's net pay and what is left of `reconciled`
- [ ] Leg identity across re-imports, and how hand edits and manual entries attach to it
- [ ] Attributes: which belong to a transaction, a leg or a sub-leg
- [ ] Reported figures: P60s, year-to-date totals, statement balances
- [ ] History and audit of a transaction and its legs
- [ ] Transactions list, editor and JSON output

Then build:

- [ ] The balance comparison between `main` and v2
- [ ] Schema, writer rules and integrity check
- [ ] Each feature above, one at a time
