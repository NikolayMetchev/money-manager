# The strategy editor

Status: **for review**. Part of the [UI design](README.md), and the page of one strategy in [Set-up](setup.md).

## What it answers

**What does the app make of this file, and why?** And for someone who makes it do something else: what changes, if I change
this?

Most people never open it. It is reached when something is wrong or new: a file that nothing recognises, a row that is read
badly, a bank that changed its export. So it starts from a real file, and never from an empty form.

**There is one editor,** for every kind of [strategy](../import-engine/strategies.md): CSV, Excel, QIF, OFX, PDF, SQLite and
APIs. The kinds differ only in where the rows come from. From the rules on, they are the same.

```mermaid
flowchart LR
    S["<b>The sample</b><br/>rows, lines,<br/>tables or responses"] --> R["<b>The rules</b><br/>if … then …"] --> P["<b>The records</b><br/>what a row becomes"]
    P -. "which rule gave this?" .-> R
    R -. "which rows does it change?" .-> S
```

## What it shows

### The three things

The row, the rules, and the record that they make of it are in view together. Choosing a row shows its record. Choosing a
rule marks the rows that it applies to.

```
┌ ‹  Example Bank CSV                 Tried on: example-2026-06.csv ▾    As text   Cancel  [ Save ] ┐
│ 42 rows: 41 records, 1 left out. Every row is read.            Since saved: 2 records change  ›   │
│                                                                                                   │
│  Which files   Rules   Lines order   About                                                        │
│                                                                                                   │
│ Rows            All 42 ▾   │ Rules                           │ Row 1 becomes                      │
│  Date   Type    Amount     │ ① Not settled yet               │ 30 June 2026                     ③ │
│ ▌30/06  PAYMENT  -8.40  ●  │   If Type is PENDING            │ "Corner Shop"                    ③ │
│  29/06  FEE      -5.00  ●  │   Leave the row out             │                                    │
│  27/06  PENDING  -8.00  ○  │   Because "The next export …"   │ Example Bank     −8.40 GBP       ③ │
│  26/06  PAYMENT 2480.00 ●  │                                 │   this account                     │
│  …                         │ ② The bank's own charges      ▸ │ Corner Shop      +8.40 GBP       ③ │
│                            │                                 │   the other side                   │
│ ○ left out  ● read         │ ③ Everything                  ▾ │ Balance          2,140.18 GBP    ③ │
│ ▲ can't be read            │   Time     {Date} dd/MM/yyyy    │                                    │
│ ◆ changed since saved      │   Description  {Reference},     │ Type: PAYMENT                    ③ │
│                            │     else {Name}, else {Type}    │                                    │
│                            │   This account  {Amount} GBP    │                                    │
│                            │   Other side    {Name}          │                                    │
│                            │   Balance       {Balance}       │                                    │
│                            │ [ Add a rule ]                  │                                    │
└────────────────────────────┴─────────────────────────────────┴────────────────────────────────────┘
```

- **The sample is real.** It is a file or download that the database has, or one that is chosen from the computer and tried
  without adding it. The editor changes nothing but the strategy.
- **The verdict is the line at the top,** always over the whole sample: how many rows there are, how many records, how many
  are left out, and how many can't be read. Each number is a filter of the rows.
