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
| `reconciliation` | `comparison` |
| `assetCodes.stripSuffixes` | Patterns, where the code is read |
| `pdfLines` | `text` |
| `sqliteQuery` | [`query`](#sqlite-files-settled) |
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
| `balanceSnapshot` | Balances are lines. Coins that are left out are [zero](#balances-that-leave-something-out-settled) |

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

### PayPal: settled

- **`main`:** the activity download booked each row's gross `Amount` and kept the fee only as an attribute. Card and bank
  movements went to the placeholders `PayPal Card Funding` and `PayPal Bank Transfers`, and a conversion through `PayPal
  Conversions`. The API booked to an account for each currency, `PayPal GBP`, with its fee account `PayPal GBP Fees`, apart
  from the activity download's `PayPal`, so the same items counted twice.
- **v2:** both book to the one account `PayPal`, holding each currency, with PayPal's fee paid to its fee account and the
  account moving by the `Total` the download states, which is usually the `Amount`: the fee came out of the other side's
  money. A card or bank movement names nobody, and waits on Unidentified until the card's or bank's statement says where it
  came from. A conversion is one trade. Both share the transaction id, so the download and the API count each item once.

### Curve: settled

- **`main`:** one strategy, `Curve CSV`, read both exports. Each row was a chain of transfers from a placeholder for the card
  (`Curve card 7721`) through Curve to the merchant, and the card's placeholder was swapped for the card's account once a
  person gave the account the card's funding reference on the Card Last-4 tab. Curve Cash was booked as the asset `CURVECASH`.
- **v2:** the two exports share no column, and a CSV strategy is recognised by its columns, so each has its own:
  `Curve CSV` for the newer and `Curve Transaction History CSV` for the older. A row is one record of four lines, the card,
  Curve in, Curve out and the merchant, and its card side waits on Unidentified until the card's statement meets it or a
  person gives an account [the card's last four digits](#card-numbers-settled). Curve Cash is a balance of `CPT`, Curve's own
  code for its points. A row of nothing, a card checked for £0, moves nothing.

### Freetrade: settled

- **`main`:** a top-up or a withdrawal was booked against a placeholder account, `Freetrade Top Ups` or `Freetrade Withdrawals`,
  tagged as unidentified, and matching rule `OtherSideRule` swapped it for the bank when the bank's record was near enough.
- **v2:** the export's claim names no account, and the bank's record meets it by [amount and time
  alone](../../design/import-engine/matching.md#steps). Until it does, the money waits on Unidentified. The bank's claim names
  `Freetrade Limited`, which has no statement, so once they are one event the money [lands on the
  ISA](../../design/database/records.md#which-claims-count). A file whose name says neither ISA nor GIA isn't recognised.

### Celsius: settled

- **`main`:** a transfer in was booked from `Celsius Deposits` and a withdrawal to `Celsius Withdrawals`, placeholders tagged as
  unidentified.
- **v2:** neither names an account, so the coin waits on Unidentified until the other wallet's record meets it. A withdrawal
  Celsius never confirmed is void, as on `main`. The old coin `LUNC` stays `LUNC`, as [one code for two
  coins](../database/assets.md#one-code-for-two-coins-settled) says.

### Crypto.com: settled

- **`main`:** three CSV mappers, card, fiat and crypto, an Excel one for the card, and the exchange's API. A top-up, deposit or
  withdrawal that named nobody was booked against a placeholder. A purchase of a coin with cash was a trade in the one
  `Crypto.com` account, and a conversion between coins, or a sweep of small balances, went through `Crypto.com Conversions`.
  A card payment through Curve (`CRV*`) was a chain through Curve's pass-through account. The exchange's orders were updated
  in place with a revision, and an amount with more than 18 decimals failed the import.
- **v2:** eight strategies: `Crypto.com Card CSV`, `Crypto.com Card Excel`, `Crypto.com Cash CSV` (the fiat and the newer cash
  exports), `Crypto.com Crypto CSV`, `Crypto.com Exchange` for the exchange's API, and, which `main` didn't have, one for each
  export of the exchange: `Crypto.com Exchange Trade History CSV`, `Crypto.com Exchange Order History CSV` and
  `Crypto.com Exchange Transactions CSV`. The exports give a trade and an order the same id as the API, so what several of
  them say is one trade. Staked coins are in an account `Crypto.com Exchange Staking`, and its rewards come from
  `Crypto.com Exchange Staking Rewards`. The trade history rounds a fee to eight decimals. A purchase or sale with cash is the cash account's own line
  and a claim on `Crypto.com`, and the crypto export's record of it shares the identifier `Crypto.com conversion`, so the
  two exports are one event. A conversion between coins is one trade, and a sweep of small balances one trade with a line
  for each coin. Money that names nobody waits on Unidentified. A `CRV*` name is passed on whole, and Curve's or PayPal's
  pattern sees through it; PayPal's takes one provider's prefix before `PAYPAL *`, so a card's `Crv*Paypal *Uber` meets
  PayPal's record also when Curve's file isn't there. The exchange's requests are signed JSON, its fee comes off the side of
  the trade in the fee's asset and goes to the exchange account's fee account, an order keeps every record and is what the
  newest says, and [an amount with more than 18 decimals](../../design/database/assets.md#amounts) leaves only its own item
  unread. A deposit from the app, or a withdrawal to it, is with
  `Crypto.com`, by what the exchange calls it, not by amount and time as `main` did; one from a blockchain address is from
  that address, so it never meets the app's record of a transfer to the exchange, which `main` matched. A withdrawal's
  fee comes off on top of its amount. Trades and orders are asked for as far back as deposits, page
  by page, and what the exchange holds of each coin now is asked for to check the balances.
- **Why the real balances differ:** the workbook and the CSVs overlap, and `main` booked a top-up the workbook gives, whose
  card acceptor is only a country, against an account named for the country beside the cash export's record of the same top-up,
  and kept many of the workbook's payments beside the CSV's, so the card held more than it did. It booked a payment in another
  currency as the card owing that currency; v2 has the card exchange its pounds for it. A row of nothing, a card checked for
  £0, moves nothing. The crypto export gives a lockup of CRO, a lock in a Supercharger and a staking reward twice,
  under two names (`CRO Lockup` and `CRO Stake`), in the same second and for the same amount: `main` counted both, so the
  app's CRO went far below nothing, and v2 skips the `Stake` row. The exchange's early transfers to and from the app name no
  network, and are with `Crypto.com` too, where `main` named an account for the address; so a withdrawal of bitcoin to the app,
  in a month no export of the app covers, is bitcoin the app holds.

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

### Two files that hold two halves: settled, not tried

- **`main`:** a `LegGroupRule` with `acrossFiles` pairs the halves of Revolut's exchanges, by the time and the wording.
- **v2:** [step 7 of matching](../../design/import-engine/matching.md#an-exchange-in-two-files), by the institution and the
  time.
- **To check:** whether the wording is needed as well, when somebody makes several exchanges within seconds.

### SQLite files: settled

- **`main`:** the strategy holds a query, whose result is read like a CSV. A column lists the rows each came from.
- **v2:** [the same](../../design/import-engine/strategies.md#sqlite-files), except that the strategy says which columns are
  keys. The query no longer has to put JSON together.

### Balances that leave something out: settled

- **`main`:** `omittedAssetsAreZero`: a coin that isn't in the list has a balance of zero.
- **v2:** `allBalances`, which says the same of a [record](../../design/database/reconciliation.md#checking-balances).

### Orders: settled

- **`main`:** stores an exchange's orders, and links trades to them.
- **v2:** [the same](../../design/import-engine/strategies.md#orders), with an `order` in place of lines.

## What gets harder

- **There is no word for what a row is.** "This is a fee" is one action on `main`. Here it is a line with two parts. The
  editor should offer such a line ready-made, and say in words what each rule does.
- **Every built-in strategy has to be written again:** 28 for files and 10 for APIs. They get shorter, but each needs the
  [balance comparison](../database/README.md#what-must-not-change) on real files.
- **What people changed themselves doesn't carry over.** Their own strategies have to be made again.
- **The engine has to be good enough.** There is no setting left to turn to when two records don't match.
