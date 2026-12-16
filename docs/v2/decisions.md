# Decisions to make

Every question in the [design](design/) and its [differences from `main`](differences/) that needs an answer from us. Each has
choices and a recommendation, so that "yes to all of these" is a possible answer.

- **A number never changes,** so "do 8 and 9" keeps its meaning.
- **When one is decided,** the answer is written into the design, and its row moves to [Decided](#decided).
- **A new question is added here,** as well as on the page where it came up.

What only has to be tried is in [Needs checking](#needs-checking-not-deciding). What a screen looks like waits for
[that screen](#waits-for-its-screen).

## All of them

**Size** is how much of the design the answer changes.

| | Question | Recommended | Size |
|---|---|---|---|
| | **Start here: others wait for these** | | |
| [1](#1-what-does-a-category-belong-to) | What does a category belong to? | The other account, unless a payment or an item has its own | Large |
| [2](#2-are-prices-part-of-v2) | Are prices part of v2? | Design them now, build them last | Large |
| [3](#3-what-happens-to-an-existing-database) | What happens to an existing database? | Start a new one from the same sources, and carry over what was typed | Large |
| | **What a transaction is** | | |
| [4](#4-how-are-a-refund-and-its-purchase-linked) | How are a refund and its purchase linked? | One kind of link, made by a person or a source | Medium |
| [5](#5-do-we-keep-exchange-orders) | Do we keep exchange orders? | Only the order's number, on its trades | Small |
| [6](#6-a-staking-reward-and-the-gas-to-claim-it-one-or-two) | A staking reward and the gas to claim it: one or two? | One | Small |
| [7](#7-sub-legs-one-level-that-need-not-add-up) | Sub-legs: one level, that need not add up? | Yes to both | None |
| | **Matching** | | |
| [8](#8-how-is-a-payment-in-two-currencies-matched) | How is a payment in two currencies matched? | By the original amount if the statement has it, otherwise ask | Medium |
| [9](#9-less-arrived-than-was-sent-is-the-rest-a-fee) | Less arrived than was sent: is the rest a fee? | Yes, if an identifier proves that it is one payment | Small |
| [10](#10-an-exchange-whose-halves-are-in-two-files) | An exchange whose halves are in two files | A new step in matching | Medium |
| [11](#11-one-trade-against-several-fills) | One trade against several fills | Let step 5 add up trades too | Medium |
| | **Accounts and assets** | | |
| [12](#12-one-name-that-means-different-accounts) | One name that means different accounts | One answer for each institution | Small |
| [13](#13-euro-france-who-cuts-off-the-country) | `EURO FRANCE`: who cuts off the country? | A person, once, with a pattern | None |
| [14](#14-a-code-that-changed-its-meaning) | A code that changed its meaning | Correct the old lines by hand | None |
| [15](#15-can-an-account-be-shared-in-parts) | Can an account be shared in parts? | No | None |
| [16](#16-a-pension-that-only-gives-its-value) | A pension that only gives its value | The value is stated, and no payment is made up | Medium |
| [17](#17-shares-that-split-and-coins-that-are-replaced) | Shares that split, and coins that are replaced | An ordinary exchange of one for the other | Small |
| [18](#18-terms-of-a-loan) | Terms of a loan | Attributes, until something is calculated | None |
| | **Sources** | | |
| [19](#19-import-folders-what-does-the-database-know) | Import folders: what does the database know? | The folder and its files. Each device knows where it is | Medium |
| [20](#20-sqlite-files) | SQLite files | Keep them, with the table and key of each row | Medium |
| [21](#21-does-a-trackers-new-export-replace-the-old-one) | Does a tracker's new export replace the old one? | Yes, if its strategy says that it is complete | Small |
| [22](#22-a-list-of-balances-that-leaves-out-the-empty-ones) | A list of balances that leaves out the empty ones | The strategy says that the list is complete | Small |
| [23](#23-does-the-app-download-by-itself) | Does the app download by itself? | No | None |
| [24](#24-can-a-record-have-two-identifiers-of-one-type) | Can a record have two identifiers of one type? | Yes | Small |
| [25](#25-do-we-keep-where-on-the-page-a-pdfs-line-is) | Do we keep where on the page a PDF's line is? | Yes | Small |
| | **History and sync** | | |
| [26](#26-what-is-the-cause-when-the-app-itself-improved) | What is the cause when the app itself improved? | The version of the app | Small |
| [27](#27-how-does-sync-know-that-something-changed) | How does sync know that something changed? | A mark that every write renews | Small |
| [28](#28-how-do-names-that-were-typed-get-to-another-database) | How do names that were typed get to another database? | A file that is added like any source | Medium |
| | **Using it** | | |
| [29](#29-several-records-support-an-amount-which-does-an-edit-change) | Several records support an amount: which does an edit change? | The one that is used | Small |
| [30](#30-what-do-the-json-commands-print-for-a-transaction) | What do the JSON commands print for a transaction? | Its legs | Small |
| [31](#31-what-does-the-app-open-with) | What does the app open with? | Accounts | None |
| [32](#32-will-there-be-budgets) | Will there be budgets? | Not in v2 | None |

```mermaid
flowchart LR
    D1["<b>1</b> Categories"] --> SP["The Spending page"]
    D2["<b>2</b> Prices"] --> SP
    D2 --> TOT["Totals in one currency"]
    D2 --> D16["<b>16</b> Pensions by value"]
    D3["<b>3</b> Existing database"] --> D28["<b>28</b> Carrying names over"]
    D4["<b>4</b> Links"] --> TX["The Transactions page"]
    D29["<b>29</b> Edits"] --> TX
    D25["<b>25</b> Place on a PDF"] --> WHY["The page for Why"]
    D26["<b>26</b> The app improved"] --> WHY
```

## Start here

### 1. What does a category belong to?

[Spending](design/ui/spending.md) can't be designed without this.

- **a. The account,** such as the shop. Simple, and one answer covers every payment. But all of a supermarket is "Food".
- **b. The payment.** Exact, but thousands have to be given one.
- **c. The account, unless the payment or an item of it says otherwise.** The shop gives the usual one. A payment, or the wine
  on a receipt, can have its own.

**Recommended: c.** The shop answers for nearly all, and the exceptions are possible. It replaces "not now" for a [sub-leg's
category](design/database/transactions.md#decisions-needed). Grouping our own accounts, such as "Savings", is something else,
and would not be a category.

### 2. Are prices part of v2?

A total over several currencies needs them. So do spending abroad, and what a fund or a house is worth. `main` has none.

- **a. Leave them out.** Each asset is shown by itself.
- **b. Design them now, and build them after everything else.**
- **c. Build them with the rest.**

**Recommended: b.** Nothing else waits for them to be built, but the Accounts and Spending pages have to know that they will
come. A price would be one more thing that a source says: one unit, on a day, in an asset. Who gives them is part of that
design.

### 3. What happens to an existing database?

No page says. Every file and response is kept on `main`, so nothing that a bank said is lost. What people typed and decided is
only in the database.

- **a. Convert it.** The tables have little in common. Most of the work would be guessing which records a transaction came
  from.
- **b. Start a new one, and add everything again by hand.** Typed payments, names and merges are lost.
- **c. Start a new one, and have a tool carry things over:** the stored files and responses are read afresh, and typed
  payments, names, identifiers, owners and merges are copied. What can't be carried over is listed.

**Recommended: c.** It is also the best test of v2: every account has to end with the balance it has today.

## What a transaction is

### 4. How are a refund and its purchase linked?

They are [separate events](design/database/transactions.md#what-counts-as-one-transaction), and nothing can link them yet.

- **a. Not at all.**
- **b. Free links** between any two, of any type.
- **c. One kind: "this is a refund of that".** A person says so, or a source does.

**Recommended: c.** It is the only link that something needs: Spending must take the refund off the purchase. Another kind can
be added when there is a use for it. Like anything else, it comes from a record or a decision.

### 5. Do we keep exchange orders?

An order moves no money. `main` stores them, with their limit price and state, on a screen of their own.

- **a. Drop them.**
- **b. Keep the number** as an attribute of each trade that filled it. So the trades of one order can be found together.
- **c. Keep them as things of their own.** That is another kind of record, with its own history.

**Recommended: b.** What is lost is orders that were never filled, and limit prices. The exchange still has those.

### 6. A staking reward and the gas to claim it: one or two?

The [rule](design/database/transactions.md#what-counts-as-one-transaction) is that legs belong together if none would have
happened without the others. Koinly gives two rows, and one names the other as its parent.

- **a. One transaction,** with the gas as its fee.
- **b. Two, linked.** That needs a second kind of link in [4](#4-how-are-a-refund-and-its-purchase-linked).

**Recommended: a.** Claiming is one act. Without it there is neither the gas nor the payment.

### 7. Sub-legs: one level, that need not add up?

Later pages already rely on [both](design/database/transactions.md#decisions-needed), so this only asks for confirmation. If
they had to add up, nobody could itemise just the wine. A second level can be added later without changing legs.

**Recommended: yes to both.**

## Matching

### 8. How is a payment in two currencies matched?

The card says −80 GBP, and the shop's account +100 USD. See [matching](design/import-engine/matching.md#still-to-design).

- **a. Never by itself.** A person joins them.
- **b. By the original amount.** Many statements say "100.00 USD" beside the 80 GBP. Then the card claims +100 USD for the
  shop, and the usual steps work. If the statement doesn't have it, it is a suggestion.
- **c. By the exchange rate of the day,** give or take. It needs [prices](#2-are-prices-part-of-v2), and is a guess.

**Recommended: b.** It also settles where the original amount of a foreign payment is kept: it is what the shop received.

### 9. Less arrived than was sent: is the rest a fee?

An exchange sends 1 BTC, and 0.9995 arrives.

- **a. Always ask.** Dozens of questions with the same answer.
- **b. Assume it if the two share an identifier,** such as the blockchain's. Otherwise suggest it.
- **c. Assume it for any small difference.** Two different payments could be joined.

**Recommended: b.** The identifier proves that it is one payment, so the rest can only have gone on the way. It goes to the
sender's fee account, shown as worked out and not as said by anybody. A fee that has a row of its own follows the same line:
joined by an identifier, otherwise suggested.

### 10. An exchange whose halves are in two files

Revolut has a file for each currency. "Exchanged to EUR" is in one, and the euros are in the other, a second apart.

- **a. A new step in matching:** two halves of an exchange, from one institution, seconds apart, when only one fits. Otherwise
  it is a suggestion.
- **b. Read both files as one source.** Then a batch isn't one file any more, and adding the second file changes the first.
- **c. Always ask.**

**Recommended: a.** It keeps one batch for one file, and works whichever comes first.

### 11. One trade against several fills

The API lists three fills, and the CSV one trade with their sum. Or both have the same trade, rounded differently.

- **a. Only equal ones match.** Otherwise the trade counts twice, until a person joins them.
- **b. Let [step 5](design/import-engine/matching.md#steps) add up trades as well:** two to four fills, or
  any number that share an order number. Both assets have to add up, at the decimals that both sources give.
- **c. Leave trades to their order number alone.** Not every export has it.

**Recommended: b.**

## Accounts and assets

### 12. One name that means different accounts

Two banks both write `SAVINGS`, and mean different accounts. Neither gives a number.

- **a. A person settles each line,** as designed now. The next file brings the same question again.
- **b. An answer can be for one institution:** "in Santander's files, `SAVINGS` is this account". Assets already
  [work like that](design/database/assets.md).
- **c. Names never count across institutions.** Then every shop would exist once for each bank.

**Recommended: b.**

### 13. `EURO FRANCE`: who cuts off the country?

Barclaycard writes the country after the currency's name.

- **a. The strategy.** It would have to know where the name ends.
- **b. The catalogue,** with the pattern `EURO .*`. It would then hold for every source, and also catch a coin called "Euro
  something".
- **c. A person, once for each currency.** They are asked what `EURO FRANCE` is, and answer with a pattern.

**Recommended: c.** It needs nothing new.

### 14. A code that changed its meaning

`LUNA` was another coin until May 2022.

- **a. Correct the old lines,** one selection at a time, as designed now.
- **b. Give codes a first and last date.** Every lookup has to consider it, for one known case.

**Recommended: a,** until there is a second case.

### 15. Can an account be shared in parts?

Such as half each.

- **a. No.** An owner is an owner, and the whole balance counts for each.
- **b. Yes, with a share for each owner.**

**Recommended: a.** It can be added to an owner later, without changing anything else.

### 16. A pension that only gives its value

"Your pension is worth 52,300", and no payments that explain the change.

- **a. Make up a payment** for the difference. The balance is right, but nobody paid it.
- **b. Keep the value as [something stated](design/database/reconciliation.md#stated-figures),** and show it as what the
  account is worth. Its balance stays what was paid in.

**Recommended: b.** Paid in and worth are two figures that people want to see side by side. It uses what
[2](#2-are-prices-part-of-v2) designs.

### 17. Shares that split, and coins that are replaced

- **a. An ordinary exchange:** one old for ten new, on that day. A replacement has two assets. For a split, the new shares
  are received from the company.
- **b. A rule on the asset,** which alters every older amount. Old statements would no longer agree.

**Recommended: a.** It is what the statement of the broker says too.

### 18. Terms of a loan

- **a. Attributes,** such as "Rate: 4.1%".
- **b. Fields of their own,** so that the app can calculate what is left to pay.

**Recommended: a,** as nothing calculates with them yet.

## Sources

### 19. Import folders: what does the database know?

It travels between devices, but `/home/jo/Statements` doesn't exist on a phone.

- **a. Nothing.** Folders are a setting of each device, and the database only knows files.
- **b. The folder, by name, and which of its files are already here.** Each device has its own path to it. A folder in the
  cloud has the same id everywhere, so it needs no path.
- **c. The path too.** That works on one device.

**Recommended: b.** Knowing the files means that another device doesn't add them again, and that a replaced file is noticed.

### 20. SQLite files

GnuCash's books, or another Money Manager database.

- **a. Drop them.** Both can export something else.
- **b. Keep the file, and the result of the strategy's query as a [sheet](design/database/content.md).** Each row of it
  remembers the table and key that it came from, so that "Why" can open the original row.
- **c. Copy every table.** Much is kept that nobody reads.

**Recommended: b.**

### 21. Does a tracker's new export replace the old one?

Something deleted at the tracker is missing from the new export, but still in the old one.

- **a. No.** A person removes the old one.
- **b. Yes, if the strategy says that an export is always complete.** The report shows what goes, before it happens.

**Recommended: b.** Two complete exports of one tracker are never needed together.

### 22. A list of balances that leaves out the empty ones

Some exchanges list only the coins that a person has. A coin that was sold just isn't there.

- **a. Ignore it.** A wrong balance of a sold coin is then never noticed.
- **b. The strategy says that the list is complete.** The engine takes every other asset of the account as stated to be zero.

**Recommended: b.** The strategy can't list what it doesn't see, but the engine knows what the account holds.

### 23. Does the app download by itself?

- **a. No.** A person starts it.
- **b. Yes,** when it opens or at set times. The file with the secrets would have to be unlocked, and several banks ask for a
  new login every time or every few months.

**Recommended: a.** Those who want it can schedule the command.

### 24. Can a record have two identifiers of one type?

This is a contradiction to put right. [Joined rows](design/import-engine/strategies.md#tried-on-real-formats) have to keep all
of their identifiers, but the [table](design/database/records.md) has room for one of each type, and a rule's second is
dropped.

- **a. Yes.** The value becomes part of the key. Several rules, or rows, can each give one.
- **b. No.** The first wins. A record made of three rows can then only be found by the first row's id.

**Recommended: a.** [Refusing a match](design/import-engine/matching.md#when-a-match-is-refused) between two different
identifiers has to become: they have none in common.

### 25. Do we keep where on the page a PDF's line is?

- **a. No.** "Why" marks the line in the text, next to the page.
- **b. Yes, a box for each line.** "Why" marks the place on the page itself. Reading text from a PDF already works out where
  it is, and so does reading a scan.

**Recommended: b.** Four numbers for each line, for the best part of that page.

## History and sync

### 26. What is the cause when the app itself improved?

A new version matches better, and some transactions differ. No file was added, and nobody decided anything.

- **a. Never work anything out again by itself.** Old transactions keep old mistakes, and two databases with the same sources
  differ.
- **b. Do it after an update, and record the version as the cause.** History then says "Money Manager 2.3 matched these
  differently", and the [report](design/import-engine/README.md#the-report) shows what.

**Recommended: b.** A person sees the report before it is kept, as with a file.

### 27. How does sync know that something changed?

The plan was to compare the latest [change](design/database/history.md). But strategies, favourites and other settings can be
edited [without one](design/database/strategies.md#no-history), so those edits would never be uploaded.

- **a. Make a change for those too.** History fills up with what nobody wants to read.
- **b. One mark for the whole database, which every write renews** with a new random value. If it is the one that was last
  uploaded, nothing changed. If both copies have a new one, they differ.

**Recommended: b.**

### 28. How do names that were typed get to another database?

`main` exports assets and their aliases as a file. Now that names are what a source or a person says, it is the same question
for accounts, people and assets.

- **a. They don't.**
- **b. A file of names, identifiers and owners,** which is added to the other database like any source. A catalogue already
  works like that. It can be looked at, and removed again.
- **c. Sync them by themselves** between databases.

**Recommended: b.** The tool of [3](#3-what-happens-to-an-existing-database) can write the same file.

## Using it

### 29. Several records support an amount: which does an edit change?

A [decision](design/database/history.md#decisions) is about a record. An amount can rest on two.

- **a. The one whose value is used.** The others stay as they are, and can be seen.
- **b. All of them.**
- **c. The amount itself.** Amounts are worked out again, so there would be nothing lasting to attach it to.

**Recommended: a.** If a newer source then disagrees, the edit stays, and [it is pointed
out](design/ui/evidence.md#every-fact-says-what-it-rests-on).

### 30. What do the JSON commands print for a transaction?

On `main` each has one amount and one account on the other side. A payslip has several.

- **a. Its legs:** account, asset and amount of each. When listing one account, its own leg comes first, and the others are in
  a list.
- **b. Both,** with the one other account when there are only two legs. Every script then has to handle two forms.

**Recommended: a.** It is a new version of the format, as scripts have to change.

### 31. What does the app open with?

- **a. [Accounts](design/ui/accounts.md).**
- **b. An overview of its own,** with charts. Most of what it would show needs [1](#1-what-does-a-category-belong-to) and
  [2](#2-are-prices-part-of-v2).

**Recommended: a.** It can be looked at again when those two exist.

### 32. Will there be budgets?

**Recommended: not in v2.** They need Spending to exist and to be trusted first.

## Needs checking, not deciding

These have an answer, and only a trial can say whether it is right.

| Check | If it fails |
|---|---|
| A tracker's [own lines are exactly its wallets](differences/database/reconciliation.md), for GnuCash above all, which has an account for everything | The strategy has to say which are |
| [Matching everything](differences/import-engine/README.md) after each import is fast enough | Match only what a change can reach |
| A transaction, with its records and their places, [opens at once](differences/ui/README.md#what-gets-harder) on a large database | Fewer parts at first |
| [Searching by attribute](differences/database/attributes.md) is fast enough on a large database | An index, or a search table |
| Binance isn't asked more often than now, [one pair at a time](differences/import-engine/strategies.md) | A condition on the currencies |
| The payslip figures agree with [real year-to-date totals](differences/database/attributes.md) | Other names, or another rule |
| The remaining built-in strategies fit [the new format](differences/import-engine/strategies.md) | A missing part of the format |
| The matches for a tracker's files are [the same as `main`'s](differences/database/reconciliation.md) | Each difference is looked at |

## Waits for its screen

What each page of the app shows is decided when that page is designed. The questions are under "To fill in" on
[its page](design/ui/README.md#places), and the order is [here](design/ui/README.md#filling-it-in). Three belong to no page:
the [first start, locking and the overview](design/ui/README.md#still-to-design).

## Decided

Nothing yet.
