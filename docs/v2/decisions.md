# Decisions to make

Every question in the [design](design/) and its [differences from `main`](differences/) that still needs an answer from us.

- **A number never changes,** so "do 19 and 29" keeps its meaning.
- **When one is decided,** the answer is written into the design, and its row moves to [Decided](#decided).
- **A new question is added here,** as well as on the page where it came up.

## Undecided

| | Question | Recommended | Waits for it |
|---|---|---|---|
| [14](#14-a-code-that-changed-its-meaning) | A code that changed its meaning | Correct the old lines by hand | Nothing |
| [19](#19-import-folders-what-does-the-database-know) | Import folders: what does the database know? | The folder and its files. Each device knows where it is | Adding files from a folder |
| [21](#21-does-a-trackers-new-export-replace-the-old-one) | Does a tracker's new export replace the old one? | Yes, if its strategy says that it is complete | Nothing |
| [29](#29-several-records-support-an-amount-which-does-an-edit-change) | Several records support an amount: which does an edit change? | The one that is used | The form that edits a transaction |
| [31](#31-what-does-the-app-open-with) | What does the app open with? | Accounts | The first page |

### 14. A code that changed its meaning

`LUNA` was another coin until May 2022.

- **a. Correct the old lines,** one selection at a time, as designed now.
- **b. Give codes a first and last date.** Every lookup has to consider it, for one known case.

**Recommended, but undecided: a,** until there is a second case.

**Until then:** The older lines are corrected together, by hand.

### 19. Import folders: what does the database know?

It travels between devices, but `/home/jo/Statements` doesn't exist on a phone.

- **a. Nothing.** Folders are a setting of each device, and the database only knows files.
- **b. The folder, by name, and which of its files are already here.** Each device has its own path to it. A folder in the
  cloud has the same id everywhere, so it needs no path.
- **c. The path too.** That works on one device.

**Recommended, but undecided: b.** Knowing the files means that another device doesn't add them again, and that a replaced
file is noticed.

**Until then:** Nothing is designed, and adding files from a folder waits for it.

### 21. Does a tracker's new export replace the old one?

Something deleted at the tracker is missing from the new export, but still in the old one.

- **a. No.** A person removes the old one.
- **b. Yes, if the strategy says that an export is always complete.** The report shows what goes, before it happens.

**Recommended, but undecided: b.** Two complete exports of one tracker are never needed together.

**Until then:** The old export stays until a person removes it.

### 29. Several records support an amount: which does an edit change?

A [decision](design/database/history.md#decisions) is about a record. An amount can rest on two.

- **a. The one whose value is used.** The others stay as they are, and can be seen.
- **b. All of them.**
- **c. The amount itself.** Amounts are worked out again, so there would be nothing lasting to attach it to.

**Recommended, but undecided: a.** If a newer source then disagrees, the edit stays, and [it is pointed
out](design/ui/evidence.md#every-fact-says-what-it-rests-on).

**Until then:** Nothing is designed, and the form that edits a transaction waits for it.

### 31. What does the app open with?

- **a. [Accounts](design/ui/accounts.md).**
- **b. An overview of its own,** with charts. It could show [Spending](design/ui/spending.md), but no
  total over several currencies.

**Recommended, but undecided: a.**

**Until then:** Nothing is designed.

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
| [Several fills against one trade](design/import-engine/matching.md#one-trade-or-several-fills) are joined, and no others | Only those that name one order |
| [The two halves of an exchange](design/import-engine/matching.md#an-exchange-in-two-files) are found by time alone | Their wording has to fit too |

## Waits for its screen

What each page of the app shows is decided when that page is designed. The questions are under "To fill in" on
[its page](design/ui/README.md#places), and the order is [here](design/ui/README.md#filling-it-in). Three belong to no page:
the [first start, locking and the overview](design/ui/README.md#still-to-design).

## Decided

| | Question | Answer | Written in |
|---|---|---|---|
| 1 | What does a category belong to? | The payment. A person gives it | [Categories](design/database/categories.md) |
| 2 | Are prices part of v2? | No | [Assets](design/database/assets.md#what-something-is-worth) |
| 3 | What happens to an existing database? | A new one is started, and everything is added again by hand | [Existing databases](differences/database/README.md#existing-databases) |
| 4 | How are a refund and its purchase linked? | One kind of link, made by a person or a source | [Refunds](design/database/transactions.md#refunds) |
| 5 | Do we keep exchange orders? | Yes, as things of their own, with their own records | [Orders](design/database/orders.md) |
| 6 | A staking reward and the gas to claim it: one or two? | One transaction | [Transactions](design/database/transactions.md#what-counts-as-one-transaction) |
| 7 | Sub-legs: one level, that need not add up? | Yes to both | [Sub-legs](design/database/transactions.md#leg-or-sub-leg) |
| 8 | How is a payment in two currencies matched? | By the original amount if the statement has it, otherwise a suggestion | [Matching](design/import-engine/matching.md#a-payment-in-two-currencies) |
| 9 | Less arrived than was sent: is the rest a fee? | Yes, if an identifier proves that it is one payment | [Records](design/database/records.md#a-fee-that-nobody-states) |
| 10 | An exchange whose halves are in two files | A new step in matching | [Matching](design/import-engine/matching.md#an-exchange-in-two-files) |
| 11 | One trade against several fills | Step 5 adds up trades too | [Matching](design/import-engine/matching.md#one-trade-or-several-fills) |
| 12 | One name that means different accounts | One answer for each institution | [Recognising accounts](design/import-engine/accounts.md#one-name-at-two-institutions) |
| 13 | `EURO FRANCE`: who cuts off the country? | A person, once, with a pattern | [Assets](design/database/assets.md#names-and-codes-that-need-a-person) |
| 15 | Can an account be shared in parts? | No | [Accounts](design/database/accounts.md#alternatives-rejected) |
| 16 | A pension that only gives its value | The value is stated, and no payment is made up | [Stated figures](design/database/reconciliation.md#what-an-account-is-worth) |
| 17 | Shares that split, and coins that are replaced | An ordinary transaction | [Assets](design/database/assets.md#holdings-that-change-by-themselves) |
| 18 | Terms of a loan | Attributes | [Assets](design/database/assets.md#terms-of-a-loan) |
| 20 | SQLite files | Kept, with the table and key of each row | [Content](design/database/content.md#sqlite-files) |
| 22 | A list of balances that leaves out the empty ones | The strategy says that the list is complete | [Checking balances](design/database/reconciliation.md#checking-balances) |
| 23 | Does the app download by itself? | No | [Downloads](design/import-engine/downloads.md#when-it-happens) |
| 24 | Can a record have two identifiers of one type? | Yes | [Identifiers](design/database/records.md#identifiers) |
| 25 | Do we keep where on the page a PDF's line is? | Yes | [Content](design/database/content.md#pdf-text) |
| 26 | What is the cause when the app itself improved? | The version of the app | [History](design/database/history.md#when-the-app-improves) |
| 27 | How does sync know that something changed? | A random mark that every write renews | [History](design/database/history.md#knowing-that-something-changed) |
| 28 | How do names that were typed get to another database? | A file that is added like any source | [Entities](design/database/entities.md#taking-names-to-another-database) |
| 30 | What do the JSON commands print for a transaction? | Its legs | [Front ends](design/ui/README.md#front-ends) |
| 32 | Will there be budgets? | Not in v2 | [Spending](design/ui/spending.md) |
