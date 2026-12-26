# UI: differences from `main`

Status: **for review**. The design is [here](../../design/ui/README.md).

In short: `main` has a screen for each part of the code: CSV files, API sessions, manual entries, card digits, and an audit
screen for each kind of row. v2 has a place for each question a person has, and every page has the same parts. The payslip and
P60 screens already work that way, and are what the rest is modelled on.

```mermaid
flowchart LR
    subgraph main["main: 6 places"]
        A1["Accounts"] ~~~ A2["Assets"] ~~~ A3["Categories"]
        A4["People"] ~~~ A5["Imports<br/>7 tabs, some with tabs of their own"] ~~~ A6["Settings"]
    end
    subgraph v2["v2: 10 places"]
        B0["Overview"] ~~~ B1["Accounts"] ~~~ B2["Transactions"] ~~~ B3["Pay"] ~~~ B4["Spending"] ~~~ B5["To do"]
        B6["Sources"] ~~~ B7["Checks"] ~~~ B8["History"] ~~~ B9["Set-up"]
    end
    main ~~~ v2
```

## What the payslip and P60 screens do well

Looks aside, these are the reasons, and each became a rule of the [design](../../design/ui/README.md#principles):

- They are about something a person knows, and look like it.
- They say first whether it adds up, and show the sum.
- A missing payslip has its place in the list, with a button to fill it in.
- What has been matched is folded into one line.
- Every amount leads to its transaction, and every document to its file.
- The list and the chosen payslip are side by side.

## Where each screen goes

| `main` | v2 |
|---|---|
| Accounts, and an account's transactions | [Accounts](../../design/ui/accounts.md) |
| Nothing: transactions can only be seen account by account | [Transactions](../../design/ui/transactions.md) |
| Assets, People | [Set-up](../../design/ui/setup.md), and their own pages |
| Categories | [Spending](../../design/ui/spending.md), and their tree in Set-up. |
| Imports → Files: folders, staged files, a file's detail | [Sources](../../design/ui/sources.md) |
| Imports → API: connections, sessions, traffic | Sources. Connections are in Set-up |
| Imports → Timeline | Sources: what is covered |
| Imports → Payslips, P60 | [Pay](../../design/ui/pay.md) |
| Imports → Reconciliation: Manual Entries, Card Last-4 | [To do](../../design/ui/todo.md) |
| Imports → Reconciliation: External Account Reconciliation, Statement Balances | [Checks](../../design/ui/checks.md) |
| Imports → Misc: pass-through accounts, account mappings | Facts on an account's page |
| The strategy lists, two editors, the catalogue | [Set-up](../../design/ui/setup.md), with [one editor](../../design/ui/strategy-editor.md) |
| Nine audit screens: transactions, accounts, people, currencies, categories, both kinds of strategy, folders and orders | [Why and History](../../design/ui/evidence.md) on every page, and [History](../../design/ui/history.md) |
| Orders | The page of the exchange's [account](../../design/ui/accounts.md) |
| Settings: cloud, credentials, locations, maintenance, size | [Set-up](../../design/ui/setup.md) |
| Nothing: there is no dashboard | [Overview](../../design/ui/wizard.md#the-overview) |
| The first-run screen, the wizard, the close dialog, the "editing is locked" banner | [The wizard, the overview and locking](../../design/ui/wizard.md) |

## Feature by feature

### Audit history: settled

- **`main`:** a list of revisions, each with its source. Most are the app's own recalculations, so what a person is looking
  for is buried. Above it, a card lists each source's observation, with "Same" and "Different".
- **v2:** two separate answers. *Why* lists every record behind a transaction, with the one that was used and its place in
  the file. *History* lists only what changed, each entry named after its cause.
- **Stays:** every source's version is shown, and a person can say that two are, or aren't, one payment.
- **Changes:** each fact says which record it was taken from, and why. Each record opens its source at the place, and says in
  words what joined it to the others. The card on `main` shows internal names, and none of this.
- **Changes:** a change can be opened, to see everything that one file did.

### The list of changes: settled

- **`main`:** there is none. A history is found by opening the thing that was changed. A file that was unimported says when,
  on the file.
- **v2:** [a place with every change](../../design/ui/history.md), one line for each save, named after its cause, with filters
  and "Only what I did".
- **Changes:** a change is undone as a whole from there, with a preview. On `main` only a file's import and a merge can be.
- **Changes:** strategies and folders have no history.

### Accounts: settled

- **`main`:** one list of all accounts, shops too, with filters by name, owner and asset. An account belongs to a category, and
  its page is its transactions. Names, patterns and conduits are in Imports, and a break in its balance is in Reconciliation.
- **v2:** [the list has our own accounts](../../design/ui/accounts.md), by owner, and the rest are found by searching. Everything
  about an account is on its page, beginning with whether it agrees with its statements.
- **Changes:** two accounts can have the same name, and the app adds what tells them apart.
- **Changes:** a merge shows its result before it is done, and always sends future files to the one that stays. On `main` that is a
  tick box, and files are imported again after it.
- **Changes:** a shop has no balance. It says what was paid there.
- **Changes:** there is no opening date and no category of an account, and a regular expression can only be searched for by the
  commands.
- **Stays:** adding, renaming, owners, numbers, a location, deleting all that are empty, orders with their trades, and undoing a
  merge.

### Transactions and their form: settled

- **`main`:** transactions are seen account by account. One dialog adds and edits a transfer, others a trade, a breakdown, a
  link to a reversal and an exclusion.
- **v2:** [a list of all of them](../../design/ui/transactions.md), a page for each, and one form for everything.
- **Stays:** adding and changing a payment or a trade with its date and time, fees and attributes, saying what it was made of,
  "fill in the rest", leaving one out with a reason and putting it back, linking a refund, opening an account at one
  transaction, and filters by date and asset.
- **Changes:** more filters, and what isn't counted yet is in the list. Many can be changed at once.
- **Changes:** a value that a person changed shows what the source says, and can be put back.
- **Changes:** the form closes before the change is worked out, and asks if other transactions change too.
- **Changes:** a purchase can have several refunds, each for a part. There is no choice to leave out both, as both happened.
- **Changes:** what a source gave can't be deleted, only marked as not having happened. What was typed can be removed.

### What needs a person: settled

- **`main`:** Reconciliation has tabs for manual entries and for cards, and each kind of problem has its own screen. Files that
  need a choice are only in the result of an import.
- **v2:** [one list of questions](../../design/ui/todo.md), whatever part of the app they come from. The same question is also
  on the transaction and the account.
- **Stays:** typing many amounts at once, suggested answers with where they come from, also from Koinly, and saying whose card
  it is for all of its payments.
- **Changes:** nothing is imported again after an answer. On `main`, giving a card to an account imports its files again.
- **Changes:** two payments that could be one are asked about. On `main` they are joined or not, and nobody is told.
- **Changes:** a question can be refused for good, or put off.
- **Changes:** the list has only what is open. A card that has an account is on that account's page.

### What the app opens with: settled

- **`main`:** the wizard for a new database, else the screen that was open last, else Accounts.
- **v2:** [the same](../../design/ui/README.md#what-the-app-opens-with), with an [overview](../../design/ui/wizard.md#the-overview)
  where Accounts was.
- **Changes:** the wizard always ends on the overview. On `main` it ends on the screen that the device had open last, even if
  that was with another database.

### The wizard: settled

- **`main`:** strategy catalogue, currency and location, sharing strategies, import folders, API logins. The first-run screen
  starts a database here or on Google Drive.
- **v2:** [the same steps](../../design/ui/wizard.md#the-wizard), with shared strategies before published ones, and a copy in
  the cloud as the last step.
- **Changes:** the first screen also opens a copy from the cloud or a file, without creating a database first.
- **Changes:** every step can be skipped, also the currency.

### A copy in the cloud: settled

- **`main`:** the cloud is checked on request in Settings. A banner says that editing is locked. Upload and Download there
  overwrite the other copy after a question. Closing always asks whether to upload and whether to keep the database here.
- **v2:** the app [looks when the database is opened](../../design/ui/wizard.md#a-copy-in-the-cloud), and every page says how
  it stands.
- **Changes:** of [two copies that differ](../../design/ui/wizard.md#two-copies-that-differ), the one that isn't chosen is
  kept as a file.
- **Changes:** [closing](../../design/ui/wizard.md#closing) asks only if there is something to upload. How hard an upload is
  compressed is set in Set-up, not in that dialog.

### Adding files: settled

- **`main`:** files are staged, then a strategy is applied to each, or to all. Files, downloads and re-imports have dialogs of
  their own. [#1397](https://github.com/NikolayMetchev/money-manager/issues/1397) found the folders confusing.
- **v2:** [one way for everything](../../design/ui/sources.md#adding), with one report before and after. It covers all files and
  downloads of a run together, with the balances they lead to.
- **Stays:** adding one or all, stopping, choosing a strategy, saying that a new account is one there is, folders by device, their
  accounts and what they leave out, downloading everything again, the rows, page, text and tables of a file, requests and
  responses, typing in what can't be read, the time covered and its holes, and removing and restoring, one or many.
- **Changes:** nothing is staged. A file is in use or it isn't, and "ignored" is "left out" or "removed".
- **Changes:** what an import would do is shown with its effect on other sources and on balances. `main` previews one CSV file,
  and shows the effect of downloads and of re-importing only afterwards.
- **Changes:** a changed strategy offers its files to be read again. A hole in the time covered is only called missing if the
  balances say so. A file can be erased.
- **Changes:** a file that no strategy fits stays in its folder ([41](../../decisions.md#undecided)). `main` stores it.

### Pay: settled

- **`main`:** Payslips and P60 are two of the seven tabs of Imports, each with its own list of jobs.
- **v2:** one [place](../../design/ui/pay.md), with a page for a payslip, a year and a pension.
- **Stays:** the list with "To check", missing payslips in their place, the bar, the sums, the running totals with their
  grid, and the forms, also beside the PDF.
- **Changes:** a year has one page. The P60's three-way comparison and the grid of running totals are both on it.
- **Changes:** pensions are new, and so is "There was none" for a month without pay.
- **Changes:** a form fills in what the payslip before had, but only shows what our own sums say. On `main` a P60 or a running
  total can be saved that was never on paper, and then agrees with itself.
- **Changes:** a P60 is expected only if the job has had one. On `main` every year without one is a problem, even this one.
- **Changes:** a correction is a new reading of the same file. The names in the form can be anything, as the strategy for printed
  payslips no longer has to understand them.
- **Changes:** a payslip that doesn't add up isn't listed as pay, and waits to be corrected.

### Search: settled in outline

- **`main`:** filters on some screens, and no search over everything
  ([#205](https://github.com/NikolayMetchev/money-manager/issues/205)).
- **v2:** one search over everything, and a list of all transactions.

### People: settled

- **`main`:** one of the six places: a list of people, with the accounts of each.
- **v2:** the list moves to Set-up, and [a person gets a page](../../design/ui/setup.md#a-persons-page), which any mention of
  them leads to.
- **Stays:** adding, renaming, other names, merging and undoing it, deleting, and taking names to another database.
- **Changes:** a person has one name, not first, middle and last. A person can be a favourite, and their page says what was
  paid between them and us.

### Categories and spending: settled

- **`main`:** a place for the tree of categories, with what the accounts in each hold. A category belongs to an account.
- **v2:** [what the money went on](../../design/ui/spending.md) gets the place: each month and year by category, next to the one
  before. The tree is arranged in Set-up.
- **Changes:** a category [belongs to a payment](../database/transactions.md#categories-settled), so every payment needs one.
  They are given by who was paid, many at once, with suggestions.
- **Changes:** what a category holds isn't shown, as accounts have none. What was spent and what came in is.

### Assets: settled

- **`main`:** a place with a tab for currencies and one for coins.
- **v2:** one list in Set-up, grouped by kind, and [a page for each asset](../../design/ui/setup.md#an-assets-page) with what
  is held of it and what each source calls it.
- **Stays:** finding by any name or code, adding and removing names, and adding and deleting assets.
- **Changes:** a name or code from a file or the catalogue can be refused. The symbol, kind and decimals can be chosen.

### Strategies, connections and folders: settled

- **`main`:** a screen each for the CSV and the API strategies, the catalogue, the shared ones, the connections, and the import
  directories.
- **v2:** [pages in Set-up](../../design/ui/setup-imports.md), with one list of strategies for files and connections.
- **Stays:** adding from the catalogue one or all, sharing on Drive with a choice for each that differs, giving one as a file,
  the steps for making a key and the signing key, and folders on a disk and on Drive.
- **Changes:** what differs is shown before anything replaces a strategy. A strategy that was changed here isn't
  overwritten by "Update all".

### Categories: settled

- **`main`:** a place for the tree of categories. A category belongs to an account.
- **v2:** [what the money went on](../../design/ui/spending.md) gets the place, and [the tree](../../design/ui/setup.md#categories)
  is arranged in Set-up.
- **Stays:** adding, renaming, dragging one into another or to the top, and removing.
- **Changes:** a category [belongs to a payment](../database/transactions.md#categories-settled), so every payment needs one.
  Removing one asks what its payments become, instead of leaving them without one.

### Settings: settled

- **`main`:** one long page. What belongs to the database and what belongs to the device are side by side.
- **v2:** [two halves](../../design/ui/setup.md), each a page of its own for one thing.
- **Stays:** locations with their holidays, the default currency and location, the credentials file and its backup, the
  copy on Drive, the size of the database and running the wizard again.
- **Changes:** sample data goes into a new database, never into one in use. There are no materialized views to rebuild.
  The list of crypto coins is updated as part of the catalogue's list of assets. A copy that isn't chosen is kept.

### The strategy editor: settled

- **`main`:** two editors, one for files and one for APIs, with forms in tabs for columns, accounts, amounts and dates, and
  rules beside them. A sample file is optional, and shows a value under a field. A change is seen by importing.
- **v2:** [one editor](../../design/ui/strategy-editor.md), with the rows, the rules and the resulting record side by side.
- **Stays:** making a strategy from a file, one that covers old and new exports, rules that can be moved, copied and named,
  date formats that are suggested, a PDF's lines beside its rules, a query's columns, choosing a field from a response, request
  signing and paging, and names that are offered while typing.
- **Changes:** there are no field forms. Which column is the date, or the amount, is what a rule says.
- **Changes:** every record says which rule gave each part, and every change shows which records become different.
- **Changes:** an API can be tried before anything is stored.
- **Changes:** what a wording means isn't part of a strategy, but of the [account](../../design/ui/accounts.md). Cards,
  duplicate windows and groups of rows need no settings of their own.

### Comparing and statement balances: settled

- **`main`:** two tabs of Imports → Reconciliation. A comparison has tabs for what is matched and unmatched, and trees in them,
  by account and month. A balance that doesn't agree lists the transactions since the one before.
- **v2:** [Checks](../../design/ui/checks.md), which also counts what [Pay](../../design/ui/pay.md) checks.
- **Stays:** by account and month, linking and making accounts, one at a time or all, ignoring, counting as ours, and choosing
  which of ours it is, with the fee that is missing.
- **Changes:** a match needn't be accepted, so there is no "Accept all". It counts as agreeing, and says how it was found.
- **Changes:** what `main` calls "Copy to Money Manager" is "Count it". It isn't offered for an event that agrees in part.
- **Changes:** "Hide assets Money Manager has never seen" is a part of its own, with its number.
- **Changes:** a balance that doesn't agree says what could explain it, and which accounts have nothing to be checked with.
- **Changes:** the app's own integrity check is new. `main` has none.

### Filtering by owner: settled in outline

- **`main`:** a filter on the Accounts screen.
- **v2:** one for the whole app, which starts with the favourites.

### Accounts with many assets: settled

- **`main`:** every asset takes up room ([#204](https://github.com/NikolayMetchev/money-manager/issues/204)).
- **v2:** a row of the list shows [three assets, and counts the others](../../design/ui/accounts.md#all-accounts). The account's
  page has all that it holds, and folds what it no longer holds.

### Charts: settled

- **`main`:** has none of money over time ([#384](https://github.com/NikolayMetchev/money-manager/issues/384)), other than the
  bars of the pay screens.
- **v2:** an account has [its balance over time](../../design/ui/accounts.md#the-chart), a shop what was paid there each year,
  and Spending has [bars and columns](../../design/ui/spending.md#charts), each with the same numbers as text.

### The terminal and the command line: open

- **`main`:** `mm tui` has Status, Accounts, Transactions and Imports, which share what they show with the app.
- **v2:** keeps that arrangement, for every page. Which pages the terminal has is decided as each is designed.

## What gets harder

- **Pages can't be moved over one at a time.** Nearly all of them read tables that no longer exist.
- **Two answers instead of one list.** Why and History have to be told apart at a glance, or they confuse more than the audit
  screens did.
- **More has to be read for one page.** A transaction with its records, their places and their reasons is many small queries,
  and has to open at once.
