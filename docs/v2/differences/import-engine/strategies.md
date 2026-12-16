# Differences from `main`: strategies

Status: **for review**. Part of the [import engine differences](README.md). The design is in
[strategies](../../design/import-engine/strategies.md), [downloading from
APIs](../../design/import-engine/downloads.md) and, for how they are stored,
[strategies in the database](../../design/database/strategies.md).

In short: the idea stays. A strategy is still a list of rules that say "if … then …", tried from top to bottom, where the
first to claim something wins, and it is still saved as JSON. What changes is what comes after `then`. On `main` it is one of
20 actions, each with a meaning of its own. In v2 it is a piece of the record that the engine takes.

```mermaid
flowchart LR
    subgraph main["main"]
        A1["9 field mappings"] --- A2["20 actions"] --- A3["18 conditions"] --- A4["6 matching settings"]
        A5["API: 5 sets of fields"]
    end
    subgraph v2["v2"]
        B1["Pieces of a record"] --- B2["set, record, skip"] --- B3["4 conditions"] --- B4["1 setting"]
    end
    main ~~~ v2
```

The models on `main` are 4,417 lines of Kotlin, and the built-in strategies 9,032.

## Where it all goes

### Actions

| `main` | v2 | |
|---|---|---|
| `SwapValues`, `SetValue` | `set`, which names a new value and changes nothing. Most uses go: the first that isn't blank, or a later rule, does it | Changes |
| `Flip`, `SetDirection`, `TradeSide` | The sign of an amount | Settled |
| `Skip` | `skip` | Settled |
| `Exclude` | `void`, if it didn't happen. Other exclusions have [no need to exist](../database/transactions.md) | Settled |
| `Account` | A line's `account` | Settled |
| `ExternalId`, and `Attribute` marked as unique | `identifiers` | Settled |
| `Attribute` | `attributes` | Settled |
| `CounterpartyIsPerson` | The account's `owner` | Settled |
| `IgnoreCounterpartyId` | Nothing. The rule just doesn't give the id | Settled |
| `Fee`, `Foreign`, `ThroughConduit` | Lines | Settled |
| `Balance` | A line that `is` a `balance` | Settled |
| `ManualEntry` | `gaps` | Settled |
| `Leg`, `LedgerTradeLeg` | Lines, in rows with one `record` key | Settled |
| `Capture` | `capture`, in text rules | Settled |

### Conditions

| `main` | v2 |
|---|---|
| `EQUALS`, `IN`, `EQUALS_PATH` | `is` |
| `MATCHES`, `STARTS_WITH`, `EQUALS_IGNORE_CASE` | `matches` |
| `BLANK`, `MISSING`, `EMPTY_OBJECT` | `blank` |
| `POSITIVE`, `NEGATIVE` | `sign` |
| `EXISTS`, `NOT_BLANK`, `NOT_EQUALS`, `NOT_IN`, `NOT_EQUALS_PATH`, `NON_EMPTY_OBJECT` | The same, with `not` |
| `ANY_ELEMENT_STARTS_WITH` | `{labels[*]}`, in any condition |

### Configuration of a file strategy

