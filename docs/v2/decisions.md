# Decisions to make

Every question in the [design](design/) and its [differences from `main`](differences/) that still needs an answer from us.

- **A number never changes,** and is never used again.
- **When one is decided,** the answer is written into the design, and its row moves to [Decided](#decided).
- **A new question is added here,** as well as on the page where it came up.

## Undecided

The design is written with the recommendation.

| | Question | Recommendation | Written in |
|---|---|---|---|
| 33 | Does every amount say where it comes from, or only one that rests on something else than the rest? | It is said once, at the top, and again only where it differs. Otherwise a payslip repeats one line fifteen times | [Why](design/ui/evidence.md#every-fact-says-what-it-rests-on) |
| 34 | Which accounts are ours, and so in the list and not counted as spending? | Those with a statement, those a person gave an owner, and those of a favourite or of someone whose statements we have. A friend whom a payment names as an owner isn't enough | [Accounts](design/ui/accounts.md#which-accounts-are-ours) |
| 35 | An account was opened before its first file begins, so the bank's balance is always the same amount away from ours. Which is shown? | The sum of the payments, with what is missing said above it, and one click to add it as a typed payment. Otherwise the balance isn't the sum of what is under it | [Accounts](design/ui/accounts.md#what-it-held-before) |
| 36 | Does the form close at once, or stay until the change is worked out? That takes seconds on a large ledger | It closes, the row says "Saving", and it asks only if more than that transaction changes | [Transactions](design/ui/transactions.md#saving) |
| 37 | Is a payment that isn't counted yet in the list of transactions, or only in To do? | In both. Whoever misses a payment looks in the list | [Transactions](design/ui/transactions.md#all-transactions) |
| 38 | Does a person have to confirm pairs that agree only nearly, in a comparison with another program? | No. They count as agreeing, and say how sure it is. One can be confirmed, but there is no "accept all" | [Checks](design/ui/checks.md#how-sure-it-is) |
| 39 | Does a person ever see the app's own integrity check? | Only when it finds something, at the top of Checks. It runs in the background when a database is opened, and by hand in Set-up | [Checks](design/ui/checks.md#the-apps-own-check) |
| 40 | Are a year's P60 and its running totals one page, or a page each? | One page for the year. Both ask whether the same payslips add up, and one list then shows what a year still lacks | [Pay](design/ui/pay.md#a-year) |
| 41 | Is a file that nothing recognises kept in the database? | Only if a person added it by hand. One that is found in a folder is listed with the reason, and stays there. A folder such as Downloads can hold hundreds of private papers, and the database goes to the cloud | [Sources](design/ui/sources.md#when-nothing-recognises-a-file) |
| 42 | Is a question that was put off, put off on every device, or only on this one? | On every device. It is one list, and whoever put it off doesn't want to see it again on the phone | [To do](design/ui/todo.md#putting-a-question-off) |
| 43 | What does the number on To do count? | Questions, not payments, and only those that keep something from being added or counted. Two shops with similar names aren't in it, nor is what was put off | [To do](design/ui/todo.md#the-list) |
| 44 | Is a refund taken off what was spent in the month it arrived, or in that of its purchase? | The month it arrived. A month that is over doesn't change later, and agrees with what the accounts did in it | [Spending](design/ui/spending.md#how-it-works) |
| 45 | Does the bank's own category suggest one of ours? | It is shown as the bank's words, and offered as a suggestion only if a category of ours has that name. It is never given by itself | [Spending](design/ui/spending.md#no-category-yet) |
| 46 | Does a new database come with categories? | No. They are made in the picker while payments are given one, so the tree has only what a person uses | [Spending](design/ui/spending.md#no-category-yet) |
| 47 | A strategy says where a connection's secrets are sent. What if it changes, by an edit or by a strategy from someone else? | They are only sent to servers that they were given for. Anything else asks first, naming the server. A file from someone else could otherwise collect a bank's token | [The strategy editor](design/ui/strategy-editor.md#connections) |
| 48 | Is the overview a place of its own, or only what is shown when no place is remembered? | A place, first in the list. A page that is seen once can't be returned to. On a phone it is under "More" | [The overview](design/ui/wizard.md#the-overview) |
| 49 | Does opening a database with a cloud copy ask for the credentials file's password, to see whether the copy is newer? | Yes, once, with "Not now". Changing an old copy ends with two that can't be put together | [A copy in the cloud](design/ui/wizard.md#a-copy-in-the-cloud) |
| 50 | Of two copies that differ, is the one that isn't chosen kept? | Yes, always, as a file on this device that the person can delete. Asking would be one more question at a bad moment, and a wrong answer loses work | [Two copies that differ](design/ui/wizard.md#two-copies-that-differ) |
| 51 | Is a person asked every time a database with a cloud copy is closed? | Only if there is something to upload. Whether it stays on the device is remembered, not asked each time | [Closing](design/ui/wizard.md#closing) |
| 52 | What does "Only what I did" in History leave out? | Everything that was added, downloaded or read again, though a person started it, and the app's own changes. What stays is what was typed, decided, edited, removed, restored or undone: what a person may want to take back, and can't find under a file's name | [History](design/ui/history.md#filtering) |
| Q-U21-2 | Does a location say which days are its weekend? | Yes, as the published calendars have them, and some places rest on Friday. Without it, their business days are counted wrong | [Set-up](design/ui/setup-imports.md#locations) |

## Needs checking, not deciding

These have an answer, and only a trial can say whether it is right.

| Check | If it fails | [Item](plan/README.md#t-trials) |
|---|---|---|
| A comparison source's [own lines are exactly its wallets](differences/database/reconciliation.md), for GnuCash above all, which has an account for everything | The strategy has to say which are | T5 |
| [Matching everything](differences/import-engine/README.md) after each import is fast enough | Match only what a change can reach | T2 |
| A transaction, with its records and their places, [opens at once](differences/ui/README.md#what-gets-harder) on a large database | Fewer parts at first | T1 |
| [Searching by attribute](differences/database/attributes.md) is fast enough on a large database | An index, or a search table | T1 |
| Binance isn't asked more often than now, [one pair at a time](differences/import-engine/strategies.md) | A condition on the currencies | T7 |
| The payslip figures agree with [real year-to-date totals](differences/database/attributes.md) | Other names, or another rule | T6 |
| The remaining built-in strategies fit [the new format](differences/import-engine/strategies.md) | A missing part of the format | T4, T5 |
| The matches for a comparison source are [the same as `main`'s](differences/database/reconciliation.md) | Each difference is looked at | E13 |
| [Several fills against one trade](design/import-engine/matching.md#one-trade-or-several-fills) are joined, and no others | Only those that name one order | T3 |
| [The two halves of an exchange](design/import-engine/matching.md#an-exchange-in-two-files) are found by time alone | Their wording has to fit too | T3 |

## Waits for its screen

What each page of the app shows is decided when that page is designed. The questions are under "To fill in" on
[its page](design/ui/README.md#places), and the order is [here](design/ui/README.md#filling-it-in). The wizard, the overview and locking have
[a page of their own](design/ui/wizard.md).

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
| 14 | A code that changed its meaning: are aliases or dates needed? | Neither. A provider's id goes before its code | [A code with an id](design/import-engine/accounts.md#a-code-with-an-id) |
| 15 | Can an account be shared in parts? | No | [Accounts](design/database/accounts.md#alternatives-rejected) |
| 16 | A pension that only gives its value | The value is stated, and no payment is made up | [Stated figures](design/database/reconciliation.md#what-an-account-is-worth) |
| 17 | Shares that split, and coins that are replaced | An ordinary transaction | [Assets](design/database/assets.md#holdings-that-change-by-themselves) |
| 18 | Terms of a loan | Attributes | [Assets](design/database/assets.md#terms-of-a-loan) |
| 19 | Import folders: what does the database know? | Drive folders by their id, for every device. Local ones by device and path, for that device only | [Import folders](design/database/folders.md) |
| 20 | SQLite files | Kept, with the table and key of each row | [Content](design/database/content.md#sqlite-files) |
| 21 | Does a newer export of a comparison source replace the old one? | Yes, for the time that it covers | [The newest source wins](design/database/reconciliation.md#the-newest-source-wins) |
| 22 | A list of balances that leaves out the empty ones | The strategy says that the list is complete | [Checking balances](design/database/reconciliation.md#checking-balances) |
| 23 | Does the app download by itself? | No | [Downloads](design/import-engine/downloads.md#when-it-happens) |
| 24 | Can a record have two identifiers of one type? | Yes | [Identifiers](design/database/records.md#identifiers) |
| 25 | Do we keep where on the page a PDF's line is? | Yes | [Content](design/database/content.md#pdf-text) |
| 26 | What is the cause when the app itself improved? | The version of the app | [History](design/database/history.md#when-the-app-improves) |
| 27 | How does sync know that something changed? | A random mark that every write renews | [History](design/database/history.md#knowing-that-something-changed) |
| 28 | How do names that were typed get to another database? | A file that is added like any source | [Entities](design/database/entities.md#taking-names-to-another-database) |
| 29 | Several records support an amount: which does an edit change? | None. The decision holds the right value, and has the last word | [Correcting a value](design/database/history.md#correcting-a-value) |
| 30 | What do the JSON commands print for a transaction? | Its legs | [Front ends](design/ui/README.md#front-ends) |
| 31 | What does the app open with? | The wizard if the database is new, else the place that was open last, else Accounts | [What the app opens with](design/ui/README.md#what-the-app-opens-with) |
| 32 | Will there be budgets? | Not in v2 | [Spending](design/ui/spending.md) |
