# Features

Status: **for review**. Part of [the plan](README.md).

**Everything that `main` does, and the item that brings it.** A box is ticked when a person can do it in the new app. How each
one works in the new design is in the [differences](../differences/).

## Accounts, people and assets

- [x] Add, rename and delete accounts, one by one or all that are empty: U10, U22
- [x] Merge accounts or people, and undo it: E9, U10, U22
- [x] Owners, and filtering accounts by owner, name and asset: U3, U10
- [x] Other names, patterns and bank details of an account, card numbers included: E2, U10
- [ ] An account with several identities, such as one whose sort code changed: E2
- [x] Fee accounts: D3, E18, U10
- [x] A location for an account, and one for the database, with their holidays: D11, U22
- [x] People, with other names and details: U22
- [x] Currencies and coins, with aliases: U22
- [x] Categories in a tree, changed by dragging: U22
- [x] Balances in every asset, over all accounts: U10

## Transactions

- [x] An account's transactions with the balance after each, filtered by date and asset: U10
- [x] Opening at one transaction, and scrolling through a hundred thousand: A3, U8, U10
- [x] Add, edit and delete a transfer or a trade by hand, with fees and attributes: E8, U8
- [x] Leave one out of the balances, with a reason, and put it back: E8, U8
- [x] Refunds linked to their purchase: E11, U8
- [x] What a payment was made of, such as a payslip: E7, U8
- [x] Say that two records are one payment, or aren't: E8, U8
- [x] Orders on an exchange, and the trades that filled them: E11, U10
- [x] Payments through other accounts, such as Curve and PayPal: E7, S17, S18
- [ ] Amounts in another currency on a card statement: E5, U8

## Files

- [ ] CSV, Excel, QIF, OFX, PDF and SQLite files: S2, S3, S4
- [x] Scanned PDFs, and typing in what can't be read: S3, U12c, U16
- [x] Seeing a file as it is: its rows, its PDF, its text, its tables: U12b
- [x] From a row to its transaction, and back: U6, U12
- [x] Finding the strategy for a file, or choosing one: S1, U12c
- [x] Add one file, or all, with progress, and stop half way: U3, U12
- [x] Read a file again after a strategy changed, and see what will differ: E4, E10, U12
- [ ] Remove what a file made, ignore it, restore it: E4, U12, U12d
- [ ] Folders on disk and on Google Drive, with those inside them: S7, U22a
- [ ] An account for a folder: S7, U22a
- [x] Download a folder again: S7, U12d
- [x] What time is covered by files and downloads, for each account: U12a

## Downloads

- [ ] Connections, with secrets in the password-protected file: S6, U22a
- [x] Download what is new, or everything: S5, U12
- [x] Download and import everything at once: S5, A5, U12
- [x] See what was asked and answered: U12b
- [ ] Wise's signed requests, and the notice where a provider refuses a browser: S5, S15, U31

## Strategies

- [x] All 28 for files and 10 for APIs: S10 to S28
- [ ] Make and change one, and see what it does to a real file: U24, U24c
- [ ] The published catalogue, with updates: S8, U22a
- [ ] Share them through Google Drive, and resolve what conflicts: S9, U22a
- [ ] Give one to somebody as a file: S9, U22a

## What needs a person

- [x] Amounts that only a person knows, with suggestions: E12, U14
- [x] Cards whose number belongs to no account yet: E2, U14
- [x] Comparing with Koinly, Accointing, GnuCash or another database: E13, U18
- [x] Accept or undo a pair, ignore an entry, or count it as ours: E13, U18
- [x] Statement balances, and where they stop agreeing: E14, U18

## Pay

- [x] Payslips of each job, with their earnings and deductions: U16
- [x] Missing payslips, and filling them in: E12, U15a, U16
- [x] Pay that no payslip explains, and net pay that never arrived: E12, E14, U15a, U16
- [x] Year-to-date figures checked against the payslips: E14, U15a, U15b, U15c, U16
- [x] P60s, checked against the year's payslips: E14, S26, U15a, U16
- [x] Correct a payslip or P60 beside its PDF: U15b, U16, U16a

## History

- [x] Who or what changed something, and when, for everything except strategies: U6, U20
- [x] Which sources say what about a transaction: U6

## The app itself

- [ ] Several databases, and switching between them: A1, U22b
- [x] A database on Google Drive, encrypted, that is locked when a newer copy exists: A2, U28
- [x] Choosing what to keep when closing: A2, U28
- [ ] A backup of the password-protected file: S6, U22b, A8
- [ ] The wizard: U28, with the steps for connections and shared strategies in U22a
- [x] It remembers filters and the place that was open: A7, U3
- [ ] What takes up space in a database, and tidying it: D12, U22b
- [ ] Sample data: A6, U22b
- [x] An error in the database is explained instead of crashing: U3
- [x] Back and forward with the mouse buttons, and the keyboard in every picker: U2, U3
- [ ] Windows on Linux, macOS and Windows, with installers: X4
- [ ] Android: U31, X4
- [ ] The browser: U31, X4

## Commands

- [x] `accounts`, `balances`, `transactions`, `people`, `strategies`, `import-dirs`, `status`, `version`: A4
- [x] `sql`, reading only: A4
- [x] `import dirs`, `import apis`, `import all`, `import read-again`, with exit codes: A5
- [x] Text or JSON, quiet or verbose, and passwords without typing: A4, A5
- [x] Showing the lines of a PDF, for someone who writes a strategy: A4
- [x] The full-screen terminal: U30, with more pages in U30a

## New in v2

What people get that `main` doesn't have:

- [x] A list of all transactions: U8
- [x] One search over everything: U29
- [x] Every figure leads to the place in the file where it was read: U6, U6a
- [x] What an import will change is shown before it happens: E10, U12
- [ ] Everything that a person did can be undone: E8, U20
- [x] Spending by category, given to payments: U26
- [x] One filter by person, for the whole app: U3
- [x] What an account is worth, if a source says so: E14, U10
- [x] A dashboard: U28
- [ ] A dark look: U2

## Not carried over, on purpose

| On `main` | Why |
|---|---|
| Converting an old database | [A new one is started](../differences/database/README.md#existing-databases) |
| A category for a whole account | It [belongs to a payment](../differences/database/transactions.md#categories-settled) |
| Hidden accounts for Koinly | [Compared without them](../differences/database/reconciliation.md#external-account-reconciliation-settled) |
| The history of strategies | [Nobody needs it](../differences/import-engine/strategies.md#audit-of-strategies-settled) |
| The screen of pass-through accounts | A [fact about an account](../differences/ui/README.md#where-each-screen-goes) |
| Recalculating balances by hand | The app keeps them right by itself |
