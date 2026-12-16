# Import engine: differences from `main`

Status: **for review**. The design is [here](../../design/import-engine/README.md).

In short: on `main` every importer decides part of the matching, and hands the engine a list of writes to make. In v2 an
importer says what its source says, and the engine does the rest, in one place.

```mermaid
flowchart LR
    subgraph main["main"]
        A["CSV importer<br/>maps, pairs, resolves accounts"] --> C["ImportBatch:<br/>42 fields,<br/>and how to match"]
        B["API importer<br/>maps, pairs, resolves accounts"] --> C
        C --> D["Engine:<br/>dedupe, match,<br/>reconcile, link"]
    end
    subgraph v2["v2"]
        E["Strategies"] --> F["ImportBatch:<br/>one source's records"] --> G["Engine:<br/>recognise, match, conclude"]
    end
    main ~~~ v2
```

What is left for a strategy to say is in [strategies](strategies.md).

## Where the size comes from

Lines of Kotlin on `main`, without tests:

| Module | Lines | In v2 |
|---|---|---|
| `importengineapi` | 4,586 | The batch, the report, decisions and edits |
| `importer` | 7,359 | The seven steps |
| `observationmatcher` | 2,898 | The matching step |
| `csvimporter` | 7,131 | Strategies. Parsing a file and reading its rows stays; pairing rows with the database goes |
| `apiimporter` | 7,379 | Strategies. Downloading and reading responses stays; the rest goes |