- **The sections** are the parts of the [format](#where-each-part-is-edited) that the kind of strategy has.

| Kind | Sections |
|---|---|
| CSV, Excel, QIF, OFX | Which files, [Lines above the heading](#pdfs), Rules, Lines order, About |
| PDF | Which files, [Text](#pdfs), Rules, Lines order, About |
| SQLite | Which files, [Query](#sqlite-files), Rules, Lines order, About |
| API | [Server](#an-api), [Requests](#an-api), Lines order, About. The rules are under each request |

### A row

A row is shown as it is in the file, under its columns, with its place. The cells that the record used are marked, and
pointing at a part of the record marks its cells.

- **A row that is one record with others** shows them all, joined, with the key that joined them.
- **A row that can't be read** says why, in place of a record: "It has no time", `"31/13/2026" fits none of the time's formats`.
- **A row that is left out** names the rule, and the reason it gives.
- **A row that no rule gives any lines** says so.
- **A cell can be used.** Its "Use" offers "Make a condition of this", "Add a rule for rows like this", "Read this as a date"
  with the formats that fit the column, and "Use a part of it", where the part is selected and becomes the description, the
  other side's name or a detail, by a [pattern](#values) with the selection as its example. They change the chosen rule, or
  where none is chosen, a rule that always applies.

### Rules

**One list of rules, the same everywhere.** It is used for a file's rules, for a PDF's text rules and for each request of an
API.

- **A rule is a card** with its number, its name, "If" and "Then". It is shown in one line of each until it is opened, and
  stays open while something in it is missing.
- **It can be** added, named, copied, moved up and down, and removed. The order [has a
  meaning](../import-engine/strategies.md#rules), so it is never changed for the person.
- **Each says what it does on this file:** "applies to 3 rows". **One that does nothing stands out:** "applies to no row", or
  "earlier rules always say this first".
- **"Then" offers only what is left to add,** and only what the place allows: a text rule captures and sets, the others fill in
  records.
- **A rule can be made from a row.** "Add a rule for rows like this" starts with a condition on the cell that was chosen. It
  is put before the first rule that always applies, so that it can say something first.

| Part of a rule | Says in the editor |
|---|---|
| `time` | When it happened |
| `description` | Description |
| `identifiers` | Its id |
| `refundOf` | Refunds the purchase with id |
| `fillOf` | Fills the order |
| `attributes` | A detail |
| `lines` | An amount: see [below](#amounts-accounts-and-assets) |
| `void` | Didn't happen, because |
| `gaps` | Something is missing |
| `allBalances` | These balances are all that it holds |
| `account`, `person` | An account or a person, by itself |
| `order` | An order |
| `set` | Remember as |
| `record` | Rows are one record if they share, and are at most … seconds apart |
| `skip` | Leave the row out, because |
| `capture`, `row` | Text rules: see [PDFs](#pdfs) |

### Values

**One control for every value,** whether it is an amount, a name, an account number or a query parameter.

It shows the value in one line, with columns as chips. Opened, it offers the [forms](../import-engine/strategies.md#values):

```
│ Other side's name    {Merchant}, else {Name}                                     ▾   │
│                                                                                      │
│   ● The first that isn't blank     1  {Merchant}                               ▸  ✕  │
│   ○ Text                           2  By pattern, from {Name}                  ▾  ✕  │
│   ○ By pattern                        ^CARD PAYMENT TO (.+?) ON\b    gives $1        │
│   ○ Added up                          ^ATM\b                         gives Cash      │
│   ○ Multiplied                        + Add a case                                   │
│   ○ In pence or cents              + Add another                                     │
│                                                                                      │
│   On row 1: "Corner Shop", from Merchant                                             │
```

| Form | Is edited as |
|---|---|
| Text with columns | A text box. Typing `{` lists the columns, and the names that the reader knows, such as the file's name |
| The first that isn't blank | A list of values, in order |
| By pattern | The value to read, and cases: a pattern and what it gives. A case that fits the chosen row is marked |
| Added up, multiplied | A list of values |
| In pence or cents | The amount, and the value that says the currency |
| A time | The value to read, the formats in order, the zone, and if the year isn't printed, the date to take it from and when the year begins |

- **Values go inside one another,** and open in place.
- **Every value shows what it gives** on the chosen row, and where it took it from.
- **A format is suggested.** For a date, the editor lists those that fit every value of the column, such as "`dd/MM/yyyy`, fits
  all 42". Where both day first and month first fit, it says so, and a person chooses.
- **A pattern can be made from examples.** Selecting part of a value writes the pattern, which is then shown and can be edited.
  A pattern that isn't valid says why, under itself.
- **In an API a column is a path.** `{` lists the fields of the sample's items, and a field can also be chosen by pointing at it
  in a response.

### Conditions

**One control for every "if":** of a rule, of recognising a file, of asking a request, of whether it worked, and of passing a
window over.

```
│ If   [ {Type}            ▾ ]  [ is one of     ▾ ]  [ FEE ] [ CHARGE ] [ + ]         ✕   │
│ and  [ {Amount}          ▾ ]  [ is below zero ▾ ]                                   ✕   │
│ + Add a condition                                              Holds for 3 of 42 rows   │
```

- **The tests** are: is (one value or one of several), fits the pattern, is blank, is above zero, is below zero. Each has
  "not".
- **All conditions of a rule must hold.** For "this or that" there is a list, a pattern or a second rule, and the control says
  so under "+ Add".

### Amounts, accounts and assets

A line is added as "This account", "The other side", "A fee", "A balance", "What it is worth" or "A total". Each asks for what
it can hold, and the rest is under "More".

| Line | Asks first | Under "More" |
|---|---|---|
| This account | Account, asset, amount | Exchanged, part of, description, figure |
| The other side | Account, amount | Asset, exchanged, part of, description, figure |
| A fee | Amount, whose fee it is | Account, asset, part of, description, figure |
| A balance, a worth | Account, amount | Asset, when it held, figure |
| A total | Figure, amount, its period | Account, asset |

- **A line has a name,** which the editor gives by itself, so that several rules can add to one line. It is shown only when
  there is more than one of a kind, and can be changed.
- **An account is "Chosen when the file is added", or what the source says:** name, bank (country, code, number), IBAN, last
  four digits of a card, the provider's ids (its own, or shared by several accounts), owner, and how others write that money
  goes through it.
- **An asset is** a currency, a ticker, a name, or a provider's ids. Left empty, it says "as this account's".
- **The sign is the direction.** Where an amount is shown, the editor says "money in" or "money out" for the chosen row. "Turn
  the sign round" puts `-` in front.
- **A strategy never names one of our accounts.** The account control has a name, never a picker of accounts. That a name
  means an account of ours is said on the [account](accounts.md), and holds for every source.
- **An order** asks for its number and type, account, when it was placed, side, asset, the asset it is paid in, state, quantity
  (of either asset) and limit.

### The record

What the chosen row becomes, in the same words as a [transaction](transactions.md): the date, the description, each amount with
its account and asset, balances and totals apart, then ids, details, what is missing and why it didn't happen. An account or
person by themselves, and an order, are shown the same way.

- **Every part has the number of the rule that gave it.** It is always one, as nothing is overwritten. Choosing the number goes
  to the rule, and choosing a rule marks the parts that it gave, here and in the rules' lines.
- **A part that no cell gave** says "set by the strategy".
- **An amount that was worked out,** to make the row add up, says so, and from which amounts.
- **A part that could have come from a later rule too** says nothing about it. What a rule didn't get to is shown on the rule:
  "rule 3 says this first for 3 rows".

It shows what the source says, and not what the database would make of it: which account a name is, or which payment it
matches. For that there is ["See what it would add"](#what-can-be-done).

### What a change does

**Every change shows at once which records become different, over the whole sample.** The line at the top counts them, the rows
are marked with `◆`, and the count opens the list:

```
│ Since saved: 14 records change, 1 row can't be read any more                               ✕  │
│                                                                                               │
│ ▾ 12 descriptions        CARD PAYMENT TO CORNER SHOP → CORNER SHOP                            │
│       Row 1    30 June    CARD PAYMENT TO CORNER SHOP → CORNER SHOP                           │
│       11 more                                                                                 │
│ ▸ 2 amounts              −5.00 GBP, the other side → −5.00 GBP, a fee                         │
│ ▸ 1 row can't be read    "" isn't an amount                                                   │
│                                                                                               │
│ Compared with: ● the saved strategy   ○ before the last change         [ Check all 24 files ] │
```

- **Changes that are alike are one line with an example,** as in [reading again](sources.md#reading-again). Records that appear
  or disappear are named so.
- **Choosing one shows the row with both records,** the old one struck through where they differ.
- **A change that loses something comes first:** rows that can't be read any more, then records that disappear.
- **"Check all its files"** tries the strategy on every file that was read with it, or downloaded by it, and gives the same
  list by file. A change that suits this month often breaks an old year, so it is offered before saving. Saving doesn't need
  it.

### Which files

```
│ Which files                                                                                      │
│                                                                                                  │
│ Kind            CSV ▾                                                                            │
│ Must have       Date · Type · Name · Amount · Balance · Reference                 [ + Column ]   │
│ May have        Notes                                                             [ + Column ]   │
│ And             {@file} fits ^example-                             Holds for this file           │
│                 + Add a condition                                                                │
│                                                                                                  │
│ This file          fits                                                                          │
│ Other strategies   none fits it                                                                  │
│ Other files        also fits 3 files that are read with Another Bank CSV                       › │
```

- **"Must have" and "May have"** are chosen from the sample's heading. A column in the file that is in neither is listed, with
  "Add to May have".
- **An Excel strategy can name its sheet, a SQLite one its tables.** A PDF's columns are the names that its [text
  rules](#pdfs) capture.
- **It says whether the sample fits, and if not what is missing,** as for a [file that nothing
  recognises](sources.md#when-nothing-recognises-a-file).
- **It says what else fits.** Two strategies that fit one file make the app ask every time, and there is no priority, so the
  answer is one more condition.

### PDFs

The page of the PDF, its lines and the rows that were made of them are three views of one sample.

```
┌ Text                        │ Lines of page 1                             │ Row 1                ┐
│ ① Statement date          ▾ │     EXAMPLE CARD                            │ statementDate        │
│    Capture                  │  ①  Statement date        28/06/26          │   28/06/26           │
│    ^Statement date +(?<sta… │     Date      Description         Amount    │ day     02 Jun       │
│    Belongs to every row     │  ②▌ 02 Jun    CORNER SHOP           8.40    │ payee   CORNER SHOP  │
│                             │  ②  14 Jun    PAYMENT RECEIVED    380.15    │ amount  8.40         │
│ ② Payment                 ▸ │  ③           CR                             │                      │
│                             │  ?  21 Jun    HOTEL BRISTOL 47.30           │                      │
│ ③ Credit                  ▸ │                                             │                      │
│                             │                                             │                      │
│ [ Add a rule ]              │ ? 1 line with an amount is caught by no rule│                      │
└─────────────────────────────┴─────────────────────────────────────────────┴──────────────────────┘
```

- **Each line shows the rules that fit it.** The captured parts are marked in it.
- **"Make a rule from this line"** is how a text rule is written: select each part and name it (date, payee, amount), and say
  whether the line starts a row, continues the one above, or holds something for every row. The pattern is written, and can
  be edited.
- **Lines that have an amount and that no rule catches are counted,** as a missed payment is the usual mistake.
- **`{@text}`, `{@page}` and `{@line}`** can be used in a text rule's conditions.
- **The page is drawn beside the lines** where there is room, with the chosen line marked. A line says if it was parsed, read by
  OCR or typed.
- **The same rules work on lines above a table's heading,** where banks put the account number. There the section is "Lines
  above the heading".
- **The rules that follow read the rows** like any other: their columns are what was captured.

### SQLite files

| Part | Holds |
|---|---|
| Tables | The file's tables, their columns and first rows. Choosing some makes `recognise.tables` |
| Query | The one `SELECT`. It is run when asked, and shows its rows or SQLite's message |
| Where a row came from | For each table: its key, and the column of the result that holds it (`rowsFrom`) |

The result is the sample's rows, and everything else is as for a table. The editor says if a row of the result names no row of
a table, as "why?" then can't lead back to it.

### An API

**The sample is what the provider answered.** It is a download that the database has, a download file, or a [try](#trying-the-server)
made here. The rules run over the kept responses, so correcting one needs no new download.

```
┌ Server   Requests   Lines order   About                                    Sample: 1 July ▾      ┐
│ Requests                       │ payments                                │ Item 1 of 214         │
│  accounts              2 items │ GET /payments  for each account         │ {                     │
│ ▌payments            214 items │   account_id  {@accounts.id}            │   "id": "p_1042",     │
│  details               2 items │ Items      payments                     │   "amount": -840,     │
│ + Add a request                │ Ask if     (always)                     │   "currency": "GBP",  │
│                                │ Pages      by token {next}, as cursor ▸ │   …                   │
│                                │ Dates      since … before, 90 days    ▸ │ }                     │
│                                │ Worked if  (the server says so)         │                       │
│                                │ Kept  ●    Signed  ●                    │ becomes               │
│                                │                                         │  1 July   Corner Shop │
│                                │ Rules                                   │  −8.40 GBP          ② │
│                                │  ① Declined           ▸                 │                       │
│                                │  ② Everything         ▸                 │                       │
└────────────────────────────────┴─────────────────────────────────────────┴───────────────────────┘
```

**Server** says how to talk to the provider. None of it is about money, and none of it is a secret.

| Part | Holds |
|---|---|
| Address | `url` |
| Proof | None, a token, a token exchanged for an id and a secret, signed requests, or a signed document (JWT). Choosing one shows its fields |
| Token | The secret's name, header, prefix, and "sign this first" (key, header, signature header) |
| Exchanged | Address, names of id and secret, form fields, where the token and its lifetime are in the answer |
| Signed | Algorithm, names of key and secret, how the secret is written, what is signed (text, or a hash of parts, in order), how the signature is written, what is added before signing and where, where the signature goes, the server's clock |
| Signed document | Algorithm, names of key and secret, header and claims |
| Pace | Least time between requests, which answers mean "too many", how long to wait, how often to try |
| Sending | Headers for every request, JSON body and the field for parameters, parameters as a form |
| For the person | The page where a key is made, and the steps |

What a template can read, such as `{@millis}` or `{@body}`, is listed where it is typed, each with what it is.

**A request** has a name, method and path, earlier paths, query parameters and form fields (each a [value](#values)), "once for
each item of" another request, a [condition](#conditions) on which of those, where the items are, its rules, pages, dates, when
it worked, and whether its responses are kept and whether it is signed.

- **Requests are in the order they are asked,** and can be moved. One can only depend on one above it.
- **Renaming a request** renames it wherever it is named. Responses kept under the old name are no longer read.
- **Pages and dates are chosen by kind,** and show only the fields of that kind. Under each, a sentence says what will happen,
  with the first two addresses: "The first download asks for 2,000 days, in 23 windows of 90."

### Trying the server

"Try" sends **one page of each request,** for the first item where it is asked once for each, and for the newest window.
Nothing is stored, and no record is made.

- **The secrets** are those of a connection that the database has, or are typed for this try and kept in memory only.
- **It says where they will be sent** before the first request: "Your key for Example Bank will be sent to api.bank.example".
- **Each request shows** its address, its headers, the text that was signed and the answer. Where a secret is, it shows its
  name, never its value. The answer is shown as items, and as it came.
- **A refusal shows the server's message,** and which of `ok` didn't hold.

### Connections

The Server section lists the connections that use the strategy, with the last download of each, and leads to their
[page](setup.md). Adding one, giving it its secrets and downloading are done there, and nowhere in the editor.

**Secrets are only sent to the servers that they were given for.** If a change, or a strategy from someone else, makes a
connection ask another server, the next download says so and asks first. (This is [question
47](../../decisions.md#undecided).)

### About

The name, the institution, the program that the files are compared as (`comparison`), how many business days apart two records
may be matched (`matchingWindow`), and what uses it: "Read 24 files. 1 connection".

### Lines order

Lines are put in the order in which money moves: those that give, then those that receive. The section lists the lines' names,
and only matters where a record has [a third account](../import-engine/strategies.md#lines). It is empty until a person drags
a line there.

### Where each part is edited

Every part of the format can be edited, and nothing else exists.

| Format | Where |
|---|---|
| `name`, `institution`, `comparison`, `settings.matchingWindow` | About |
| `recognise`: `kind`, `columns`, `optional`, `if`, `sheet`, `tables` | [Which files](#which-files) |
| `text`, with `capture` and `row` | [Text](#pdfs) |
| `query`, `rowsFrom` | [Query](#sqlite-files) |
| `rules`, and each part of `then` | [Rules](#rules) |
| `order` | [Lines order](#lines-order) |
| `api`: `url`, `auth`, `pace`, `headers`, `connect`, `json`, `formParameters` | [Server](#an-api) |
| `requests`: all of each, with `paging` and `window` | [Requests](#an-api) |

**"As text" shows the strategy's file,** and lets it be edited, copied or pasted over. It is the same strategy: going back to
the form shows it. Text that isn't a strategy stays, with what is wrong and at which line, and the form waits.

### Making one from a file

"Make a strategy from this file" on an [unrecognised file](sources.md#when-nothing-recognises-a-file), or "Add a strategy" in
Set-up, which asks for a sample first: a file of the computer, which isn't added, or "one for an API". The name is taken from
the file's and can be typed. Where a file only has new columns, both offer to allow them.

```mermaid
flowchart TD
    F["A file"] --> N{"Is a strategy near?"}
    N -- "only new columns" --> A["<b>Allow them</b><br/>in that strategy"]
    N -- "some columns differ" --> C["<b>Start from a copy</b><br/>of it"]
    N -- "none" --> G["<b>Start from a guess</b>"]
    A --> E["The editor,<br/>with the file"]
    C --> E
    G --> E
```

- **"Only new columns" is offered first,** as it is the usual case of a bank that changed its export: the columns are added to
  "May have", and nothing else changes.
- **The guess has** the kind and columns, and one rule, "Everything", with the date and its format, the amount, the
  description, the other side's name, a balance if a column adds up as one, and a currency from a column or the database's
  default. The account is "chosen when the file is added".
- **What was guessed is said,** such as "`Date` was taken as the date". What couldn't be guessed is left open, and marked.
- **A PDF starts with its lines and no rules.** Lines that look like payments are marked, and the first rule is made from one
  of them.
- **A SQLite file starts with its tables and an empty query.** An API starts with its server and one request.
- **Saving returns to the file, with its [report](sources.md#the-report).** Nothing was added by making the strategy.

## What can be done

A strategy is [arranged, not told or decided](README.md#doing-things): saving writes the strategy and no record, so there is
no report before it. It has [no history](../database/strategies.md#no-history).

| A person | It becomes | Undone by |
|---|---|---|
| Changes anything | A draft on this device | "Undo" and "Redo" in the editor. "Cancel" throws the draft away |
| Tries it | `readFile` with the draft alone, or `readDownload` on kept responses. Nothing is stored | Nothing to undo |
| Sees what it would add | `previewRequest`, shown as the [report](sources.md#the-report), with "Not now" only | Nothing to undo |
| Saves | `StrategyFiles.add`, which replaces the one of that name | Saving it as it was |
| Saves as a copy | The same, under another name | Removing it |
| Renames it | The strategy, its files and connections and their secrets take the new name. The [library](../database/strategies.md#the-library-in-the-cloud) sees one removed and one added | Renaming it back |
| Exports it | `StrategyFiles.export` | |
| Removes it | `removeImportStrategy`. If it read files or has connections, it is only no longer offered | Adding one of that name |
| Tries the server | One page of each request. Nothing is stored | Nothing to undo, but the provider counts the requests |

- **Saving checks first,** as [the format does](../import-engine/strategies.md#checking-a-strategy). What is wrong is shown at
  its field, with the section marked, and counted on the button: "Save (2 things to fix)".
- **After saving, what was read with it is offered:** "24 files were read with this. See what would differ", which leads to
  [reading again](sources.md#reading-again). Nothing is read again by itself.
- **A built-in strategy is edited like any other.** Saving makes this database's own, under the same name, and "Back to the
  built-in one" removes it.
- **A draft that wasn't saved is kept on the device,** and offered when the strategy is next opened. Going back from the
  editor asks whether to save it, keep it or throw it away. Going elsewhere in the app keeps it without asking.

## Where it leads

It is reached from the list of strategies in [Set-up](setup.md), from a file that [nothing
recognises](sources.md#when-nothing-recognises-a-file), from a source ("Read with Santander (CSV)"), from a
[question](todo.md) about rows that can't be read, from [Why](evidence.md#what-the-source-looks-like) for a row that a rule
left out, and from a connection. Coming from a row or a rule, the editor opens there, with that file.

| From here | To |
|---|---|
| The sample's name | Its [page](sources.md#a-source) |
| "Read 24 files" | [Sources](sources.md), filtered to this strategy |
| A connection | Its page in [Set-up](setup.md) |
| "See what it would add", "See what would differ" | The [report](sources.md#the-report) |

The list of strategies, the published catalogue, adding a strategy's file and the library in the cloud belong to
[Set-up](setup.md).

## When things aren't normal

| | Is shown |
|---|---|
| Opened without a sample | The strategy can be edited. "Choose a file to try it on" is where the rows would be, with the files that it read. Nothing is checked against columns that nobody has |
| Something is half typed | The rows and records are those of the last version that could be tried, and say so |
| A pattern takes too long, or the file is large | "Reading… 12,000 of 50,000 rows", and "Stop". The form stays usable. A newer change stops the older reading |
| 50,000 rows | The rows are read in parts as they are scrolled. Counts and changes are of all |
| The sample no longer fits | It is still tried, and "Which files" says what is missing |
| Several strategies fit the sample | "Which files" names them |
| A file says which account only when added | The record says "the chosen account". An account can be typed to try with |
| A stored strategy can't be read | It opens "As text", with its problems |
| Someone else saved it meanwhile, on another device | "It was changed since you opened it", with where the two differ, and "Keep mine", "Take theirs" or "Save as a copy" |
| The credentials file is locked | "Try" asks to unlock it, or for the secrets |
| A platform can't read a kind of file | It says so where the sample would be, and the strategy can still be edited |
| The database is locked | It can be opened and tried. It can't be saved, and says why |

## Queries

| For | There is | How fast |
|---|---|---|
| The strategy | `StrategyFiles.stored`, `builtInStrategies` | 1 second |
| Checking it | `Strategy.problems`, `StrategyJson.read` | At once |
| Trying a file | `readFile`, `recognise`, from the file's bytes (`originalFile`) | On 10,000 rows, 1 second after a change |
| Trying a download | `storedDownloadRequests`, then `readDownload` | The same |
| Which files it read | `sourcesReadWithStrategy` | 1 second |
| Connections and their last download | `SetupQueries.connections` | 1 second |
| What differs from the stored one | `differences` | At once |
| What it would add | `previewRequest` | As [the report](sources.md#queries) |

### What has to be added

**The readers, before the page can be built** (U23a):

- **Which rule gave each part.** `runRules` keeps only what was said. It needs, for each row and line: the rules that applied,
  the rule of each part and of each part of a line, the rule that skipped, and for each rule the parts that an earlier one had
  said already. Text rules need the same, and the captured spans.
- **Where a problem is.** `problems()` returns sentences that start with a path. The editor needs the path apart, to mark the
  field, for the ones `StrategyJson` finds too.
- **Reading in steps.** `readFile` does everything at once. The editor needs to keep what a change doesn't touch: a file's
  table, a PDF's pages, a SQLite result. It needs a PDF's lines and rows before it is recognised, to stop a reading, and to
  read one draft that doesn't fit the file. Why a file doesn't fit is [Sources'
  addition](sources.md#what-has-to-be-added).
- **Kept responses as a sample.** `Connections.prepareDownload` turns stored requests into `Exchange`s inline. It needs to be a
  function, and a download file one more way in.
- **A try of the server:** one page and one window of each request, for one item of `for`, with secrets from the vault or from
  memory, giving each request as sent with secrets replaced by their names, the signed text and the answer. `Signer` is
  internal and keeps nothing to show.
- **Secrets are bound to their servers.** The credentials file keeps, with each connection, the servers (scheme, host and
  port) that the secrets were given for. `Downloader` refuses to send them elsewhere until a person agrees.
- **Renaming** a stored strategy. `saveImportStrategy` goes by name, so another name is another strategy, and its files and the
  vault's entries stay with the old one.
- **What a built-in strategy read.** `sourcesReadWithStrategy` goes by the id of a stored strategy. It has to go by name too.
- **Guessing a first strategy** from a table: the heading, the date and its format, amount, description, name, balance and
  currency.
- **Writing a pattern** from the parts of a line that a person marked.

**With the page** (U24):

- A function that compares the records of two readings by their rows, and groups those that differ alike, which [reading
  again](sources.md#reading-again) uses too.
- The names that are offered while typing: columns and fields of the sample, attribute and identifier types, institutions,
  comparison programs.
- Drafts, kept in the device's settings for each database and strategy.

## What smaller front ends leave out

| | Leaves out |
|---|---|
| **Phone** | Nothing of the strategy can't be changed. The three things aren't side by side: see below. A PDF's page isn't beside its lines. "As text" shows the file, and editing it there is left out |
| **Browser** | Trying an API whose server refuses a web page, which is said. SQLite files, where they can't be read |
| **Terminal** | The editor. A strategy is edited as its file, in the person's own editor. It can be listed and exported, and adding it says what differs and what is wrong. A command of its own, `mm try-strategy`, tries a file and shows each record with its rule numbers |
| **Commands** | The same as the terminal |

On a phone the three things follow one another. The rows lead to a row, which shows its record, and each number there leads to
its rule. The verdict and the changes stay at the top.

```
┌─ ‹  Example Bank CSV      Save ──┐      ┌─ ‹  Row 1 of 42 ─────────────────┐
│ 41 records, 1 left out           │      │ Date     30/06/2026              │
│ 2 records change               › │      │ Name     Corner Shop             │
│                                  │      │ Amount   −8.40                   │
│ Rows   Rules   Which files   ⋯   │      │ ▸ 3 more                         │
│                                  │      │                                  │
│ ● 30/06  Corner Shop      −8.40  │      │ becomes                          │
│ ● 29/06  FEE              −5.00  │      │ 30 June 2026   "Corner Shop"  ③  │
│ ○ 27/06  PENDING          −8.00  │      │ Example Bank      −8.40 GBP   ③  │
│ ● 26/06  Acme Ltd     +2,480.00  │      │ Corner Shop       +8.40 GBP   ③  │
│                                  │      │ Balance         2,140.18 GBP  ③  │
│ …                                │      │                                  │
│                                  │      │ Add a rule for rows like this  › │
└──────────────────────────────────┘      └──────────────────────────────────┘
```

## Alternatives rejected

**A form of fields and columns, with rules beside it for the hard cases.** "Which column is the amount?" is quick to answer.
But it is a second way to say the same thing, and the first file with two amount columns needs the rules anyway. The guessed
rule gives the same start.

**An editor for each kind of strategy.** Each would be simpler. But the rules, values and conditions are the same, and two
editors of them drift apart.

**Only the text, with a preview.** It is complete by itself, and little work. But nobody would find what can be filled in, and
a comma in the wrong place would stop everything.

**The rules drawn as boxes and arrows.** The rules don't flow: each row tries them from the top, and a list says that.

**Try only the first rows.** It is faster. But the rows that break a strategy are the rare ones.

**Show what each change would do to the database.** It is the truth that matters. But it takes seconds, and needs accounts to
be settled first. The records are enough while editing, and the report is one press away.
