# Differences from `main`: reconciliation

Status: **for review**. Part of the [database differences](README.md). The design is
[here](../../design/database/reconciliation.md).

## The difference in one picture

On `main`, four kinds of problem share the Reconciliation tab, and each stores its data in its own way. Two of them are kept
as transactions that must not be counted.

```mermaid
flowchart LR
    subgraph main["main"]
        A["Manual Entries"] --> A2["Extra transfers,<br/>some excluded"]
        B["External accounts"] --> B2["Hidden accounts<br/>and transactions"]
        C["Card Last-4"] --> C2["Account attributes,<br/>then re-import"]
        D["Statement Balances"] --> D2["reported_balance"]
        E["P60s, year to date"] --> E2["Excluded transfers"]
    end
    subgraph v2["v2"]
        F["Gaps"] --> F2["A person's records"]
        G["Comparison sources"] --> G2["Records, compared"]
        H["Unknown accounts"] --> H2["An account's identifiers"]
        I["Stated figures"] --> I2["Stated lines, checked"]
    end
    main ~~~ v2
```

## What it removes

Someone who uses Koinly as well as their own files has most movements in the database twice, and the second copy sits on
hidden accounts. Year-to-date, P60 and taxable pay figures are further transfers, all excluded. In v2 none of these are
transactions.

## Tables

| `main` | v2 |
|---|---|
| `reconciliation-source` account attribute (-9) | `source_comparison`. A hidden account becomes a `comparison_account` |
| `reconciliation_account_link` | `decision_comparison_account` |
| The record that a wallet's last link was removed | `decision_comparison_account_none` |
| Transfers and trades on hidden accounts | `transaction_record` and `record_line` |
| `reconciliation-match` relationships | Worked out, with `decision_same_event` for what a person settled |
| `excluded` = `ignored in reconciliation` | `decision_void` |
| Copies, in `copy/…` slots | `decision_adopt`. Nothing is copied |
| `manual-entry` attribute | `record_gap` |
| Manual transfers linked by `interest` or `fee` | A person's record, and `decision_gap_answer` |
| `reported_balance` | `STATED` lines with `stated_balance` |
| `reported_balance_audit`, `account_merge_reported_balance`, `reported_balance_reserved` | Nothing. They are lines of a record, so they follow it |
| Excluded transfers for P60s, year-to-date figures and gross taxable pay | `STATED` lines with `stated_total` |
| `card-last4` account attribute | An identifier of the account |

## Strategies

| `main` | v2 |
|---|---|
| `ReconciliationConfig.sourceName` | The batch's `comparison` |
| `ReconciliationConfig.linkableAccountPrefix`, which tells a wallet from other accounts by its name | Still open. See [below](#which-of-their-accounts-are-wallets-open) |
| `RuleAction.ManualEntry` | A gap. It keeps the name, and whether the answer is part of the event or another one |
| `ManualEntry.excludedFromBalances` | Gone: the answer splits the amount instead of repeating it |
| `LegGroupRule.unpairedAsset`, a placeholder trade until a person names the other currency | A gap |
| `RuleAction.Balance` | A stated balance |
| `fundingAttributeMatch` | The claim's account has a card identifier |

## Feature by feature

### Manual Entries: settled

- **`main`:** a tagged record waits for an amount. The amount becomes a second transfer, linked to the first. For a fee it is
  also excluded, as the record already contains it.
- **v2:** the answer is a record. For a fee it is part of the withdrawal's own event.
- **Changes:** a withdrawal "with the fee included" no longer says where the whole amount went. Until its fee is known it
  doesn't match the wallet that received it, and the difference shows on Unidentified.
- **Changes:** Wise's balance statement closes the question about interest by itself, as it lists the interest.

### Suggested answers: settled

- **`main`:** offers the fee that a reconciliation source charged on the same withdrawal, or its trade for an unpaired
  currency. Taking one books the entry and stores a match.
- **v2:** the same, worked out from the comparison source's records. Taking one adds the person's record and a "same event"
  decision.

### External Account Reconciliation: settled

- **`main`:** a reconciliation source's data is imported like any other, onto hidden accounts. `LegMatcher` then compares it
  with the real accounts.
- **v2:** it is called a [comparison source](../../design/database/reconciliation.md#comparison-sources), and its records are
  compared directly. The way `LegMatcher` compares, by steps that get looser, stays.
- **Changes:** one of its wallets can't be opened as an account with transactions and a balance. The comparison can list its
  records and add up what they come to.
- **Changes:** accepting a match stores one decision for each pair of records. A match of one event with twenty is twenty of
  them, in one change.

### Copy to Money Manager: settled

- **`main`:** books new transactions with the reconciliation source as theirs. Its re-import updates or removes them.
- **v2:** the comparison source's event is adopted, so there is no copy to update.
- **Changes:** nothing in the result, as long as the same accounts are chosen.

### Card Last-4: settled

- **`main`:** saving an owner plans the changes, writes them, and re-imports every file that has the card, as a background
  task.
- **v2:** an edit to the account. Its records are recognised again.
- **Changes:** patterns go. On `main` an account can own cards through a regular expression. In v2 each card is listed.

### Statement Balances: settled

- **`main`:** a statement's balance is stored for a row, and compared with the running balance.
- **v2:** the same comparison. A balance that belongs to no row, such as the closing balance of a PDF, can be stored too.

### P60s and year-to-date figures: settled

- **`main`:** excluded transfers through the payroll account. The Payslips and P60 tabs read them back by their attributes.
- **v2:** stated totals. Nothing moves, so there is nothing to exclude.
- **How:** a payslip's lines have the same [figures](../../design/database/attributes.md#figures) as the totals.

### Which of their accounts are wallets: open

- **`main`:** by a prefix that the strategy puts on their names, such as Koinly's own wallets against its "External".
- **v2:** own lines are about the other program's wallets, and claims are about everything else, which may be enough. GnuCash
  is the one to check, as it has an account for everything.

### Something that was deleted there: settled

- **`main`:** every export is kept. An entry that is missing from the newer ones stays, as "only they have this".
- **v2:** [the newest wins](../../design/database/reconciliation.md#the-newest-source-wins), for the time it covers.
- **Tried:** on overlapping exports of one program. Hundreds of events in an older one were gone from the newest, nearly all
  of them from an account that it no longer has.

### SQLite files: settled

GnuCash and other Money Manager databases are comparison sources too, so comparing them is covered here. How the rows of such
a file are kept is part of [source content](../../design/database/content.md#sqlite-files).

## What gets harder

- **Comparing two shapes.** `main` compares like with like, as both sides are transfers and trades. v2 compares another
  program's records with our transactions, and one of ours can now have many legs. It has to compare leg by leg, for each
  linked account.
- **Overlapping exports** are sorted out on `main` when they are imported. In v2 that happens each time they are compared. If
  it is slow, the result can be kept, as `record_line_match` is for ours.

## Worklist

- [ ] Review the [reconciliation](../../design/database/reconciliation.md) design
- [ ] Check that a comparison source's own lines are exactly its wallets, for each built-in
- [ ] Compare the results with `main`'s for the same files: the same pairs, and the same rows left over
