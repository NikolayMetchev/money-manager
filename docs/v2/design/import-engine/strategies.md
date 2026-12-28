# Strategies

Status: **for review**. Part of the [import engine design](README.md).

A strategy turns one kind of file, or one provider's API, into [import batches](batch.md). It is data, not code: a JSON
document that a person can edit in the app, save to a file and give to someone else.

**In the app, a strategy is a data class,** and `kotlinx.serialization` turns it into the JSON document and back. No code
holds a strategy, or a piece of one, as a string of JSON: the built-in strategies are values of the same classes. So the
compiler checks every field of a built-in one, a field is named in one place, and a strategy that is exported and imported
again is the same value.

**The main idea: a rule fills in a piece of a record.** The engine takes [import records](batch.md#the-model), so that is what
a rule's `then` looks like. There is no second vocabulary to learn or to translate.

```mermaid
flowchart LR
    F["<b>File</b>"] --> T["<b>Text rules</b><br/>PDFs only"] --> R["<b>Rows</b>"]
    F --> R
    A["<b>API</b><br/>requests"] --> I["<b>Items</b>"]
    R --> Q["<b>Rules</b><br/>if … then …"]
    I --> Q
    Q --> P["<b>Pieces</b><br/>of records"] -- "joined by key" --> B["<b>ImportBatch</b>"]
```

## An example

A bank's CSV has these columns: `Date`, `Type`, `Name`, `Amount`, `Balance`, `Reference`.

```json
{
  "name": "Example Bank CSV",
  "recognise": {
    "kind": "csv",
    "columns": ["Date", "Type", "Name", "Amount", "Balance", "Reference"]
  },
  "rules": [
    {
      "name": "Not settled yet",
      "if": [{ "value": "{Type}", "is": "PENDING" }],
      "then": { "skip": "The next export has it settled" }
    },
    {
      "name": "The bank's own charges",
      "if": [{ "value": "{Type}", "is": ["FEE", "CHARGE"] }],
      "then": { "lines": { "other": { "is": "fee", "feeOf": "own" } } }
    },
    {
      "name": "Everything",
      "then": {
        "time": { "read": "{Date}", "formats": ["dd/MM/yyyy"], "zone": "Europe/London" },
        "description": ["{Reference}", "{Name}", "{Type}"],
        "attributes": { "Type": "{Type}" },
        "lines": {
          "own": {
            "is": "own",
            "account": { "name": "Example Bank" },
            "asset": { "currency": "GBP" },
            "amount": "{Amount}"
          },
          "other": { "is": "claimed", "account": { "name": "{Name}" } },
          "balance": { "is": "balance", "account": { "name": "Example Bank" }, "amount": "{Balance}" }
        }
      }
    }
  ]
}
```

| Row | Gives |
|---|---|
| `PAYMENT, A Shop, -20.00` | Own −20.00, and a claim that A Shop received 20.00 |
| `FEE, , -5.00` | Own −5.00, and a fee of 5.00 |
| `PENDING, A Shop, -8.00` | Nothing |

The last rule also says that the other line is a claim about `{Name}`. For a fee that has no effect, because an earlier rule
has already said what that line is.

## Rules

**For each row, the rules are tried from top to bottom.** A rule applies if all of its conditions hold, or if it has none.

- **The first to fill in a part wins.** So a rule without an `if` at the end is the "else". Parts are filled in one by one:
  one rule can give a line its amount, and a later one its account.
- **A blank never fills anything in.** If `{Name}` is empty, a later rule can still give a name.
- **Nothing is overwritten.** A row's columns always hold what the file says. What a rule means can't depend on an earlier
  one having changed something.
- **`skip` ends it.** The row gives nothing, whatever other rules have said.

### What a rule can fill in

| Part | Holds | Of several rules |
|---|---|---|
| `time` | When it happened. A format without a time of day gives a date only. | The first |
| `description` | The source's own words | The first |
| `identifiers` | Ids of this event and no other, by type: `"Monzo transaction id": "{id}"` | All |
| `refundOf` | The same, for the purchase that this [refunds](../database/transactions.md#refunds) | All |
| `fillOf` | The order that this trade filled: `{ "Binance order number": "{orderId}" }` | The first |
| `attributes` | [Details for people](../database/attributes.md), by name | The first of each name |
| `lines` | The amounts, each under a name of the strategy's choosing | [The first of each part](#lines) |
| `void` | Why it didn't happen, such as a declined payment | The first |
| `gaps` | What the source says is [missing](../database/reconciliation.md#gaps) | All |
| `allBalances` | `true` if the balances in this record are [all that the account holds](../database/reconciliation.md#checking-balances) | The first |
| `payPeriod` | The days that the record pays for: a `payDay`, and the `month` or `week` that it states, or a `number` that may be either. `yearStart` is the day each year begins | The first |
| `account`, `person` | An account or a person by themselves, as when an API lists them | All |
| `order` | [An order by itself](#orders) | The first of each part |

Those are the parts of a record. Only three more are needed:

| | Does |
|---|---|
| `set` | Names a value, for later rules to use: `"set": { "payee": "ATM" }`, then `{payee}` |
| `record` | The [key](#rows-that-are-one-record) that joins rows into one record |
| `skip` | Leaves the row out, and says why |

## Values

Wherever a value is expected, it is one of these:

| Form | Example | Gives |
|---|---|---|
| Text, with columns in it | `"{Payee} {Reference}"`, `"GBP"` | The text. Blank if any of its columns is |
| The first that isn't blank | `["{Merchant}", "{Name}"]` | The merchant, or else the name |
| Patterns | `{ "read": "{Payee}", "cases": [{ "matches": "^CARD PAYMENT TO (.+?) ON\\b", "gives": "$1" }] }` | What the first matching case gives. Blank if none matches |
| A sum | `{ "sum": ["{Paid in}", "-{Paid out}"] }` | The total of those that aren't blank |
| A product | `{ "product": ["{traded_quantity}", "{traded_price}"] }` | Each multiplied by the others, blank if any is blank |

They can be put inside one another. In an API, a column is a path: `{merchant.name}`, `{owners[0].name}`, and `{labels[*]}`
for all of a list.

Names that start with `@` aren't columns. `{@file}` is the file's name. `{@accounts.id}` is the id of
[the account that was asked about](downloads.md#one-request-for-each-item).

**A value remembers where it was read.** Text made from two columns has two places, and a case has those of what it read. This
is how every name and code gets its [places](batch.md#the-model), without a strategy having to say anything.

**Two kinds of value need more than text:**

- **Times** have `formats`, tried in order, and a `zone`, which can come from a column too. An API's are `iso`, `seconds` and
  `milliseconds`. Where a statement prints only a day and a month, `yearFrom` names a date, such as the statement's, and the
  year is the latest that isn't after it. A time can also be used as text, say in an id, with `asDate`: it is then the date
  (`2026-01-31`), however the file prints it.
- **Amounts in pence** are written `{ "minor": "{amount}", "of": "{currency}" }`. The app knows how many decimals each
  currency has in ISO 4217: two, except for a short list. That list is part of reading the format, and isn't a list of
  currencies.

## Conditions

| | Holds if the value |
|---|---|
| `"is": "FEE"`, or a list | Is equal to it, or to one of them. These can have columns in them too: `"is": "{Currency}"` |
| `"matches": "^PAYM\\b"` | Fits the pattern |
| `"blank": true` | Is blank. So is a column that the file doesn't have, and an empty list or object |
| `"sign": "-"` | Is an amount below zero. With `"+"`, above |

`"not": true` turns any of them round.

All of a rule's conditions must hold. For "this or that", use a list, a pattern, or two rules. Because the first one wins, the
second rule does nothing if the first one applied.

## Lines

A line has a name, so that several rules can add to it. The name is only used inside the strategy.

```json
"lines": { "own": { "is": "own", "account": { "name": "Curve" }, "asset": { "currency": "GBP" }, "amount": "{Amount}" } }
```

| Part | Holds |
|---|---|
| `is` | `own`, `claimed`, `fee`, `balance`, `worth` or `total`: the [standing](batch.md#the-model) of the line |
| `account` | What the source says about it, below |
| `asset` | One or more of `currency`, `ticker`, `name`, `ids` for a provider's own codes: `{ "Kraken asset code": "{asset}" }`, and `sharedIds` for a code that it gives [beside an id](accounts.md#a-code-with-an-id). Left out, it is that of the row's first own line |
| `amount` | Above zero if the account receives it |
| `feeOf` | For a fee, the line whose account was charged |
| `exchanged` | `true` on both sides of a trade, below |
| `partOf`, `description` | It isn't a line but part of one: overtime within the gross pay. It becomes a [sub-leg](../database/transactions.md) |
| `figures`, `at`, `period` | What a line counts towards, which can be several; and for [balances, what an account is worth, and totals](../database/reconciliation.md#stated-figures) |

- **The sign is the direction.** There is nothing else that says whether money came in or went out. If a column says it, a
  rule chooses the sign:

  ```json
  [
    { "if": [{ "value": "{Direction}", "is": "OUT" }], "then": { "lines": { "own": { "amount": "-{Amount}" } } } },
    { "then": { "lines": { "own": { "is": "own", "amount": "{Amount}" } } } }
  ]
  ```

- **A claim or a fee can leave out its amount.** It then gets what makes the row add up to zero in its asset. Only one line
  of each asset can do this, and none can if the row has a gap: then nobody knows how much arrived.
- **A line of zero, or with no amount, isn't there.** So a fee column needs no condition for the rows without a fee.
- **Both sides of a trade are marked `exchanged`.** Anything else has to [add up to
  zero](../database/transactions.md#rules), so a forgotten fee is noticed.
- **They are put in the order the money moved:** first those that give, then those that receive. With a third account involved
  that isn't enough, and `order` at the top of the strategy lists the lines' names: `"order": ["card", "in", "out", "shop"]`.

### Accounts

| Part | Example |
|---|---|
| `name` | `"{Merchant}"` |
| `bank` | `{ "country": "GB", "code": "{Sort code}", "number": "{Account number}" }`, without `code` when the source writes the number alone |
| `iban`, `cardLastFour` | `"{IBAN}"` |
| `ids` | `{ "Monzo account id": "{account_id}" }`, for a provider's own |
| `sharedIds` | The same, where [several accounts can have one](accounts.md#identifiers) |
| `owner` | A person, with a `name` and `ids` |
| `through` | `["CRV\\*(.+)"]`: how others write that money [goes through this account](accounts.md#accounts-that-money-passes-through). Only for the source's own |

`"account": "chosen"` means that the file doesn't say, and the app asks which account it is for.

**A claim about nobody has no account.** "PAYMENT RECEIVED" isn't a name, so the strategy doesn't give it as one: the
line is a claim with no account. The engine [finds the other side](matching.md), or shows that it is missing. Only a
[gap](../database/reconciliation.md#gaps) lets a record have no line but its own.

## Rows that are one record

Usually each row is a record. Rows with the same `record` key are one:

| Source | Key |
|---|---|
| A trade with a row for each coin and its fee | `"{Order number}"` |
| A payslip, with a row for each thing on it | `"{employer} {employee number} {pay date}"` |
| A ledger, and the list of deposits that has the blockchain's id for each | `"{refid}"`, in both |
| A currency conversion, a row for each currency in the same second | `"{Date} {Time} {Time zone} conversion"`, on the conversion rows only |
| A staking reward, and the gas paid to claim it, whose row names the reward's as its parent | `["{Parent ID}", "{ID}"]` |
| A list of balances, with an item for each coin | `"balances"` |
| Rows a few seconds apart | `{ "key": "{Type}", "within": 5 }`, in seconds |

- **The first row to say something wins,** as with rules. Lines, identifiers and gaps are all kept.
- **A row can have no lines of its own.** The list of deposits only adds an identifier to what the ledger says.
- **`partOf` can name a line of another row.** An earning is part of the gross pay, wherever that is printed.
- **The rows must agree on whether it happened.** If some are void and others not, the record is refused and reported.

Keys join rows of one source only. Records from different files are joined by the engine, for which they need an
[identifier](matching.md#steps). The two halves of an exchange in two files are the exception: each is a line marked
`exchanged` with nothing on the other side, and [the engine joins them](matching.md#an-exchange-in-two-files).

## Orders

Where an API lists [orders](../database/orders.md), an item gives an `order` instead of lines:

```json
"order": {
  "number": { "Binance order number": "{orderId}" },
  "account": { "name": "Binance" },
  "placed": { "read": "{time}", "formats": ["milliseconds"] },
  "side": { "read": "{side}", "cases": [{ "matches": "^BUY$", "gives": "buy" }, { "matches": "^SELL$", "gives": "sell" }] },
  "asset": { "ids": { "Binance asset code": "{@pairs.baseAsset}" } },
  "against": { "ids": { "Binance asset code": "{@pairs.quoteAsset}" } },
  "state": { "read": "{status}", "cases": [
    { "matches": "^NEW$", "gives": "open" }, { "matches": "^PARTIALLY_FILLED$", "gives": "partly filled" },
    { "matches": "^FILLED$", "gives": "filled" }, { "matches": "^REJECTED$", "gives": "rejected" },
    { "matches": "^(CANCELED|EXPIRED)$", "gives": "cancelled" }] },
  "quantity": "{origQty}",
  "limit": "{price}"
}
```

`state` is one of `open`, `filled`, `partly filled`, `cancelled` and `rejected`. `quantityAgainst` is for an order that says
how much to spend, and a blank or zero `limit` means any price. The item's `attributes`, such as the order's type or the price it was
filled at on average, are kept with the order.

## Recognising a file

```json
"recognise": {
  "kind": "csv",
  "columns": ["Date", "Merchant", "Amount"],
  "optional": ["Notes"],
  "if": [{ "value": "{@file}", "matches": "^card_transactions" }]
}
```

- **`kind`** is `csv`, `excel`, `qif`, `ofx`, `pdf` or [`sqlite`](#sqlite-files). An Excel file can name its `sheet`. A
  strategy reads every sheet it fits, and the file's other sheets are kept as they are.
- **A QIF or OFX file is a sheet of fixed columns,** so its strategy names columns like any other. QIF: `Date`, `Amount`,
  `Payee`, `Memo`, `Category`, `Transfer Account`, `Check Number`, `Cleared`, `Account`, a row per transaction or per split.
  OFX: `Date`, `Time`, `UTC Offset` (its posting time, split), `User Date`, `Amount`, `Type`, `FITID`, `Reference`,
  `Check Number`, `Name`, `Memo`, `Currency`, `Original Currency`, `Exchange Rate`, `Account ID`, `Bank ID`, `Account Type`,
  `Institution`, a row per transaction of every statement in the file.
- **It must have all of `columns`,** and none that is in neither list. A new column in an export may mean something, so it is
  better to notice it than to ignore it.
- **Each condition in `if` must hold for at least one row.**
- **The row that has the columns is the heading,** even if it isn't the first.
- **If several strategies fit, the app asks.** A strategy never has a priority. If two often fit the same files, one of them
  lacks a condition.

## PDFs

A PDF is [lines of text](../database/content.md#pdf-text), not rows. Text rules make the rows. They are rules like any other,
with two words of their own:

```json
"text": [
  { "name": "Statement date",
    "then": { "capture": "^Statement date +(?<statementDate>\\d\\d/\\d\\d/\\d\\d)$", "row": "every" } },
  { "name": "Payment",
    "then": { "capture": "^(?<day>\\d\\d \\w{3}) +(?<payee>.+?) {2,}(?<amount>[\\d,]+\\.\\d\\d)$", "row": "new" } },
  { "name": "Credit",
    "then": { "capture": "^(?<credit>CR)$", "row": "same" } }
]
```

| `row` | What the capture's named groups belong to |
|---|---|
| `new` | A new row, which starts at this line |
| `same` | The row above |
| `every` | All rows of the file, or of the document that the line is in |
| `document` | All rows of another document, which begins at this line. What `every` gave starts again |

- **A rule applies if its capture fits the line.** Several can fit one line: a payslip prints an earning and a deduction side
  by side, which are two rows.
- **`if` and `set` work as in other rules,** and see what has been captured so far. `{@text}`, `{@page}` and `{@line}` are the
  line itself.
- **Then the ordinary rules run over the rows,** and can't tell that they came from a PDF.

Text rules also work on lines above the heading of a CSV, where banks put the sort code and the account number.

**How the lines are read.** A page that holds its text is read as it is (`parsed`, by pdfium); a scanned page is read by OCR
(`ocr`, by Tesseract), and read again with another layout if no strategy fits what it gave. Each line keeps its box on the
page, in hundredths of a point from the top left. A page a person typed (`typed`, no tool, no box) is read in its place, so a
page nothing could read, or read wrongly, is still imported, and a PDF nothing can read at all is imported from what was typed.
A page that was typed as pay (it begins with `Typed pay`) is read by the `Typed pay` strategy, whatever reads the other
pages, and its rows are a second sheet. It can hold several documents, one after another.
What was read, and the cell each value came from, are kept with the file ([PDF text](../database/content.md#pdf-text)).

**The PDF's sheet.** The rows the text rules make are the PDF's one sheet: a column for each name captured or set, in the
order first seen, those of `every` last, and no heading row. A column nothing captured isn't there.

**Recognising a PDF.** `columns` are names the text rules capture, not a heading: a strategy fits a PDF if its text rules
capture all of them, and each of `if` holds for some row (for what `every` captured, if they made no row). A PDF strategy
needs text rules, and `columns` or `if`, or it would fit every PDF.


## SQLite files

GnuCash, or another Money Manager database, is a file of tables. The strategy has a query, and its result is the rows:

```json
"recognise": { "kind": "sqlite", "tables": ["accounts", "splits", "transactions"] },
"query": "SELECT s.guid AS split, t.guid AS tx, decimal_ratio(s.value_num, s.value_denom) AS amount FROM splits s JOIN transactions t ON t.guid = s.tx_guid",
"rowsFrom": { "splits": { "guid": "{split}" }, "transactions": { "guid": "{tx}" } }
```

- **It is one `SELECT`,** run on a copy that can't be written to.
- **`rowsFrom` says which rows of which tables each came from,** by key. A table can have one key mapping or a list of key
  mappings for a joined result. So "why?" leads to [the original rows](../database/content.md#sqlite-files).
- **`decimal_ratio` divides exactly,** as some programs store an amount as two whole numbers.
- **The ordinary rules run over the result,** and can't tell that it came from a database.
- **A file is the strategy's if it has the tables, the query runs on it, and each of `if` holds for a row of the result.** A
  query the file's tables can't answer means it is some other program's file.
- **A database written in WAL mode is read too,** as the bytes stored are what was checkpointed.


## Institution

`"institution": "Santander"` says whose files these are. Several strategies can have the same one, such as a bank's CSV and
its PDF. The engine uses it for two things: what [a name means](accounts.md#one-name-at-two-institutions) in that
institution's files, and the [two halves of an exchange](matching.md#an-exchange-in-two-files). A strategy for a general
format, such as QIF, has none.

## Settings

`"settings": { "matchingWindow": 5 }` is the only [setting](matching.md#settings) there is. `"comparison": "Koinly"` says
that its files are [comparison sources](../database/reconciliation.md#comparison-sources): they are compared with our
accounts, and not counted.

## What a strategy can't do

| It can't | Because |
|---|---|
| See the database, or use an id from it | The same file would be read differently on another computer, and the strategy couldn't be shared |
| Say how its records match, or with what | [The engine decides](README.md#alternatives-rejected) |
| Say that a wording means one of our accounts | That is a [name](../database/entities.md#names) of the account, and holds for every source |
| Split another provider's names, such as `PAYPAL *UBER` | Every card would have to repeat it. PayPal's own strategy says it once, and [the engine does it](accounts.md#accounts-that-money-passes-through) |
| Decide what a missing fee is | It is a gap, and a person fills it in |
| Run code | What can't be expressed shows what the format lacks, and is then added for every strategy |

## Checking a strategy

Before it is saved, the app refuses a strategy with a field it doesn't know, a pattern that isn't valid, a column that the
file can't have, or a line that has no `is`. **An unknown field is never ignored,** as it would be a rule that silently does
nothing.

The editor shows the records that the strategy makes from a real file as it is edited. For each part, it can show which rule
gave it. That is always one rule, because nothing is overwritten.

[What a strategy must get right](batch.md#what-a-strategy-must-get-right) can be tested with the strategy and a sample file,
without a database.

## Tried on real formats

The format was tried on 12 sources by a small throwaway program, with a few made-up rows each and not every wording: Wise,
Binance, PayPal, Curve, Koinly, Santander, and the APIs of Monzo, Starling, Kraken and Binance, an American Express PDF and a
payslip. Each could be expressed, and gave the lines it should. Two rules above came from what went wrong: joined rows have to
keep all of their identifiers, and a description must not stand in for a name.

The examples on this page were run in the same way.

### Trial on the hard sources

The first pass used saved tabular readings from real imports. The follow-up read the original Drive exports and saved
provider responses. Row counts include overlapping exports.

| Source | Readings and rows | Representation to exercise |
|---|---:|---|
| Revolut CSV | 5, 615 | A completed exchange row is a signed own line in its currency. Keep the exchange marker, timestamp and explicit fee. The matcher joins the separate currency files. |
| Bybit Funding, Spot and Unified CSVs | 4, 25 | Keep each ledger's own account and the signed amount. The Spot reading has an account UID and a wallet balance. Treat those as account and stated-balance evidence. A UID cannot group trades. |
| Crypto.com crypto, fiat, card CSV and card Excel | 66, 30,873 | Crypto rows can express both sides with `To Amount` and `To Currency`. Its native appraisal columns do not move money. Keep the card and fiat records distinct when linking funding and spend. |
| GnuCash | 1, 5,823 | Keep the transaction and all linked splits, posting quantities in each account's asset. Use the split keys for evidence and keep split quantity separate from its value in the transaction currency. |

The staged GnuCash export had 5,747 rows with two split references and 76 rows with one. Every single-split row named the
synthetic clearing account. The v2 query can emit postings directly and group by transaction key, avoiding those synthetic
movements. Its provenance must allow one output row to point to
several originating rows in the same table, since queries can also emit a row per transaction. In the original SQLite snapshot, all 5,785 transactions balanced when their signed split values were summed as exact
ratios. Every split quantity had a finite decimal representation. The snapshot includes both wallet accounts and income,
expense and equity accounts. Preserve both the signed quantity and the transaction-currency value through the query.

All four original Bybit CSVs had a preamble before the 25 data rows. Keep the account-identifying preamble available
to the text rules when locating the heading. The original Crypto.com export collection included 2,356 crypto rows with
both currency sides. The saved Crypto.com Exchange responses also carry order and fill identifiers, quantities and prices.
The staged Bybit execution responses had no fill records with both order and execution IDs in this sample.
Production batch validation belongs with the relevant source implementations.

### Statement holders in the source-format trial

The real ledger had real imports under 26 file strategy names. The holder check needs provenance outside the transaction
rows as well. The Wise API strategy already reads the holder ID from the enclosing profile. Wise card export readings had 53 populated card-holder cells. These may name an authorised cardholder and must be kept
distinct from proof of account ownership.
Payslip employee details come from a document header. For the other statement formats, verify the original header or
response before filling the account's owner. A filename, bank name, counterparty or account chosen at import supplies no
holder evidence.

The original Drive archive provided 409 readable files across 17 source folders. All 195 American Express PDFs had a
`Prepared For` label. Capture it as statement-holder evidence tied to the header. All 25 Barclaycard OFX files exposed an
account identifier in the statement header and none exposed a `NAME` field there. Transaction-level merchant names cannot
fill the holder field. This leaves the exhaustive holder matrix and source formats absent from this collection open.

## Alternatives rejected

**Actions with meanings of their own,** such as "charge a fee", "flip", "pass through" or "this is a trade". Each is easy to
read alone. But every new kind of source then needs a new one, and how they combine has to be learned and tested. Fees,
trades and payments through other accounts are all just lines.

**Separate formats for files and APIs.** Each would be a little shorter. But they would be the same rules written twice, and
drift apart.

**Nested rules,** with an `else` in each. They can say everything. But the 24 wordings of a Santander statement would be 24
levels deep. Both "the first wins" and a list of cases stay flat.

**Rules that change the row.** It is sometimes convenient to swap two columns, then go on as if the file had been like that.
But a rule can then only be understood by following all those before it, and where a value was read is lost.

**A script.** It could do anything. But people couldn't edit it in a form, running someone else's would be a risk, and nobody
would notice when two strategies solve the same thing differently.
