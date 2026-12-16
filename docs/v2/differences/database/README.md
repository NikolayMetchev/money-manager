# Database: differences from `main`

Status: **for review**. The design is [here](../../design/database/README.md).

| Page | Covers |
|---|---|
| [Transactions, legs and sub-legs](transactions.md) | What replaces `transfer`, `trade` and most relationships |
| [Sources, records and history](records.md) | What replaces staged files, observations, provenance, overrides and audit tables |

In short: `main` keeps a transaction as two ends, then links and excludes transactions until the balances come out right. v2
keeps a transaction as any number of legs. `main` also stores its conclusions alongside their own history and origin, where
v2 stores only what it was given, what people decided, and what changed.

## What must not change

For every built-in strategy, importing the same files into `main` and v2 must give **the same balance for every account
and asset**, except:

- `Payroll: …` accounts and conversion intermediaries, which no longer exist and net to zero where everything matched.
- Accounts `main` made from the wording of a statement that didn't name the other side. What they held is on Unidentified.
- Accounts that only held money in transit between a trade and a transfer. Their final balance is the same, but not the
  steps on the way.
- Accounts touched by a payslip that was misread, which v2 refuses until it is corrected.
- The destination of a withdrawal whose included fee a person entered by hand, which is [corrected](transactions.md#manual-entries-open).

The number of transactions will differ. Comparing balances gives a test that can be written before the new importer is.

The *steps* to a balance can differ where an account's own statement dates a payment differently from the other account's. On
`main` both use one date.

## Worklist

Design:

- [ ] Review the [transactions](../../design/database/transactions.md), [content](../../design/database/content.md),
      [records](../../design/database/records.md) and [history](../../design/database/history.md) designs
- [ ] Matching: split payments, included fees, revised amounts with no identifier, and candidates that fit equally well
- [ ] A second set of books (Koinly, Accointing, GnuCash), which is compared and never merged
- [ ] Links between transactions: refunds and exchange orders
- [ ] Attributes: which belong to a record, a transaction, a leg or a sub-leg
- [ ] Reported figures: P60s, year-to-date totals, statement balances
- [ ] Import folders, and SQLite files as sources
- [ ] Accounts, people, assets and strategies, and how merging accounts works
- [ ] Transactions list, editor and JSON output

Then build:

- [ ] The balance comparison between `main` and v2
- [ ] Schema, writer rules and integrity check
- [ ] Each feature, one at a time
