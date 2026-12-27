# Tests

Status: **for review**. Part of [the plan](README.md).

**No test of `main` is dropped without a reason.** It had 3,058 of them when this plan was made, apart from those of the build
itself. 465 test things that stay. The other 2,593 are about something that changes.

**What is kept is the case, not the code.** A test that gives a Curve file and a PayPal file to the importer, and expects
PayPal to end at zero, is about a real mistake that was once made. Which table it looks in to find that zero doesn't matter.

| An old test | Becomes |
|---|---|
| Gives a file to the app, and looks at what comes out | The same file, and the same balances, transactions and report |
| Clicks through a screen | The same task, done on the new page |
| Checks one function, whose job still exists | The same inputs and results, for the function that has the job now |
| Checks one function, whose job is gone | The case it was written for, tested through the engine. If there is none, it is listed [below](#when-the-outcome-differs) |
| Checks that a query or a table behaves | What the app needs from it |

Tests often repeat each other at several levels. Two old tests can become one, if it would fail wherever either of them would.

## Where they go

Each group has a box, which is ticked when all of its cases are covered.

[tests-by-name.txt](tests-by-name.txt) lists every test of every group. When v2 covers one, its line says so:

```text
the old test -> core/engine/src/commonTest/kotlin/com/moneymanager/core/engine/SomeTest.kt: the new test
```

The old tests went with the old app (X6), and with them the check that compared the list with the code. Read one on
`main`, and keep the list and this page in step by hand.

### Kept as they are

- Reading files, numbers, archives, the password file and the other tools in `utils/`: 299
- Background tasks and their progress in a terminal: 59
- Google Drive and its sign-in, folders on disk: 43
- The build, scripts and devices in `tools/`: 57
- Business days: 7

### Database

- [ ] Assets, amounts, devices and other basic types: **61**. F1, D4, D10
- [ ] Creating, opening, backing up and shrinking a database, and its drivers: **17**. F2, D12
- [x] Balances that are worked out ahead: **12**. A3: the same balances, however they are read
- [ ] Names of tables and files, and indexes for lookups: **7**. F2
- [ ] Where things came from, and their history: **25**. D3, D5, E16
- [ ] Accounts and their merges, people, fee accounts, mappings: **62**. D3, E2, E9
- [ ] Currencies, coins and aliases: **28**. D4, E3
- [ ] Files, downloads and connections as they are stored: **40**. D1, D2, D10
- [ ] Devices, locations and settings: **16**. D10, D11
- [ ] Transactions, links between them, fees by hand, breakdowns, orders, pending entries: **47**. D7, D8, D9, E11, E12

### Engine

- [ ] What an import writes, and what is kept of it: **132**. E1 to E9
- [ ] Matching: **78**. E5, E6, E17
- [ ] Comparing with another program, balances, payslips and P60s: **150**. E12, E13, E14
- [ ] Re-importing gives what a fresh import gives: **19**. G4, E4, E16

### Sources

- [x] Rules and conditions: **33**. S1
- [ ] Strategies as files: reading, writing, sharing: **98**. S1, S8, S9
- [ ] Adding a file again, removing it, replacing it: **50**. E4, S2, S7
- [ ] Folders: **36**. S7
- [ ] Files of one bank, card or exchange, from the file to the balances: **353**. S10 to S28
- [ ] Reading rows, PDFs, spreadsheets and SQLite files: **241**. S1 to S4
- [ ] Downloads of one bank or exchange, from the answer to the balances: **106**. S13 to S24
- [ ] Downloading in general: **143**. S5, S6

### Around the app

- [ ] Opening databases, the cloud copy: **62**. A1, A2, A8
- [ ] Queries, commands and their JSON: **94**. A3, A4, A5
- [x] Sample data, the database for speed tests, the coin list: **7**. A6, S8
- [ ] The support for tests: **10**. With what it supports

### Pages

- [ ] What screens show, apart from how it looks: **29**. U6 to U28
- [x] The terminal: **24**. U30
- [x] Shared parts: pickers, dialogs, going back, passwords: **46**. U2, U3
- [ ] Transactions: the list, the form, links and orders: **62**. U8, U10, U14
- [ ] Accounts, categories, assets: **82**. U10, U22, U26
- [x] Audit screens: **8**. U6, U20
- [x] Editors of strategies and rules: **92**. U24, U24a, U24b, U24d
- [ ] Files, downloads and the timeline: **111**. U12, U12a, U12b, U12c, U12d, U12e
- [x] Payslips and P60s: **65**. U16, U16b, S3
- [ ] Reconciliation: **54**. U14, U18
- [x] Settings: **9**. U22a, U22b
- [ ] Whole journeys through the app, the wizard, errors: **87**. The page where each journey ends

## New kinds of test

What `main` doesn't have, and the new design makes possible:

| Test | Item |
|---|---|
| The same files give the same balances in both apps | G4, S10 to S29 |
| Files in any order, or twice, give the same result | E16 |
| Made-up histories, where the right answer is known | E16 |
| Every rule of the design holds at the end of every test | D13 |
| The history of an account, replayed, gives the account | E16 |
| Pictures of pages, in light and dark | U2 |
| Queries and imports within a time limit | A3, E17 |

## When the outcome differs

Every case where v2 gives something else than the old test expected, and why that is right. The kinds that are already known
are in [what must not change](../differences/database/README.md#what-must-not-change) and [what will behave
differently](../differences/import-engine/README.md#what-will-behave-differently).

| Test | `main` | v2 | Why |
|---|---|---|---|
| Import commands: planSummaryNamesOnlyWhatChanged | An import's summary leaves out the counts that are zero | It says all three, as in "1 made, 0 changed, 0 removed" | One line that always reads the same |
| Breakdown: aBreakdownIsImportedWhenAnItemCameFromAnImport | Items that a source gave are marked as imported, and can't be edited as typed ones can | What a person types about an amount is shown instead of what a source itemised, which stays in Why | The form edits every amount the same way |
| Timeline: accountModeFallsBackToUnknownAccountLabel | A file of an account that is gone has the row "Unknown account" | There is no such row | A line of a statement can only be in an account that exists |
| Timeline: axisExtendsToTodayAndRowsGetLeadingAndTrailingGaps | Every row has a gap from the first day of any row to its own first | An account has no hole before its first source | Nothing says that an account was open before it |
| Files: strategy reads the applied strategy else the matched one and null means none | A file that waits is listed under the strategy that would read it | It is listed under the strategy that read it, else under none | Nothing is kept of how a file would be read until it is read |
| Database shrinking: truncateEmptiesMaterializedViewsAndFullRefreshRebuilds; truncateDropsTransferAttributeIndexesAndFullRefreshRestoresThemAsInTheSchema | An upload empties the balance views and drops indexes, and both are rebuilt afterwards | A copy is compacted and nothing is emptied or rebuilt | v2 stores no views that a balance is read from, so a copy has nothing derived to take out |
| Strategy editor: aLegCanBeMadeAMemberOfALinkedGroup; choosingLinkedSwitchesTheAssemblyAndHidesTheLegWindow; aLinkedGroupEditsItsRelationshipType; aLinkedGroupIsCompleteOnlyWithARelationshipTypeAndAnAnchor | Rows join a named group with a role, and a linked group has a relationship type and an anchor | Rows are one record by a key, and a line says what it is part of | There are no groups to set up, only records and lines |
| Strategy editor: aTradeGroupCanPairItsLegsAcrossStagedFiles; aCrossFileTradeGroupNamesTheAssetAnUnpairedLegIsBookedAgainst | A group is paired across files, and a lone leg is booked against a named asset | Each file says its own line, and nothing is set | Lines of one movement are matched whatever file they came from, and a side that is missing is a gap |
| Strategy editor: anApiTransactionCounterpartyCanBeMarkedBuiltIn | A counterparty is marked as one account for every record that names it | Nothing is marked | A name is the same account wherever it is said |
| Strategy editor: aManualEntryNamesTheAccountItBooksAgainst | A typed amount names the account it is booked against | What is missing has a name and a kind | The account is chosen when the amount is typed |
| Strategy editor: aForeignAmountNamesWhenItMoved | A foreign amount says when it moved | Only a balance or a worth says when it held | A record has one time |
| Strategy editor: duplicatingAndRemovingKeepEachOpenedRuleOpen | Several rules are open at once | The chosen rule is the one that is open, and a copy is chosen | The chosen rule is also what marks the row and the record |
| Strategy editor: switchingKindsKeepsTheWindowsLengthAndTypingChangesIt; the duplicate tolerance field edits the strategy and invalid text blocks saving | Time windows are set in seconds or business days, and a tolerance for doubles | Only business days apart, under About | Matching has one window, in days |
| Strategy editor: default category survives on the target account | A strategy gives an account a category | A strategy names no category | A category is a person's, and is given on the account or the payment |
| Strategy editor: an exchange numbers its data endpoints as the endpoints tab does | Rule lists are numbered as the endpoints are | A request has a name, and its rules are shown with it | There is one place for a request and its rules |
| Strategy editor: people download forbids owns-all-accounts together with ancestor expression | Two settings of a download of people can't be set together | There are no such settings | Who owns an account is what a rule says of it |
| Strategy editor: changing transaction timestamp format clears an obsolete custom pattern | A time has a named format and a custom pattern, and one clears the other | A time has one list of formats | There is nothing that can be left behind |
| Strategy editor: credit-debit amount mode round-trips and validates; switching amount mode clears the columns of the other mode | An amount is one column or two, chosen by a mode | An amount is a value, such as the first that isn't blank of two columns | One control for every value |
| Strategy editor: a strategy naming its source account says it can not be left for each import; a strategy naming its source account can not be saved without one | A strategy names one of our accounts | A strategy never names one | The account is chosen with the file or said by the source |
| Strategy editor: state holder seeds itself from a strategy and drops missing columns | A column that the sample file lacks is dropped | It is kept, and the check says that the file has no column | A save never changes what wasn't touched |
| Strategy editor: the rules must name the target account and be complete before saving | A strategy without a target account can't be saved | It can, and a record then has one side | A source may say only one side |
| Strategy editor: suggestFallbackColumns prefers Type column over others; suggestFallbackColumns excludes ID columns; suggestFallbackColumns excludes Date and Amount columns; suggestFallbackColumns returns empty list when no rows have blank primary column; suggestFallbackColumns returns empty list when primary column not found; suggestFallbackColumns returns empty list when rows is empty; suggestFallbackColumns prefers Type over lower coverage columns; suggestFallbackColumns handles all blank fallback columns; suggestFallbackColumns excludes primary column from candidates; suggestFallbackColumns prefers Category column | Columns to fall back on are suggested for rows where the first is blank | None is suggested. The guess takes a description and a name, and the value's form adds columns in order and shows what each row gives | What fills a blank is what a person reads on the row |
| Strategy editor: a file matches when the strategy imported it or selection routes it there | The samples offered are the files that were read with a strategy and those that would be | The files that were read with it are offered, and a waiting one is opened from its own page | A file that waits says on its page how near each strategy is |
| Strategy editor: editing drops a file name saved as an identification column | A save takes the file name out of the columns | It is kept, and the check says that the file has no such column | A save never changes what wasn't touched |
| Strategy editor: declared columns a sample lacks are numbered after its own | Columns have numbers | Columns are named, and have none | Nothing is counted that a name says |
| Strategy editor: with no line rules each line is a row; a new strategy over a PDF import is a PDF strategy over the line columns | A PDF with no line rules has a row for each line | Its lines are shown, and there are no rows until a rule is made from one | A line isn't a payment until a rule says so |
| Strategy editor: a column keeps its id while the rules change | Columns have ids | Columns are named, and have none | Nothing is counted that a name says |
| Strategy editor: a CSV strategy has no line rules; the rules tab shows the line rules above the row rules | Line rules are only a PDF's, shown with the row rules | Lines above a heading can have text rules too, and text rules are a section of their own | One kind of rule reads any line |
| Categories: createCategoryDialog_showsProgressAndLocksTheForm_whileSaving | The dialog stays, locked, until it is saved | The dialog closes, and the page says that it is working | A change is previewed and saved from the page, as everywhere |
| Categories: categoriesScreen_opensEditDialog_whenEditButtonClicked | A button on each row opens a dialog | The row opens the page of the category | Every thing has a page |
| Categories: categoriesScreen_doesNotShowEditButton_forUncategorizedCategory; categoriesScreen_displaysUncategorizedCategory | There is a category called Uncategorized that can't be changed | A payment has a category or has none | A category that is none is not a category |
| Terminal: listsAccountsLiveAndFiltersThemThroughTheSharedPresenter | A filter can be a pattern, and a shadow account can be shown | A name is looked for as written, and what only compares is in no list of accounts | As in the window |
| Terminal: picksOwnersAndAssetsAndGroupsByOwner | A key groups by owner, and a joint account is under each of them | Accounts are always grouped by who owns them, and a joint account has a group of its own | As in the window |
| Terminal: browsesAnAccountFromTheAccountsTabWithPagingRangesJumpsAndDetail | An account opens in the Transactions tab | An account has a page of its own | As in the window |
| Categories: categoriesScreen_displaysChildCount_whenCategoryHasChildren | A row says how many are inside | A row says how many payments it and those inside it have | The tree already shows what is inside |
| Assets: assetsScreen_addAlias_keepsTheDialogOpenWithTheReasonWhenRefused; assetsScreen_removeAlias_saysWhyWhenItFails | The dialog says why | The dialog closes and the page says why | A refusal is shown where the change was asked for, as everywhere |
| Audit screens: sourceAndFieldUpdateIndependently | A field and what it came from are drawn apart, and say that the source is missing until it is read | An entry of the history is read and drawn whole | Every change has its cause, so none is missing |
| Audit screens: aCopyNamesItsFileWhereNothingOpensIt | A copy names its file as plain words where no screen can open it | The words lead to the source everywhere | Every place that shows a history can open a source |
| Rules: identical actions in one strategy or several are one definition; actions under one name that differ conflict whichever strategy holds them; the same name under another relationship type is another key | A manual entry is defined by every rule that asks for its name, and rules that disagree are a conflict | A gap is a name and a kind on the record that has it | Nothing defines a gap across rules, so there is nothing to agree on or conflict |
| a refresh writes only the rows that changed | A refresh of the stored balances writes the rows that changed | Nothing is worked out ahead: balances are added up from the legs when they are read | There is no stored balance to refresh |
| goToOpensTheFileFilteredToTheCardsRows; cardOwnedByAnAccountIsListedAsAssigned; cardMatchedOnlyByAPatternPointsToTheAccountEditor; explainsWhenNoStrategyReferencesCards | A tab lists every card, assigned or not, with links to its files and to the account editor | To do asks only about a card that no account has, and a card of an account is on the account's page | A question is what waits for a person. What is settled is looked at where it belongs |
| reopening Manual Entries shows the suggestions found before without looking again; a bar with the step shows while the suggestions are being found and goes when they are; suggestions are reused for the same pending entries until the database is written to; the last suggestions are shown while fresh ones load only when nothing was written since | Suggestions take long to find, so they are cached and show a progress bar | They are read with the question, and nothing is cached | Finding them no longer matches everything again |
| rules disagreeing about one entry name show the conflict and take no amounts | Rules that disagree about an entry take no amounts | Nothing to disagree about: a gap is a name and a kind on its record | As for the rules above |
| Rules: two flips cancel | A flip swaps source and target, twice is none | There is no flip | A line gives or receives by the sign of its amount, so nothing is swapped |
| Rules: structural ops never hold for a flat row | `EXISTS` and `MISSING` test the shape of an item | A condition tests a value: blank or not | A path that isn't there is blank, in a row or an item alike |
| Rules: a blank suffix never hides a real one | A strategy's suffix list strips an asset code | A case's pattern rewrites the code | There is no suffix setting, so there is no blank suffix |
| Rules: switching op keeps only the operand the new op uses | The editor drops the operand the new op doesn't use | A condition with two tests is refused with a message | The format says what is wrong; what an editor keeps is the editor's own concern (U12) |
| importReimportForceRunsFilesNothingTheyReadChanged | `--force` re-imports files that nothing has changed | Reading a file again writes what differs, and there is nothing to force | A second reading of the same file with the same strategy adds nothing, so there is no copy to redo |
| importDirsDownloadOnlyStagesWithoutImporting | A file can be staged and imported later | A file is read and added in one request | v2 keeps no staged files: a file that can't be added is left where it is, and listed |
| Windows: an elapsed window is clock time on any calendar | A window is clock time or business days | A window is business days | Every source's records are matched by date; clock time only kept exchanges' trades apart, which a record's key and `within` now do |
| Windows: ranges meet when they overlap or their nearest ends are in the window; widening covers every instant the window could match; widening on a calendar in another zone still covers every instant the pair calendar matches | Records are compared as instants, widened by the window | Records are compared by date | A business day is a date; widening instants to dates was only needed to compare them as instants |
| Windows: business days have no bound without a calendar or on one that never opens | No calendar means no bound | No calendar means weekends only | A window always ends, so a record can't match one from years before |
| Transactions: navigatingToAnExcludedTransfer_showsItWhileOtherExcludedRowsStayHidden | What is left out of the balances is hidden, except the one gone to | It is listed, struck through, like every other | The [list](../design/ui/transactions.md) is where somebody looks for a payment that is missing from a balance |
| Choosing a strategy: an exact column match still wins over a tolerant candidate; filename match beats higher content score; content ties between filename matches break by score; signal-less strategy is the fallback when no signals match; empty rows fall through to fallback tier; fallback ties break deterministically by name | Strategies are ranked by file name, then content score, then as a fallback, and the best is taken | Every strategy whose columns and conditions hold fits, and if several do, a person chooses | [A strategy never has a priority](../design/import-engine/strategies.md#recognising-a-file): if two often fit the same files, one of them lacks a condition |
| Choosing a strategy: content match above threshold selects strategy when filename does not match; content match below half the sample is rejected | A content rule must hold for half the sampled rows | A condition must hold for at least one row | A share of the rows depends on which rows were sampled; one row that says it is enough, as the design says |
| Choosing a strategy: malformed filename regex is ignored rather than failing selection | A pattern that isn't one never matches | The strategy is refused with a message, so it can't be installed | A strategy with a broken pattern is a broken strategy, and S1's checker says so |
| PDF rows: raw lines stage one row per line | A PDF no strategy reads is staged as one row per line, to write a strategy against | A PDF no strategy fits is not recognised; its lines are what was read, kept with the file | The lines are the PDF's text, not a sheet: a strategy is tried against them directly ([PDFs](../design/import-engine/strategies.md#pdfs)) |
| PDF rows: the rules hash changes with the rules | A hash of the text rules says when the rows must be made again | The rows are made from the kept lines whenever the file is read | Nothing is kept that the rules made, so there is nothing to make stale |
| Download windows: a negative overlap is clamped so it can never skip past the watermark; zero overlap starts exactly at the watermark | Each strategy sets its overlap, clamped at zero | The overlap is always a week | Every provider can change a payment after it first appears, and a strategy that could set no overlap would miss those changes; [only what is new](../design/import-engine/downloads.md#only-what-is-new) |
| Strategy library: csv strategy round-trips with its per-strategy account mapping - keyed by name - no duplicates | A strategy's file carries its account mappings | The file carries only the strategy, and adding it by name still replaces the one of that name | [What is about one person stays out of it](../design/database/strategies.md#sharing): what a wording means is kept with the account |
| Strategy library: a QIF strategy is classified as QIF - a plain one as CSV; a PDF strategy is classified as PDF and round-trips its line rules in order | The library sorts its files into CSV, QIF, PDF and API strategies | A strategy is one kind of file, whatever it reads | There is [one format](../design/import-engine/strategies.md); that rules keep their order is S1's tests' to check |
| Names for another database: global mappings are listed as one file once there is one; a global mappings file names the accounts it lacks; applying global mappings creates the missing account and never duplicates a mapping; applying global mappings uses the account the person picked; a pass-through definition and the asset list name no account to resolve; global mappings hash ignores mapping order and version | A file of account mappings names the accounts it lacks, and adding it creates them or uses the one a person picks | A names file makes no account: once a source names one of its names or numbers, the rest of its entry is known | [It is a list of what exists, like a catalogue](../design/database/entities.md#taking-names-to-another-database), so it needs no questions answered |
| Strategy files: parsing reports every account category and currency the database lacks; parsing leaves out what already exists and the uncategorized category; creating from an export makes each entity the person asked to create and maps to it; creating from an export maps a reference to the existing entity the person picked | Adding a strategy asks for the accounts, categories and currencies it names | Adding one asks nothing | A strategy [holds no ids](../design/import-engine/strategies.md#what-a-strategy-cant-do), only names a file uses too, which are recognised like any file's |
| Strategy files: csv hash ignores the version stamp; legacy account currency mapping drops out of exports and their canonical hashes | A file carries a version stamp, and a field that is gone is dropped when it is read | No stamp, and a field this version doesn't know is refused, naming it | [A strategy written for another version is refused](../design/database/strategies.md#sharing), as an ignored field would be a rule that silently does nothing |
| Strategy library: remote-only strategy is AVAILABLE and only imported when selected | A strategy in the library is offered, and added when picked | Each database that syncs with the library has every strategy in it | The library is how one person's databases [keep the same strategies](../design/database/strategies.md#the-library-in-the-cloud); a strategy for someone else is given as a file |
| Strategy library: busy flag is cleared when a sync operation fails; reconnect forces a fresh sign-in even when already signed in; reconnect fails when the library is not connected | The library keeps a busy flag and signs in again | The library is given a folder that is signed in | Signing in and showing that it is busy are the screen's (U22a), and the Drive connection's that the folder comes from |
| Settings: aConflictOffersBothDirectionsAndAPullableRowATickbox | A row that only Drive has is ticked to be taken | Sync takes every strategy that only one side changed | [Sharing](../design/ui/setup-imports.md#sharing-between-devices) asks only about what both changed |
| Settings: theAssetListAndADatabasesOwnAssetsReadDifferently | The library holds the asset list and a database's own assets, told apart by name | The library holds strategies only; own names are a file taken from People, and the published list is in the catalogue | [Taking names to another database](../design/database/entities.md#taking-names-to-another-database) |
| Settings: truncatesToOneDecimalPlace | What takes up space is shown in percent of the file | Each part is shown with its size | A person asks how large it is, not what share |
| Settings: maintenanceOperationsShowHowLongTheyTook | Buttons to reindex, vacuum, analyze and refresh the views, each with how long it took | One button, Tidy up, which says how much smaller the database is | v2 has no views to refresh, and the rest is not a person's to do |
| Settings: updatingTheCryptoListReportsTheCountThenTheFailure | A button updates the list of coins | The list comes with the catalogue | [The catalogue](../design/ui/setup-imports.md#the-catalogue) is where published lists are taken from |
| Starling: a reported balance in an unknown currency fails its item only; an item in an unknown currency fails on its own and the rest still import | A currency code no asset has fails the item | It is a new asset, shown by its code | [When nothing fits, the asset is new](../design/import-engine/accounts.md#assets): only an amount with no asset at all is set aside, and a code is one |
| Wise: a refunded row imports as a zero-amount transfer | A refunded row books a transfer of nothing | It is left out | A line of nothing moves no money, so it is no event; the rows that refunded it are what happened |
| Wise statement: a payee name already in use gets the account number in its name; a new account takes a name nothing holds even when the name with the number is taken | A new account's name is made unique by adding its number | Two accounts may share a name | An account is known by its identifiers, not its name, so a name never has to be unique and nothing is renamed to make it so |
| Wise statement: an account number differing only in case is another number | `nl91…` and `NL91…` are two accounts | They are one | An IBAN is the same number in either case and is stored in capitals without spaces ([identifiers](../design/import-engine/accounts.md#identifiers)) |
| Wise API: wise profiles balances and statements import into accounts and transactions | The balance's account is named after its currency (`GBP`) | It is the one `Wise` account, holding every currency | Every Wise source books into one account that holds an asset per balance, so the CSV exports and the API name the same account |
| Revolut: a manual entry cannot name the placeholder or the known currency | A manual entry naming the placeholder account, or the currency the row already has, is refused | The answer to a gap is lines like any other: one naming no account is taken, and what was received waits on Unidentified in the currency the person named | An answer says what a person knows; naming the currency without the account is still worth keeping, and Unidentified shows the rest is unknown |
| PayPal: payPalExportAlone_keepsTheUnidentifiedCardFundingVisible; legacyExport_excludesNonMovementsAndTheWithdrawalEcho | Card and bank movements, which the export doesn't name, go to the placeholders `PayPal Card Funding` and `PayPal Bank Transfers` | They wait on Unidentified until the card's or the bank's statement names them | A placeholder made from the export's wording is an account nobody has; [Unidentified](../differences/database/README.md#what-must-not-change) shows what is still unknown |
| PayPal: eachCardDeposit_isLinkedToThePaymentItFunded_asOneChainThroughPayPal; cardStatementFirst_thenPayPalExport_stillLinksEachDepositToItsPayment | Each card deposit is linked to the payment it funded, as one `pass-through` chain | Two transactions, the card to PayPal and PayPal to the shop, with the same balances and no link | The export doesn't say which deposit paid for which payment when several share a second, and v2 has no pass-through chains ([PayPal's export](../differences/database/transactions.md#pass-through-accounts-curve-paypal-settled)) |
| Amex through PayPal: payPalCharge_isAChainThroughPayPal; reimport_rebuildsTheChain | The built-in pass-through definition makes the charge American Express to PayPal and PayPal to the merchant, linked | Once PayPal's pattern is known, from a PayPal file or typed, American Express pays the merchant; PayPal has no legs and its balance is the same | [PayPal's account shows only what PayPal's own file has](../differences/import-engine/strategies.md#paypal-and-curve-on-other-cards-statements-settled) |
| PayPal API: paypal exchanges its client credentials for a bearer token and imports per-currency accounts; an account id rewrite that merges two accounts fails the import instead of merging them | An account for each currency (`PayPal GBP`), a fee account for each (`PayPal GBP Fees`), a conversion through `PayPal Currency Conversion`; a rewrite that gives two currencies one account fails | The one `PayPal` account holds every currency, with one fee account, and a conversion is one trade | Every PayPal source books one account, so the [activity download and the API count each item once](../differences/import-engine/strategies.md#paypal-settled) |
| shadowAccountsAreReachableByIdOrWithIncludeShadow | A comparison's account lists its transactions, by id or with `--include-shadow` | A comparison's account has no transactions; it is listed by `accounts --include-comparison` | What a comparison says is never booked, so there is nothing of ours to list |
| importDirsListTopLevelFoldersWithTheirSubfolders | Every folder inside an import folder has a row of its own | A folder is listed once, with the accounts set for paths inside it | A folder inside one is a path, not a thing with settings of its own |
| ambiguousOrUnknownNamesAreUsageErrorsListingTheCandidates, its `transactions` without `--account` | A usage error | Every account's transactions | A transaction is printed with all its amounts, so it needs no account to be read from |
| aDateStartsAtLocalMidnightAndAToDateIncludesItsDay; anInstantIsTakenAsIs | A bound is a date in the local zone, or an instant | A bound is a date | A transaction has a date, not a time |
| Reconciliation: aFocusRequestOpensTheWalletAndMonthItNamesAndIsConsumed; aFocusRequestOnASettledMovementOpensTheMatchedTab; aFocusRequestScrollsToTheMovementFarDownTheList | A link from another tab opens the wallet and month of a movement and scrolls to it | A link opens the event's own page | Every event of a comparison has a page |
| Reconciliation: acceptAllAtEveryLevelStoresEveryNearMatchBeneathItInOneBatch; acceptAllOnTheNearSectionStoresOnlyTheNearMatchesItLists; acceptAllReloadsLegsOnlyAfterTheLastChunk; theMatchedTabOffersAcceptAllForAutoMatchedRows; theNearMatchesAcceptAllOffersOnlyTheNearMatchesItLists; theBulkButtonsAreDisabledWhileABulkRunIsInProgress; matchedAcceptAllStoresOnlyTheNotAcceptedMatchesOnScreen | Matches are accepted, many at once | A pair that nearly agrees already agrees, and only one row is confirmed or refused | Nothing waits for a yes, so there is nothing to accept in bulk |
| Reconciliation: thePickerOffersOnlyUnclaimedLegsAndStoresTheSelection; pickerListsUnclaimedLegsOfTheWalletWithinTheWindowOldestFirst; pickerShowsALegASiblingWalletsNearMatchClaims; pickerShowsExactAndStoredMatchesWithoutAllowingReselection | Only what no match claims can be chosen | Everything near is shown with its partner and can be chosen, unless a person paired it | [Comparisons](../design/ui/checks.md#comparisons): a wrong pair is put right where it is seen |
| Reconciliation: tabsShowOnlyWalletsWithOrWithoutASuggestion; createNewAccountOpensTheDialogPrefilledWithTheWalletName; anAutoLinkInterruptedByItsOwnLinkUpdateIsNotReportedAsAFailure | Unlinked wallets are in tabs, a new account opens a form, and links by name are written | One list, a new account takes their name at once, and a link by name is worked out and not written | [Whose account is it?](../design/ui/checks.md#whose-account-is-it) |


| Curve: curveCsvRow_isAChainThroughCurve_supersedingTheCardsGuessedMerchant_andForeignRowStandsAlone; curveCsvRow_reconcilesAgainstFundingLegByCardNumber_evenWhenMerchantDiffers; curveCsvImportedFirst_thenTheCard_reachesTheSameResult | A row the card's statement doesn't meet is paid from the placeholder `Curve card 7721`, and a met one is a chain whose card leg is excluded | The card's side waits on Unidentified until the card's statement meets it; a met row is one transaction, the card to Curve to the merchant, with the same balances | A placeholder named after four digits is an account nobody has; Curve's record is [matched in two halves](../design/import-engine/matching.md#a-payment-through-other-accounts) and no transaction is excluded ([Curve](../differences/import-engine/strategies.md#curve-settled)) |
| Curve: curveTransactionsExport_reconcilesByCard_tracksCurveCash_andSkipsOverlap; assigningUnmatchedCard_addsItToTheAccountSet_andReconcilesTheCurveSpend | Curve Cash is the asset `CURVECASH`, and the card's funding reference is listed on the Card Last-4 tab until it is given to an account, which re-imports Curve's file | Curve Cash is `CPT`, Curve's own code; a person gives the card's account its last four digits, and the row's card side moves there without reading the file again | A provider's code needs no invented ticker, and [card numbers](../differences/import-engine/strategies.md#card-numbers-settled) are an identifier of the account |
| Curve: aStrategyCanNotStopSettingItsSourceAccountOrCurrency; reimport_rewritesARowImportedAsAPlainSpend_intoAChain | The editor refuses a Curve strategy without its source account or currency field, and a strategy without the conduit rule books card to merchant until the conduit is added back and the file re-imported | A strategy is lines, checked when it is saved; Curve's account is the record's own line in each Curve strategy, so there is no conduit rule to take away | Field mappings and conduit rules are gone ([one rule list](../differences/import-engine/strategies.md)) |
| Curve: a Curve export selects the Curve CSV strategy | Both exports select `Curve CSV` | The older export selects `Curve Transaction History CSV` | The two exports share no column, and a CSV strategy is recognised by its columns ([Curve](../differences/import-engine/strategies.md#curve-settled)) |
| Freetrade: an ISA export books cash and shares on the ISA account; a dividend and a withdrawal stay cash whatever ticker and quantity they name; a top-up with no bank payment of its amount near it stays on its placeholder | A top-up or a withdrawal the bank's record doesn't meet is booked against `Freetrade Top Ups` or `Freetrade Withdrawals` | It waits on Unidentified | A placeholder account says only that the other side is unknown, which is what Unidentified is ([Freetrade](../differences/import-engine/strategies.md#freetrade-settled)) |
| Freetrade: the strategy applied by hand to a file naming no account type errors rather than guessing | A person can apply the strategy to a file it doesn't fit, and each row is an error | A strategy is only applied to a file it fits, so the file isn't recognised | A person chooses only among the strategies that fit ([Recognising a file](../design/import-engine/strategies.md#recognising-a-file)) |
| Freetrade: a row of an unknown type is an error rather than dropped | The row is an error and the rest of the file is imported | The file is refused, and nothing of it is saved | A request is saved whole or not at all, so a balance is never partly right |
| Celsius: money in and out moves on the Celsius account in UTC | A transfer in comes from `Celsius Deposits` and a withdrawal goes to `Celsius Withdrawals` | Both wait on Unidentified | Celsius never says which wallet the coin came from or went to, which is what Unidentified is ([Celsius](../differences/import-engine/strategies.md#celsius-settled)) |
| Crypto.com: a blank card acceptor name routes to the top-up placeholder - not a blank account; a positive card load credits the card from the top-up placeholder - not a merchant lookup; viban_deposit is external counterparty into Cash; viban_withdrawal is Cash to external counterparty; card top-up row credits the card from the unidentified top-up placeholder; old-format card top-up described as GBP - GBP also uses the top-up placeholder | A card top-up comes from `Crypto.com Card Top Up`, and a bank deposit or withdrawal is with an account named for its description, `GBP Deposit (via FPS)` | All of them wait on Unidentified | The exports never say which account, and an account named for a description is a guess that matches no other record ([Crypto.com](../differences/import-engine/strategies.md#cryptocom-settled)) |
| Crypto.com: a CRV_ card acceptor name is routed through the Curve pass-through - not a raw junk account | The built-in pass-through makes the payment the card to Curve and Curve to the merchant | The card pays `CRV*` and the merchant's name, and Curve's pattern, from a Curve file or typed, sees through it | [Curve's account shows only what Curve's own file has](../differences/import-engine/strategies.md#paypal-and-curve-on-other-cards-statements-settled) |
| Crypto.com: card spend in an unknown foreign currency is an error - not a silently mispriced row | The row is an error | The merchant is paid in that code, and the card exchanges its pounds for it | [A code belongs to the source that uses it](../design/database/assets.md), so a code nobody has explained is still Crypto.com's, and a person can say what it means |
| Crypto.com: a conversion whose two codes an alias joined is an error - not a transfer that loses the credited amount; two codes an alias joined for one amount stay a plain transfer between the accounts | An alias joining two codes makes a conversion between them an error, or a plain transfer when the amounts are one | Each code is the provider's own, so the row is an exchange between the two codes | [There is nothing called an alias](../design/database/assets.md) |
| Crypto.com: dustConversion_manyDebitsOneCredit_linkedThroughConversionsAccount; walletSwap_oneToOne_linkedThroughConversionsAccount | The coins go out to `Crypto.com Conversions` and the new one comes back from it, as transfers linked by a `conversion` relationship | One trade in the wallet, with a line for each coin | An exchange of assets is one transaction ([Crypto.com](../differences/import-engine/strategies.md#cryptocom-settled)) |
| Crypto.com: reimport_convertsOldSingleLegTransferToTrade | Importing a file again turns a transfer an older version booked into a trade | Nothing to turn: v2 starts from an empty database, and its records are what the strategy reads now | [Importing the same file again](../design/import-engine/batch.md#importing-the-same-file-again) |
| Crypto.com: rerunningAnotherFile_leavesTheSeparatedRecordOfAStoppedRerunStanding | A re-run stopped part way leaves a record a person separated standing | There is no re-run to stop: a request is saved whole or not at all, and a person's decision stays with the record | [Importing the same file again](../design/import-engine/batch.md#importing-the-same-file-again) |
| Crypto.com: importAll_marksHeaderOnlyFileAsImported | A file of headings alone is marked imported | It is not recognised | Crypto.com's exports share their headings, and only a row can say which export it is ([Crypto.com](../differences/import-engine/strategies.md#cryptocom-settled)) |
| Crypto.com: conversionRow_getsImportedStatus_notLeftAsError | Each row gets a status, imported or an error | There are no row statuses: the file is saved whole, the exchange with it | A request is saved whole or not at all, so a balance is never partly imported |
| Crypto.com: re-importing an order whose status changed updates it in place and bumps the revision | The order is updated in place and its revision goes up | Every record of the order is kept, and the newest says what it is | [Orders](../design/import-engine/strategies.md#orders) keep what each download said |
| Crypto.com: a value with more precision than the asset's scale fails the import instead of rounding | The import fails | Its item is unread, and the rest are imported | [An amount with more than 18 decimals](../design/database/assets.md#amounts) is never rounded, and one item that cannot be read does not stop the others |
| Crypto.com: reconciles an App to Exchange transfer into one internal transfer | A deposit from a blockchain address meets the app's record of a transfer to the exchange by amount and time | It is from that address; a deposit the exchange says came from the app meets the app's record | The exchange says where a deposit came from, and a match by amount and time paired movements that weren't one ([Crypto.com](../differences/import-engine/strategies.md#cryptocom-settled)) |
| Date field: confirmingTheDatePicker_keepsTheValueAndItsSeconds; cancellingThePickers_changesNothing; confirmingTheTimePicker_keepsTheValue; aPickBeyondTheLimits_isClampedIntoThem; anEmptyField_startsFromTodayClampedIntoTheLimits; anEmptyEndBound_keepsTheEndOfTheDayDownToTheNanosecond | A date and a time are picked from a calendar and a clock, and a pick outside the limits is moved into them | A date is typed; one outside the limits is said to be, and left as typed | A transaction has a date and no time, and a form never changes what a person typed |
| replaceCurrentScreenSwapsLastEntryWithoutTouchingHistory | A screen can be swapped for another without a step being remembered | Every page that is opened is a step that can be gone back from | Going back then always goes to what was in sight before |
| everyScreenSubtypeRoundTripsThroughTheNavKeySerializer | The pages that were open are saved and restored | Only the place that was open is remembered | A page is one thing in a database that may have changed since; the place opens fresh |
| Accounts: anInvalidRegexKeepsTheLastValidNameFilter | The name box takes a pattern, and a broken one keeps the last that worked | It finds by the words typed, in a name, a number or an owner | [One box finds an account](../design/ui/accounts.md); nothing typed there can be broken |
| Accounts: untickingTheBoxMergesWithoutAMapping | A person can merge without keeping the name of the account that goes | The name is always kept | A file that names the old account would otherwise make it again |
| Accounts: reconciliationAccountsShowAnIndicatorWhenIncluded | A comparison's accounts can be listed with the others, marked | They are not listed; an account's About says what it is compared with | What a comparison says is never ours |
| Orders: ordersList_showsEmptyState_whenAccountHasNoOrders | The orders of an account with none are an empty list | It has no Orders part | [The third part is there if there are any](../design/ui/accounts.md) |
| aDeletedAccountShowsItsOpeningDate | The history of a deleted account shows its opening date | Its history says what it was called and when it went | An account has no opening date |
| Pay: the most recent employment comes first and its years oldest first | Years are listed oldest first | Years are listed newest first | Every list of v2 starts with the newest |
| Pay: a year nothing is known about starts blank but with the nearest P60 codes | A form can be opened for any year | Only a year that something is of can be filled in | A year is opened from the list, which has no empty ones |
| Pay: net lines with no payslip beside them stay apart; a payslip with no net pay line takes the payment of its day; a payslip with no net pay line shares its row with the bank payment of its day | A payslip can lack its net pay line | A payslip is a balanced payment, so it always has a net pay | [A payslip is its transaction](../design/ui/pay.md) |
| Pay: a payslip with no gross or net pay line finds its payroll from the way its earnings go; a tax and its refund take the payroll from the employment's other payslips; a tax and its refund alone name no payroll in either order | A payslip pays through a payroll account, found from its lines | The employer pays directly, and is the account of the gross pay, else the one that gives the most | There is no payroll account |
| Pay: a duplicate of a saved line is added; one of two identical saved lines removed is shown | The form lists the lines added and removed | A changed field says what it was, and the preview says what a save changes | One preview for every change |
| Pay: typing a running total in the manual entry dialog keeps its row still; typing a running total in the fill in dialog keeps its row still | A difference appears under a total while it is typed | What a total would be is beside its field from the start | Nothing moves while a person types |
| Pay: tax years start folded and open one at a time | Every tax year starts folded | A year starts open where something is to be checked | The list starts with what is to be checked |
| Pay: the mouse wheel scrolls a long year of running totals | The grid of a year scrolls by itself | It is part of the page, which scrolls | One page, one scroll |
| Pay: focusing an amount selects it so typing replaces it | A focused amount is selected | It is typed in as any other field | One input for every amount |
| Pay: payslips of one pay date in different periods have their own keys; selecting a payslip remembers it where the Payslips tab restores its selection from | A tab remembers the payslip chosen on it | Each payslip has a page of its own | Every thing has a page |
| Pay: prefill with nothing known says so; prefilling a P60 with nothing known says so | A button fills the form from other documents, and says when there are none | The form opens already filled with what there is, and empty where there is nothing | Nothing has to be asked for, so nothing has to be refused |
| Pay: a typed copy is replaced by the entry recorded against the PDF it came from; the PDF of a typed copy is found and a PDF its own file holds is used as it is; a payslip is described by a PDF named for its pay day and employment; an entry in place of a copy that holds more than the document is refused; a failed entry keeps an ignored copy ignored; a failed entry in place of a typed copy books the copy again; editingATypedCopyOpensTheStoredPdfBesideTheForm | A payslip typed with no file is a file of its own, and typing its PDF later puts it in the place of that copy | What a person typed with no file is theirs, and typing a PDF is another reading of the same file; the two are one payslip by their identifier | [A payslip that was typed and its file](../design/ui/pay.md#when-things-arent-normal) need no tidying |
| Pay: typing it again matches the database once rather than on each side of the import; a restore that does not import again says the booking was lost | A file is unimported, changed and imported again, and put back if that fails | What is typed is one change, previewed and saved whole or not at all | There is no half-way state to restore |