[#1513](https://github.com/NikolayMetchev/money-manager/issues/1513) split the engine into smaller files, but each kept the
same jobs. [#1419](https://github.com/NikolayMetchev/money-manager/issues/1419) set out most of what the v2 engine
[promises](../../design/import-engine/README.md#what-it-promises), and `main` now meets it for re-importing. What is new here
is that the first import and the re-import are the same thing, and that nothing about matching is left outside the engine.

## ImportBatch

| On `main` | In v2 |
|---|---|
| `transfers`, `trades`, `orders` | `records` and `orders` |
| `dedupePolicy`, `tradeDedupePolicy`, `uniqueKeyExtractor`, `apiIdExtractor` | Gone: one set of steps. Their windows become one setting, `MatchingWindow` |
| `accountsToCreate`, `peopleToCreate`, `ownerships`, `AccountMatchKey`, `PersonMatchKey` | `AccountRecord`. The engine decides what is new |
| `ImportFee`, `ImportPassThrough`, `ImportConversion`, `reconcileGrossAmount` | More lines in a record |
| `ImportGroupKey`, `batchRelationships` | A shared identifier |
| `unidentifiedCounterpartyAccountId`, `reconcileFundingAccountId` | A claim that names no account |
| `statementAccount` | The own line's account |
| `approximateUntil` | `EventTime`, for a date with no time |
| `operation`, `existingId`, `updatedAttributes`, `deletedAttributeIds` | Gone: the engine compares the batch with what is stored |
| `settle`, `materialization`, `syncMatches`, `observationMutations` | Gone: steps inside the engine |
| `observationDecisions` | `decide` |
| Categories, currencies, merges, aliases, mappings, strategies, settings and the other mutations | `edit` |
| `csvImportMutations`, `apiSessionMutations` | `keep`, and the batch's `reading` |
| `shadowSource`, `reconciliationLinkMutations`, `reconciliationCopies` | The batch's `comparison`, with links and decisions as [edits and decisions](../database/reconciliation.md) |
| `reportedBalances` | [Stated balances](../../design/database/reconciliation.md#stated-figures) |

## Rule by rule

Every matching rule on `main` was written for a real case. This is where each one goes:

| `main` | v2 step | |
|---|---|---|
| `ApiIdRule`, `UniqueKeyRule` | 1. Shared identifier | Settled |
| `ApiFieldsRule`, `ExactRule` | 2. The same line twice | Settled |
| `FuzzyRule`: similar wording, a few days apart | 2 | Changes: the wording is not used |
| `SameAccountsRule` | 3. Each names the other | Settled |
| `ApproximateTwinRule` | 2 to 4, counting in days | Settled |
| `BridgeRule`: an app and its exchange, with a percentage of difference | 3 or 4 when the amounts are equal, otherwise a suggestion | Changes |
| `UnidentifiedTwinRule`, `PlaceholderTwinRule` | 4. One names the other | Settled |
| `OtherSideRule` | 6. Amount and time alone | Changes: asks when several accounts fit |
| Shape: `CONDUIT_STATEMENT` | 3 and 4, with [whom to believe](../../design/database/records.md#which-claims-count) | Settled |
| Shape: `SPLIT_CONDUIT` | 5. Several lines add up | Settled |
| Shape: `GROSS_ITEMISED` | 2 or 4, as a fee is a line of its own | Settled if a source gives the fee |
| Shape: `FEE_ROW` | 1 if the row shares an identifier, otherwise a suggestion | Settled |
| `TradeReconciler`, `ConversionTradeReconciler`, `ConversionGroupReconciler`, and the trade stages | 1, or 2 on each line of the trade, or 5 for [several fills](../../design/import-engine/matching.md#one-trade-or-several-fills) and for sources that round differently | Settled, not tried |
| `LegGroupRule`, pairing rows within a window | The strategy gives the rows one identifier, or makes them one record. In two files, [step 7](../../design/import-engine/matching.md#an-exchange-in-two-files) | Settled, not tried |
| Pass-through chains and their funding account | One claim, which [goes through](../../design/import-engine/accounts.md#accounts-that-money-passes-through) the accounts on the way | Settled |
| Reversals | A [refund](../../design/database/transactions.md#refunds), which isn't matching | Settled |

### What will behave differently

- **One optional window instead of several.** 22 of 28 file strategies set one or more of `crossSourceReconcileWindow`,
  `placeholderReconcileWindow` and `duplicateDateTolerance`, and API strategies have `reconcileWindows`. They become one
  [setting](../../design/import-engine/matching.md#settings), `MatchingWindow`, in business days, which a strategy needs only
  if the default of three doesn't suit it. Percentage tolerances go.
- **Some matches become questions.** `main` takes the nearest when only the amount fits. v2 asks if another account fits too.
- **Two files of one account always match.** On `main` this depends on the strategies, and on how each was read. In the
  [trial](../../design/import-engine/matching.md#tried-on-real-records), v2's rules joined payments that two exports of one
  card both list, and that the database from `main` holds as separate transactions and counts twice. So the [balance
  comparison](../database/README.md#what-must-not-change) will find differences where `main` is wrong, and each needs a person
  to agree which is right.

## Feature by feature

### Re-import: settled

- **`main`:** a run of its own: reserve the ids of what the source made, reset its records, import again, then settle.
- **v2:** importing. There is no other way to import.

### Recognising accounts: settled

- **`main`:** each importer looks up accounts by its own keys, and passes ids or a key to create them by. The result is
  written into the transfer. Merging two accounts rewrites everything that named the old one.
- **v2:** the engine recognises accounts from what the source called them, which is kept. It can be done again at any time.
- **Changes:** `account-external-id`, the bank detail attributes and card patterns become identifiers of an account.

### Account mappings: settled

- **`main`:** rules in the database that map a file's wording to an account, applied by the CSV importer.
- **v2:** the first step in recognising an account, for every source. They are [names and patterns](../database/accounts.md)
  of an account.

### Other writes: settled

- **`main`:** everything goes through `ImportBatch`, so it has a field for each.
- **v2:** the engine is still the only writer, with separate ways in for batches, decisions and edits.

### Matching only what changed: open

- **`main`:** `ScopeClosure` finds what a change can reach, following every relation that the rules use.
- **v2:** starts by matching everything, and measures. Narrowing it down is only added if it is needed.

### Placeholder accounts: settled

- **`main`:** an importer makes an account from the wording, and tags it as a placeholder for the matcher to recognise.
- **v2:** a claim with no account. A strategy must say that a wording isn't a name, so each built-in has to be checked for
  this.

## Worklist

- [ ] Review the [engine](../../design/import-engine/README.md), [batch](../../design/import-engine/batch.md),
      [accounts](../../design/import-engine/accounts.md) and [matching](../../design/import-engine/matching.md) designs
- [ ] Check the rules marked open above against the real cases they were written for
- [ ] Try the newest rules on real records: fills, exchanges in two files, two currencies, and fees that nobody states
- [ ] Review the [strategies](strategies.md)

Then build:

- [ ] The steps as functions, each with its own tests
- [ ] The test that tries every order, and the made-up histories
- [ ] The comparison with `main` on the same files