| `main` | v2 |
|---|---|
| `fieldMappings` | The last rule, which has no `if` |
| `identificationColumns`, `optionalColumns`, `contentMatchRules`, `fileNamePattern`, the worksheet | `recognise` |
| `crossSourceReconcileWindow`, `placeholderReconcileWindow`, `duplicateDateTolerance` | `matchingWindow`, and only where three days don't suit |
| `fundingAttributeMatch` | A line whose account has `cardLastFour` |
| `legGroups` | The `record` key, with `within` where the rows are seconds apart |
| `reconciliation` | `book` |
| `assetCodes.stripSuffixes` | Patterns, where the code is read |
| `pdfLines` | `text` |
| `sqliteQuery` | [Open](#sqlite-files-open) |
| `ruleColumns` | Nothing: `set` needs no declaration |

### Configuration of an API strategy

| `main` | v2 |
|---|---|
| `accounts`, `valueEndpoints`, `peopleDownload`, `dataEndpoints` and their five sets of field names | `requests`, all alike, with rules |
| Ancestors, `fanOut`, `validAgainst` | `for` and `if` |
| `splitMode`, `quoteAssets`, to take `BTCUSDT` apart | The exchange's own list of pairs. Patterns, where it has none |
| `enrichesTransfers`, `joinKeyField`, `ledgerTrades` | The `record` key |
| `historicalPaths` | Another request |
| `successCodeField`, `errorArrayField` | `ok` |
| `responseObjectValues`, `itemKeyField`, `nestedItemsKey` | The path in `items` |
| `internalTransferReconcile`, `reconcileWindows` | The engine's steps, and `matchingWindow` |
| `minorUnitDecimalPlaces`, `amountFormat` | `minor` |
| `requestSigning`, `tokenExchange`, `signing`, `isSigned` and the rest about the connection | `api`. Much the same, in one place |
| `balanceSnapshot` | Balances are lines. Coins that are left out are [open](#balances-that-leave-something-out-open) |

### Tables

| `main` | v2 |
|---|---|
| `csv_import_strategy`, `xlsx_import_strategy`, `api_import_strategy` | `import_strategy` |
| Their audit tables, triggers and `_source` tables, and the view with the worksheet | Nothing |
| `api_credential` | `api_connection` |
| `pass_through_account`, `pass_through_rule` and their own export format | `account_record_through`, given by the account's own strategy |
| Nothing | `import_strategy_removed` |

## Feature by feature

### Rules that change the row: settled

- **`main`:** `SetValue` and `SwapValues` change the row for the rules after them.
- **v2:** the columns never change. A value can be named with `set`, and the first rule to name it wins.
- **Changes:** for a row where two columns have to be swapped, each place that reads them says which it wants, by a rule or by
  the sign.

### The editor: settled

- **`main`:** one editor for rules, and tabs of fields that differ between files and APIs.
- **v2:** one editor, for both. `then` shows the parts of a record, so what is typed and what comes out look alike.

### PayPal and Curve on other cards' statements: settled

- **`main`:** a pass-through account, in a table, an editor and a library format of its own. Every importer looks for it, and
  makes a chain of transfers.
- **v2:** a [pattern of the account](../../design/import-engine/accounts.md#accounts-that-money-passes-through), which comes
  with PayPal's or Curve's strategy.
- **Changes:** someone who has no PayPal or Curve file has to type the pattern.
- **Changes:** payments show in PayPal's account only if PayPal's own file has them. Its balance doesn't change, as the two
  legs add up to zero.

### Card numbers: settled

- **`main`:** a funding reference in an attribute, matched with a pattern on the account.
- **v2:** the line's account has the last four digits. A person says once whose card it is.

### Export, import and sync: settled

- **`main`:** accounts and currencies are stored by id, and translated to names when a strategy is exported. Importing one
  asks about names it can't find.
- **v2:** a strategy has no ids, so the file is what is stored. Nothing is asked.
- **Changes:** a field that isn't known is an error. `main` ignores it, so an old strategy can quietly stop doing something.

### Audit of strategies: settled

- **`main`:** each change is kept, with what caused it.
- **v2:** none. What a changed strategy does to the records is in their history.

### Trades of one pair at a time: settled, not tried

- **`main`:** builds every pair of a coin that was seen and a list of currencies, then removes those that the exchange
  doesn't have.
- **v2:** goes through the exchange's pairs, and asks for those whose coin was seen.
- **To check:** that Binance isn't asked more often than now. A coin can have dozens of pairs, so the currencies need a
  condition too.

### Two files that hold two halves: open

- **`main`:** a `LegGroupRule` with `acrossFiles` pairs the halves of Revolut's exchanges, by the time and the wording.
- **Open:** a record key only joins rows of one file. Either the engine gets a step for opposite sides of an exchange, or
  these two files are read as one source.

### SQLite files: open

- **`main`:** the strategy holds a query, whose result is read like a CSV. A column lists the rows each came from.
- **Open:** the same would work, once [content](../../design/database/content.md#still-to-design) has a place for those
  links.

### Balances that leave something out: open

- **`main`:** `omittedAssetsAreZero`: a coin that isn't in the list has a balance of zero.
- **Open:** a rule only sees the items that are there.

### Orders: open

- **`main`:** stores an exchange's orders, and links trades to them.
- **Open:** they are [still to design](../database/transactions.md). Until then no strategy gives them.

## What gets harder

- **There is no word for what a row is.** "This is a fee" is one action on `main`. Here it is a line with two parts. The
  editor should offer such a line ready-made, and say in words what each rule does.
- **Every built-in strategy has to be written again:** 28 for files and 10 for APIs. They get shorter, but each needs the
  [balance comparison](../database/README.md#what-must-not-change) on real files.
- **What people changed themselves doesn't carry over.** Their own strategies have to be made again.
- **The engine has to be good enough.** There is no setting left to turn to when two records don't match.

## Worklist

- [ ] Review the [strategies](../../design/import-engine/strategies.md), [downloads](../../design/import-engine/downloads.md)
      and [storage](../../design/database/strategies.md) designs
- [ ] The two halves of Revolut's exchanges
- [ ] SQLite files, and balances that leave something out
- [ ] Try the rest of the built-in strategies in the new format, starting with Revolut, Bybit and Crypto.com

Then build:

- [ ] Reading a strategy, with clear messages for what is wrong in it
- [ ] The rules, as one function that files and APIs share
- [ ] Downloading, with `for`, pages and dates
- [ ] The built-in strategies, each compared with `main` on the same files
- [ ] The editor, showing the records as it goes
