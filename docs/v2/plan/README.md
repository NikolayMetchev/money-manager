# The plan

Status: **for review**. How the [design](../design/) becomes the app, one pull request at a time.

**The goal:** when every box on this page is ticked, `v2.0.0` is merged into `main`. The app then runs on the new design, does
[everything that `main` does](features.md), passes the [tests that `main` has](tests.md) in their new form, and looks good.

| Page | Answers |
|---|---|
| This one | What is next? |
| [Features](features.md) | Where does each feature of `main` go, and which item brings it? |
| [Tests](tests.md) | What becomes of each test on `main`, and which item moves it? |

## How it is built

**The new app was built beside the old one, which was then deleted** (X6). The old one is on `main`.

- **The modules:**

  | Directory | Holds |
  |---|---|
  | `app/` | The application: the model, database, engine and services; `presenter/`, what each page shows and does; `ui/`, `tui` and `main/`, how it looks and the programs |
  | `utils/` | Helpers that know nothing of the application |
  | `test/` | Test support |

  The layout is v1's: a module v1 also had is at its v1 path. [CLAUDE.md](../../../CLAUDE.md#project-structure) lists them.

- **What `main` gives is kept as text:** `//test/app/comparison` gives the same files to v2 and checks the balances against
  those the old app gave.

## Order

```mermaid
flowchart LR
    G["<b>G</b> Groundwork"] --> F["<b>F</b> One file,<br/>all the way"]
    T["<b>T</b> Trials"] --> D["<b>D</b> Database"]
    T -->|T1 before F2| F
    F --> D --> E["<b>E</b> Engine"] --> S["<b>S</b> Sources and<br/>strategies"] --> X["<b>X</b> Switch"]
    E --> A["<b>A</b> Around<br/>the app"] --> X
    E --> U["<b>U</b> Pages"] --> X
```

| When this is done | This can be seen |
|---|---|
| G, T | Nothing yet. But what could overturn the design is known |
| F | A new app that imports two banks' files, and shows where every amount came from |
| D, E | The whole engine, proven on made-up histories |
| S | Every source gives the same balances as on `main` |
| A, U | The whole app |
| X | Version 2.0.0 |

- **The thin slice comes first.** F goes through every layer with two simple files. What is awkward about the design shows up
  there, while it is cheap to change.
- **Trials come before what they could overturn.** They are throwaway programs, and only their result is kept.
- **Extend the slice in place.** F owns the first production types, queries, strategies and pages. D, E, S, A and U
  extend them and their tests. Only trial programs are thrown away. U1 chooses the finished appearance before
  U2 builds the reusable controls. F5 uses plain controls to exercise the page models.
- **Pages are drawn early.** The design of a page only needs the [framework](../design/ui/README.md), so it can be done while
  the engine is being built. Building the page needs the engine.

## Rules for each pull request

1. **One item, one pull request,** into `v2.0.0`. An item that turns out too large is split here first.
2. **It ticks its own box,** and those in [features](features.md) and [tests](tests.md) that it completes.
3. **It brings its tests.** For each old test that it takes over, the same case is tested: the same file or the same clicks,
   and the same outcome for the person. How it is tested can change.
4. **An expected result is never changed to make a test pass.** If v2 gives something else on purpose, the pull request says
   so, and [tests](tests.md#when-the-outcome-differs) lists it.
5. **The design stays true.** If building shows that it is wrong, the design is changed in the same pull request.
6. **Nothing is left for later without a box.** What was left out becomes an item on this page.
7. **It works on every platform that the module is for.** Pull requests only build for the desktop unless they are labelled,
   so the last one of each part carries the labels `native`, `android` and `web`.

**`main` only gets fixes in the meantime.** A feature that is added there has to be built twice. Its fixes are brought over
regularly, and a fix to something that v2 replaces brings its test.

### Bringing in `main`

At least once for each part of this plan, and whenever `main` fixes something that v2 needs:

1. Make a branch from `v2.0.0`, and merge `main` into it: `git merge origin/main`.
2. A fix to the old app conflicts, as its files are gone here: keep them deleted, and make the same fix in v2.
   Elsewhere the result should be `main` and what v2 changed on purpose. `git diff origin/main HEAD` shows whether it is.
3. Open a pull request into `v2.0.0`, and merge it **with a merge commit**. If it is squashed, git forgets that `main` was
   merged, and later ones bring up the same conflicts again.

**It is merged, not rebased.** A rebase writes every commit of `v2.0.0` anew, and has to overwrite the branch, which is
protected. It would also break every branch and pull request that started from it.

## G. Groundwork

- [ ] **G1. Settings of the branch.** `CI Passed` is required on `v2.0.0`. Merge commits are allowed, so that bringing in
  `main`, and the last merge, keep their history. *Only the owner can do this.*
- [x] **G2. [Bring in `main`](#bringing-in-main)** for the first time, and write down how it is done.
- [x] **G3. An empty new app.** (Its check went with the old app, in X6.) The three directories with their first modules, the check that they don't use old code
  (`//bazel/checks:old_and_new_apart_test`), and a second desktop program that opens an empty window (`bazel run
  //app/main/jvm:app`). Its database is another file, so that it can't touch a real one.
- [x] **G4. The comparison.** A test (`//test/app/comparison`) gave the same files to both apps and compared the [balance of
  every account and asset](../differences/database/README.md#what-must-not-change). Differences that are intended are listed,
  each with its reason. So are the files that v2 can't read yet, each with the item that changes that. Since X6 it compares with the old app's balances, kept as
  text.
- [x] **G5. The comparison on real files.** The same, for a folder and an old database on one's own computer: a program,
  `//test/app/comparison:real_files`. It also reads the API downloads that the old database kept. The old
  balances are the ones in that database, so they have in them what was done there by hand. It only prints, and nothing of
  it is ever committed.
- [x] **G6. No test gets lost.** A check failed when a test of the old app was added, or was deleted before something
  covered it, without that being in [the list](tests-by-name.txt). It went with the old app, in X6.

## T. Trials

Each answers a question from [decisions](../decisions.md#needs-checking-not-deciding), on real data. The answer is written
into the design, and the program is thrown away. The original-file follow-up covers desktop and browser. Physical Android
validation for T1 and T2 is deferred.

- [x] **T1. Size and speed of the database.** A real collection of files with a [row for each
  cell](../design/database/content.md#cells) and [links to the cells used](../design/database/content.md#from-content-to-legs).
  Measure size before and after cloud compression, and time to open, import, search and show one transaction with
  its evidence. On a computer, a phone and in a browser.
- [x] **T2. Speed of matching and adding up.** [Matching
  everything](../design/import-engine/README.md#matching-everything-or-only-what-changed) after each import, and [adding up
  balances](../design/database/transactions.md#reading-balances) in Kotlin, on the same three.
- [x] **T3. The newest matching rules** on real records: several fills, exchanges in two files, two currencies, fees that
  nobody states, and corrected values.
- [x] **T4. The format on the hardest sources:** Revolut with its two halves, Bybit, Crypto.com and GnuCash.
- [x] **T5. The format on all other sources.** Including which can read the holder of a statement, and whether a comparison
  source's own lines are exactly its wallets.
- [x] **T6. Payslip figures** against [real year-to-date totals](../design/database/reconciliation.md#trial-on-payslip-totals).
- [x] **T7. How often Binance is asked,** [one pair at a time](../design/import-engine/downloads.md#binance-fan-out-trial).

## F. One file, all the way

Monzo's and Marcus's CSV files. Money moves between the two, so they also need matching. Use the same
made-up transfer throughout. A balance alone can't tell whether it appeared as two unrelated payments.

- [x] **F1. The model:** amounts, accounts, sources, records, lines and legs, as plain types without a database.
  Use the [batch types](../design/import-engine/batch.md#the-model) directly, including one type for places.
- [x] **F2. The first tables:** sources, cells, records, transactions, changes. With the checks that apply to every later one:
  no nullable column, names, and an index for every lookup. Include the database mark and start D13's integrity
  check here. Two amounts on the same row must lead back to different cells.
  A literal with no input cells still opens its row and counts as imported.
- [x] **F3. The batch and the seven [steps](../design/import-engine/README.md#steps),** each in its simplest form, as
  functions. Start with hand-built batches. One [request](../design/import-engine/README.md#ways-in) saves both.
  Test a failed write and a repeat. Neither changes the mark, balances or history.
- [x] **F4. Reading a strategy:** [values, conditions, rules and lines](../design/import-engine/strategies.md), enough for
  these two files. Wire the real reader and engine into `NewApp.balances(Gift)` in `//test/app/comparison`.
  Add a Monzo and Marcus scenario to the shared corpus. Remove any newly supported cases from `NOT_YET`.
- [x] **F5. Three plain pages:** accounts, a transaction, and [why](../design/ui/evidence.md#why), down to the marked cell of
  the file. Start A3 with these queries and use them again in U6, U8 and U10.
- [x] **F6. Look back.** G4 passes for the pair. In v2, import both ways round, together and twice. Assert one
  transfer with both records, the same legs and the correct cells. Fix the design where the slice exposed problems.

The desktop slice can read these two statements at startup. Pass the Monzo account name and absolute paths to the CSVs.

```sh
bazel run --config=rbe //app/main/jvm:app -- 'Account 40005678' /path/to/monzo.csv /path/to/marcus.csv
```

For the transfer in the comparison corpus, Marcus identifies the other account as `40005678`. The slice uses the
display name `Account 40005678` until [account recognition](#e-engine) resolves bank identifiers. In Accounts, open
either account, select the transfer, and select **Why?** on a leg to see the source rows and the marked amount cells.

## D. Database

Each item brings its tables, queries and rules, on every platform.

- [x] **D1. [Files](../design/database/content.md):** kept whole, PDF text with its place on the page, spreadsheets, SQLite,
  and what became of each row.
- [x] **D2. [API downloads](../design/database/content.md#api-downloads).**
- [x] **D3. [Accounts and people](../design/database/accounts.md):** names, identifiers, owners, merges, accounts that money
  passes through, and the [history](../design/database/entities.md#history) of each fact.
- [x] **D4. [Assets](../design/database/assets.md):** kinds, codes, identifiers.
- [x] **D5. [Decisions](../design/database/history.md#decisions) and earlier versions.** With foreign keys on,
  lose one corrected line, reopen the database and recover the decision for review. Erase its source and
  check that the decision is neither in force nor waiting for review, including if already withdrawn.
- [x] **D6. [Attributes and figures](../design/database/attributes.md).** With a name for each attribute that the built-in
  strategies write, leaving out those that nobody would read.
- [x] **D7. [Categories](../design/database/categories.md) and [refunds](../design/database/transactions.md#refunds).**
- [x] **D8. [Exchange orders](../design/database/orders.md).**
- [x] **D9. [Gaps, comparison sources and stated figures](../design/database/reconciliation.md).**
- [x] **D10. [Folders and devices](../design/database/folders.md), [strategies and
  connections](../design/database/strategies.md).**
- [x] **D11. Defaults and locations.** Design and add the tables for the default currency and location, holidays
  and wizard completion. Add `account_location` here with its missing parent `holiday_calendar`. Check all
  foreign keys with the assembled schema.
- [x] **D12. Shrinking for the cloud and backups.** Check that copying preserves F2's
  [mark](../design/database/history.md#knowing-that-something-changed) and a settings write renews it.
- [x] **D13. Complete the integrity check** started in F2. Each table brings its own checks for rules SQL can't
  enforce. Run them together at the end of every database test.
- [x] **D14. An old database is recognised.** The app says what it is and leaves it alone.

## E. Engine

- [x] **E1. [Checking a batch](../design/import-engine/batch.md#what-a-strategy-must-get-right).** Reject conflicting
  actions on one source and invalid batches before any changes. A reported unread row is a separate case.
- [x] **E2. [Recognising accounts and people](../design/import-engine/accounts.md):** identifiers, names, patterns, one name
  at two institutions, and accounts that money passes through.
- [x] **E3. [Recognising assets](../design/import-engine/accounts.md#assets).**
- [x] **E4. [The same file again](../design/import-engine/batch.md#importing-the-same-file-again):** reading again, replacing,
  removing, restoring and erasing. Remove and restore without parsing. Contrast an empty reading. Exercise
  [pairing](../design/import-engine/batch.md#importing-the-same-file-again) with shifted PDF rows and repeated amounts.
  A description-only CSV strategy change preserves the correction to an unchanged amount cell.
- [x] **E5. [Matching](../design/import-engine/matching.md), steps 1 to 4,** with times, business days, the matching window
  and the reasons to refuse. Test an unset window against one day, then an explicit three against one, in both orders.
- [x] **E6. Matching, steps 5 to 7:** sums, amount and time alone, exchanges in two files. And suggestions.
- [x] **E7. [Working out the legs](../design/database/records.md#2-work-out-the-legs):** which claims count, records that
  disagree, fees that nobody states, sub-legs, Unidentified.
- [x] **E8. Decisions:** [corrections](../design/database/history.md#correcting-a-value), choosing a record, joining and
  taking apart, voiding. And what happens to ids, and to a decision whose source is removed.
  Insert a fee before a corrected line and verify the decision stays with the payment or waits for review.
- [x] **E9. Edits:** accounts, people, assets, merges and their undoing. And the suggestion that two accounts could be one.
- [x] **E10. [The report](../design/import-engine/README.md#the-report) and the preview.** Confirm gives the displayed result.
  An intervening edit invalidates the preview and saves nothing. Test a form mixing an edit and a decision.
- [x] **E11. [Refunds and orders](../design/database/transactions.md#refunds).** With trades, whose fills add up in both assets in step 5.
- [x] **E12. [Gaps](../design/database/reconciliation.md#gaps):** finding them, answering them, suggested answers.
- [x] **E13. [Comparison sources](../design/database/reconciliation.md#comparison-sources):** the newest wins, comparing,
  adopting. The same files give the same pairs, and the same rows left over, as on `main`.
- [x] **E14. [Stated figures](../design/database/reconciliation.md#stated-figures):** balances, payslip totals, P60s.
- [x] **E15. [When the app improves](../design/database/history.md#when-the-app-improves).**
- [x] **E16. [The promises](../design/import-engine/README.md#what-it-promises), tested:** files in every order, everything
  twice, thousands of made-up histories where the right answer is known, and the history of an account replayed. *The first
  version comes with E5, and this completes it.*
- [x] **E17. Fast enough,** by T2's measure. If it isn't, only what a change can reach is matched.
- [x] **E18. The [fee account](../design/database/accounts.md#fees) of an account.** The first fee that counts opens it, whether
  a source states the fee, the engine works it out or a person answers with it (`AnswerAccount.Fees`). It is found by its link
  and never by its name, follows a rename and a merge, and comes back when the merge is undone. Spending takes a fee to be what
  went to a fee account, and the integrity check compares each link with its history. A person chooses another one with an edit (U9a).

## S. Sources and strategies

- [x] **S1. The whole [format](../design/import-engine/strategies.md),** with clear messages for what is wrong in a strategy.
- [x] **S2. CSV, Excel, QIF and OFX,** with the readers in `utils/parsers`.
- [x] **S3. [PDFs](../design/import-engine/strategies.md#pdfs),** also scanned ones, and typing in what can't be read.
- [x] **S3a. The version of the program that read a page,** as [`pdf_page_tool`](../design/database/content.md#pdf-text) says.
  The reader stamps the PDFium, EmbedPDF or Tesseract version from the pinned binary dependencies.
- [x] **S4. [SQLite files](../design/import-engine/strategies.md#sqlite-files).**
- [x] **S4a. SQLite files on Android, native and in the browser.** Each opens a read-only snapshot, browses tables and
  runs the exact decimal projection. The JVM, Linux native, JS, Wasm and Android device tests read real SQLite bytes.
- [x] **S5. [Downloads](../design/import-engine/downloads.md):** requests, pages, dates, signatures, limits, and only what is
  new.
- [x] **S5a. A download stored and read by the engine:** its requests, the responses it keeps and how far each request got
  ([`api_download_coverage`](../design/database/content.md#api-downloads)), for its
  [connection](../design/database/strategies.md#connections), with each line linked to its items by JSON path and an item no
  rule reads kept as `api_item_error`. The next download reads its connection's stored coverage and earlier items.
- [x] **S6. Connections and the password-protected file,** including signing in with the provider using the strategy's instructions and named secrets.
- [x] **S7. [Folders](../design/database/folders.md#looking-through-a-folder):** local and on Google Drive.
  Replace A with already known B, with and without another copy of A. Swap filenames. Refuse a replacement
  and verify the old link, version and transactions survive and the next scan retries.
- [x] **S8. [The catalogue](../design/database/assets.md#the-catalogue):** strategies, assets and locations, its website, and
  which coin a ticker means.
- [x] **S9. Sharing:** strategies through Google Drive and as files, and [names for another
  database](../design/database/entities.md#taking-names-to-another-database).

**Then the built-in strategies, one pull request for each line.** Each is done when its tests from `main` pass and its
balances are the same, on the files of the tests and on [real ones](#g-groundwork):

- [x] **S10. Santander** (QIF)
- [x] **S11. American Express** (QIF, PDF). The real-file comparison also exposed overlapping QIF and PDF purchases
  that the old ledger counted twice; v2 counts each payment once. The remaining pass-through cases belong with S17.
- [x] **S12. Barclaycard** (CSV, OFX). The real-file comparison covers every statement; the card's GBP movements equal
  the signed CSV amounts plus the OFX amounts counted once per FITID. The old database also has payments from
  other sources, reassigned card transactions and foreign purchases left in their original currency. The combined-source
  comparison is in S29.
- [x] **S13. Monzo** (CSV, API). The recorded downloads replay locally without credentials, including paging and declined payments. All of the card and bank account balances in the Monzo comparison agree.
- [x] **S13a. Marcus** (CSV). Finish the F4 strategy and cover the remaining Marcus cases, including a receipt from someone else. Marcus names both ends by account number alone, so an account number is an identifier a bank account implies, and a claim naming a person's account says where its money went. Every month of the real exports agrees with the old app.
- [x] **S14. Starling** (API). The recorded downloads replay without credentials, including a feed kept from the path Starling used before it paged, the retry after a refusal, and a next-page link whose page size is left out. Every month of the real feed agrees with the old app's records of it; the old account also holds other sources' records of the same payments, which S29 compares. A line whose amount reads blank is no longer there, as the design says, rather than balancing the others.
- [x] **S15. Wise** (both CSVs, API). Both exports of one account book each payment once in either order, and every balance of the real exports agrees with the old app. The newer record's claims count unless the older itemises them (a cash withdrawal's fee), an item that two download windows both return is one item, and an API request read only through another's condition is no longer reported as never needed. The real-file comparison gives each file its own production moment.
- [x] **S16. Revolut** (CSV). Each currency's statement books to the one Revolut account, and the two halves of an exchange in two files are one trade in either order. A half can carry its own fee, repeats from overlapping exports are one half for step 7, and a typed other half counts until a statement in that currency takes over; an answer naming no account leaves it on Unidentified. Every currency of the real statements ends where they say; the old app also holds other sources' records on the account, which S29 compares.
- [x] **S17. PayPal** (CSV, API). The activity download and the API book to one PayPal account and count each item once,
  and the account moves by the `Total`, as the download's balance column does. On the real files PayPal ends every year at
  nothing in each currency, as that column says; the old ledger's PayPal also held legs other sources put there, for card
  chains PayPal's file never met and years before its files. A card's claim through several accounts lands at the first
  whose statement is here, and step 5 adds a refund among the parts against the rest. The remaining Curve cases are in S18.
- [x] **S18. Curve** (CSV), and the payments that go through it. Each export has its own strategy, as they share no column,
  and a row is one record of four lines: the card, Curve in, Curve out and the merchant. It is matched as two halves, so the
  card's statement meets the money in, in either order, and Curve nets to nothing. A card
  Curve names only by its last four digits waits on Unidentified until a person gives an account those digits, and Curve
  Cash is a balance of `CPT`. On the real exports Curve Cash agrees with every row; the old ledger booked some points on
  merchants by a person's mappings, and its Curve also held legs of the card statements, which S29 compares.
- [x] **S19. Freetrade** (CSV). The file's name says whether it is the ISA or the GIA, and a name saying neither isn't
  recognised. An order trades cash for shares in the account, a free share is paid for by `Freetrade Free Shares`, and a
  top-up or withdrawal names no bank: the bank's payment to `Freetrade Limited` meets it by amount and time alone, in either
  order, and a claim about an account with no statement is then about the record that names nobody, so the money goes from
  the bank to the ISA. Until then it waits on Unidentified. The real exports give the old balances.
- [x] **S20. Celsius** (CSV). One wallet, `Celsius Network`, with signed amounts in UTC. A reward comes from `Celsius
  Rewards`, a transfer in or a withdrawal waits on Unidentified for the other wallet's record, and a withdrawal Celsius never
  confirmed is void. Every balance of the real export agrees with the old app but `LUNC`, which `main`'s asset list made `LUNA`.
- [x] **S21. Crypto.com** (CSV, Excel), and its exchange (API). Five strategies: the card statement and its
  older workbook, the cash export, the crypto export and the exchange. A purchase with cash is one event in both the cash and
  crypto exports, a conversion between coins or a sweep of small balances one trade, and money that names nobody waits on
  Unidentified. The exchange signs JSON requests, keeps every record of an order, and a transfer it says is with the app is
  with `Crypto.com`. On the real files the cash and exchange balances agree with the old app; the card and the app's CRO
  differ where `main` counted a record twice, and are [explained](../differences/import-engine/strategies.md#cryptocom-settled).
- [x] **S22. Binance** (CSV, API). The CSV and API strategies read the six real exports and both recorded API sessions,
  including scientific-notation amounts, fees, spot snapshots, historical request keys, and repeated fills of a single order.
  Partial small-balance sweeps match their complete statements, while real-time interest stays in Earn and distributions
  already reported as flexible bonus rewards count once. The replay agrees with the recorded spot snapshot except for one
  asset's sub-0.00001-unit residual, also present when summing the original CSV alone.
- [x] **S23. Bybit** (CSV, API). The three wallet exports and the API book to one Bybit account. A deposit returned
  without a timestamp matches the uniquely dated statement movement within its request window; funding withdrawals
  include their fee, and internal wallet transfers move nothing on the combined account. All four real exports and
  777 recorded API answers were read. USDT agrees with the old ledger and BTC closes at zero, as the exports do.
  The old BTC difference equals its extra funding withdrawal.
- [x] **S24. Kraken, Coinbase and Revolut X** (APIs). Kraken's signed form requests, ledger trades with settled fees,
  and status lookups replay all stored answers. Earn suffixes and legacy aliases refer to one asset. Coinbase reads
  its wallets and ledger, grouping trades by their order and using the supplied native amount for a card-funded trade.
  Revolut X reads the settled legs, including sends into the exchange. The six real downloads contain 297 answers.
  Kraken's balances and Coinbase's non-GBP balances agree. Coinbase's GBP difference is the old ledger's duplicate
  deposit. Revolut X's API movements agree with the amounts in its responses; the old ledger also holds a CSV trade
  and its fee, which the combined-source comparison in S29 covers.
- [x] **S25. UK payslips** (PDF). The strategy reads the ADP, process-date and payroll-date layouts,
  with one balanced claimed payday, itemised employer, tax and pension legs, net pay matched to a bank receipt,
  and period and year-to-date figures. It handles split headers, ruled columns and alternate OCR layouts and resolutions.
  The original-file replay and subsequent targeted runs recovered all but 17 of the stored payslip readings. Fourteen
  of those had no imported records in the old app; the remaining three require transcription and individual balance
  verification. An unread or unbalanced document is left for the typing workflow in S3 and the balance agreement in X1.
- [x] **S26. UK P60s** (PDF). The strategy reads annual pay, tax and National Insurance figures as
  stated totals, without posting movements. The original-file replay and targeted OCR retries recognised 23 of 24
  documents. One unread scan, which had no imported records in the old app, remains for transcription through S3.
- [x] **S27. Koinly and Accointing,** as comparison sources. All six original exports were read and saved as
  comparison records, with no counted balance movements. The cross-app scenario is enabled, and explicitly records
  the difference in the account the old app used for an otherwise unidentified Binance funding leg.
- [x] **S28. GnuCash and Money Manager databases,** as comparison sources. Both strategies retain original table
  keys and exact decimal amounts. The real GnuCash database and the full Money Manager database with over 108,000
  movements saved successfully without unread rows or counted balances.
- [x] **S29. All of them together,** in one database, against `main`. The replay reads all 638 files and 27 downloads the old
  database holds, in the order and at the times they were made, with the old database itself as a comparison source. It
  found what no single source could show, and the engine now handles it: overlapping files whose dates or wording differ, sums
  that joined unrelated payments, payments net of a fee, an account a bank names in its own words, a payment through
  several accounts, and companies a statement writes like people. The banks' own statements end where they did on `main`, and
  Curve ends at nothing. The [differences left](../differences/database/README.md#all-sources-together) are payments
  `main` counted twice or booked elsewhere, accounts a person had merged there, and matches v2 leaves for a person.

## A. Around the app

- [x] **A1. Opening, creating and switching databases.** `LedgerStore` (`app/db/core`) opens a database on every platform and
  `Databases` (`app/session`) decides which one, switches, and remembers it on the device under its own keys. When the last
  one is gone, the desktop app offers the default database; the others are on Set-up's Databases page.
- [x] **A2. A database in the cloud,** encrypted, with its sign-in and the choices when closing. `CloudDatabases` (`app/remotestorage/sync`)
  uploads, downloads, compares by the [mark](../design/database/history.md#the-copy-in-the-cloud), locks writes while a newer
  copy exists and decides what closing may delete. Asking the person is U28's.
- [x] **A3. Queries,** one for each page, with a limit on how long each may take on a large database. `app/query` reads
  every place and the page of one transaction with Why; `app/presenter/ledger` and the comparison now use it. The
  [limits](../design/ui/README.md#how-fast) are checked on a made-up ledger of 100,000 transactions.
- [x] **A4. Commands that show something,** as text and [JSON](../design/ui/README.md#front-ends), with their documentation. `mm` of
  `app/main/cli`, for the JVM and every native target, with its commands and JSON in [cli-json.md](../../cli-json.md). It has no release
  assets until it replaces the old one (X3).
- [x] **A5. Commands that do something:** import, download, unlock, upload. `mm` adds from folders and connections, reads
  files again and moves the cloud copy, as [cli-json.md](../../cli-json.md) says. What a run does is in `app/importdirectory`, for the pages too.
- [x] **A6. Sample data,** which shows every feature. And the database for the speed tests. `app/sampledata` puts an
  example of each feature into an empty database, by the built-in strategies and the engine's requests, with a test that
  names each one. `bazel build //tools/sample-db:sample_db` writes a database with 20,000 everyday payments besides.
  Excel and SQLite files have no example.
- [x] **A7. What a device remembers,** such as filters and the [place that was open
  last](../design/ui/README.md#what-the-app-opens-with). `app/presenter/core` has `DeviceMemory`, which keeps typed values for the
  device or for one database on it, and `opening`, which says what the app opens with. The desktop app returns to the last place.
- [x] **A8. The credentials file in the cloud:** its encrypted bytes backed up, and merged when two devices changed it.
  `CredentialBackup` in `app/remotestorage/sync` does it, and the Credentials page turns it on.

## U. Pages

**First how it looks.** Use the plain F5 pages to try the design before applying it to every page.

- [x] **U1. The look.** Two pages drawn in full, Accounts and a transaction, in light and dark, for a window and a phone.
  Type, colours, spacing, and how amounts, lists and problems look. The owner chose [Statement](../design/ui/look.md).
- [x] **U2. The parts,** built: amounts, lists, filters, pickers, forms, the verdict, with pictures that tests compare.
- [x] **U3. The frame:** places, going back, list and page side by side, the phone's "More", background work, errors, and the
  filter by person. A place's pages are `Screens` handed to `AppFrame`, which shows the list and the page beside it, reads
  them again after a save, and says what failed to be read. The database's own backup and fresh start belong to U22b.
- [x] **U4. [What every page has](../design/ui/README.md#what-every-page-has),** once. `DetailPage` draws what a thing is, the
  answer, the verdict worst first, the details, and Why and History folded. What Why and History hold is U6's.

**Then each place, in two pull requests.** The first turns its outline into a design with drawings, and the second builds it:

- [x] **U5. Design:** [Why, and what changed](../design/ui/evidence.md). It also sets the headings and drawings that [every
  design of a page](../design/ui/README.md#filling-it-in) has.
- [x] **U5a. [What history needs from the engine](../design/database/history.md).** One request is one change, every change has
  its device and says what it did to a source and which transactions it made, and earlier versions are complete. A whole
  change can be undone by one request (`undoRequest`).
- [x] **U5b. An account that only a removed file named leaves the lists.** It has no name or movement left, and is still
  shown. Its id has to stay, so that restoring the file finds it.
- [x] **U6. Build:** Why, and what changed. A transaction says what each amount, date and description rests on
  (`explainTransaction`), with the records that say so and what joined them, offers "Use this", "Not the same payment"
  and "Undo", and has its history (`WhyQueries`). A record opens its source at the row or item, with the cells that were
  used marked. The pages are in `app/presenter/why`, drawn by `app/ui/why`.
- [x] **U6a. The rest of a source.** A PDF's page with the line marked, an item's place among the others, all five things a
  row can have become with the rule that left one out, and long lists of records and rows read in parts. Also in a
  transaction: the holidays when saying what joined two records, what is in the way of one that isn't counted yet, the one
  that replaced one that is gone, an entry of the history opened whole, and nothing offered while the database is locked.
  Built: `PdfQueries` and the drawn page, what a row became with the rules that left things out (`leftOutOf`), and the
  rows around one. What isn't counted yet is shown on its row and on the page of a transaction that is gone.
- [x] **U6b. Why and history of accounts, people and assets:** each name, number and owner opens to the sources that give
  it, newest first, and each source to the row or item. The About tab of an account and the pages of a person and an asset
  have a History, with Undo, which also shows owners and merges at both ends.
- [x] **U7. Design:** [Transactions](../design/ui/transactions.md), with the form. The list, the page, one form for every
  transaction, joining two, finding a refund's purchase and changing many at once.
- [x] **U7a. What the form decides, in the engine.** A request can say which account or asset a line is about, that a
  payment did happen, and what details and category transactions have. It matches nothing again when nothing can match
  differently, saves at once unless more would change, and reports what is different and by how much it does not add up.
  [How it works](../design/import-engine/README.md#ways-in).
- [x] **U7b. What a person types, in the engine.** A request has typed records, which a person adds, changes, removes and
  erases by their source's key, and which decisions of the same request can be about. What only itemises never decides an
  amount. Two payments that differ are joined by a typed fee, or as an exchange. See [how it
  works](../design/import-engine/README.md#ways-in).
- [x] **U7c. A date and a time for each amount.** Each amount has the date and time of its account's statement, and a
  transaction those of its earliest amount. Lists and balances are in that order. A person can correct the time too.
- [x] **U8. Build:** Transactions, with the form. The list of all transactions with its filters and totals. A form that
  adds a payment between two accounts and changes one, with its category and details. Saving doesn't keep a person
  waiting, asks when more than this payment changes, and can be undone. A payment can be marked as not having happened,
  given a category, and matched to the purchase it refunds.
- [x] **U8a. Join one payment with another**, from [Transactions](../design/ui/transactions.md): what is likely, the two side
  by side, and what became of a difference. With the matching queries it needs. "Join with another" on a payment's page
  offers the likely ones or the whole list, compares the two, and takes a fee, a wrong statement or an exchange, showing
  what it does first.
- [x] **U8b. The rest of the form:** exchanges, more than two accounts, fees and what an amount was made of. A changed
  account asks whether only this payment or all of them. Adding looks for the same payment first. Under a field that was
  changed, what the source says, with "Put back". A typed payment can be removed. One form does all of it
  (`app/presenter/transactions`: `PaymentForm`, `openForm`, `FormChange`), and types only the amounts that no source has.
- [x] **U8d. What the form still lacks.** The price of an exchange ("1 BTC was 15 ETH") on its page and while it is
  typed, two dates where the two sides differ, a fee paid by an account that is typed in the same save, a form that says
  what changed while it was open and keeps what was typed, the largest ten of hundreds of amounts, a suggested category for
  the chosen payments, and how many there are without filters that nothing fits.
- [x] **U8c. The rest of the list:** payments that aren't counted yet, and their page. Choosing many and changing them at
  once. A list of a hundred thousand that keeps only what is near in memory, and opening it at one of them. What isn't
  counted is listed at its date and opens its question of To do. "Select" gives the chosen, or all that fit, a category,
  a detail or "didn't happen" as one change. The list keeps a window of 500 rows (`app/presenter/transactions`:
  `TransactionList`, `ListWindow`).
- [x] **U9. Design:** [Accounts](../design/ui/accounts.md), with orders and merging. Ours by owner, a page for a shop or a
  friend that says what was paid there, orders, telling apart what has one name, and merging with a preview.
- [x] **U9a. What Accounts needs from the engine.** An account is made with its owner, numbers, location and details in one
  edit. Its location, fee account and details are edits with a history (`Edit.Set`), follow a merge and are undone by
  `undoRequest`. Balances and worth are checked by account, not by name. A typed worth and a way through can be removed,
  also one that a file gives. The report says which balances change, which accounts go and where two met. Editing a detail
  works for people and assets too, which U21a needn't add.
- [x] **U10. Build:** Accounts, with orders and merging. The list with totals, the page of an account of ours and of a shop
  (`app/presenter/accounts`, `app/ui/accounts`), About with who says each fact, orders, adding, renaming, typing facts and worth,
  deleting the unused, and merging with a preview. A page asks before saving what changes transactions.
- [x] **U10a. The rest of [the design of Accounts](../design/ui/accounts.md).** Finding by words and "Didn't happen" among an
  account's payments, older ones by scrolling, what goes through an account, an opening balance, an order's average price,
  moving a name or a number, examples under a pattern, many assets folded, what was held before, and the Unidentified page
  by what is missing. A preview on a hundred thousand payments takes a third less time, which isn't quick yet (U10b).
- [x] **U10b. A preview that is quick on a large database.** A request matches [only what its changes can
  reach](../design/import-engine/README.md#matching-everything-or-only-what-changed), with tests that both give the same.
  On a sample of 100,000 payments that takes about a quarter off a preview, which is still 20 seconds or more: what is
  left is not matching (U10d).
- [x] **U10c. Accounts, from a payment and while scrolling.** An account's name on the page of a transaction leads to that
  account, at that payment, which is in the middle and marked; in the terminal it is `o` on an amount. While the payments
  of an account are scrolled fast, their date is said over them (`DateWhileScrolling`, `app/ui/components`). Done before U31.
- [x] **U10d. The rest of what a preview costs.** A change of edits and decisions reads the records once and makes again
  only those it says something else about, keeps the transactions whose records are the same, writes only the links that
  differ, and reports by comparing only the transactions it wrote. Tests work out each such change whole too and compare.
  On a sample of 100,000 payments a merge or rename of an account with 4,800 payments takes 9 seconds where it took 22 or
  more, and saying that one payment didn't happen takes 6 where it took 17 (U10e).
- [x] **U10e. A preview that grows less with the database.** [What sources said and the index that matching looks things up
  in](../design/import-engine/README.md#matching-everything-or-only-what-changed) are kept in memory from one change to the
  next, until a source writes, which the database tells by a mark of its own. Tests read and index everything too and
  compare. On a sample of 100,000 payments, after the first preview, a merge or rename of an account with 4,800 payments
  takes about 6 seconds where it took 10, and saying that one payment didn't happen about 2.5 where it took 6.5, each
  besides the copy of the database. What still grows with the database is U10f.
- [x] **U10f. The rest of what grows with the database.** A preview's copy is written to a file without passing through
  memory, on a computer page by page, and what is kept is let go before memory runs out. On a sample of 100,000 payments a
  preview takes a second less, and one in a 512 MB heap no longer fails after the first. The rest still grows with the
  database, and [the engine's design says what and why](../design/import-engine/README.md#what-still-grows-with-the-database),
  with what was measured on a phone.
- [x] **U11. Design:** [Sources](../design/ui/sources.md), with adding and the report. One report, before and after, for everything
  that is added together: a normal month is a sentence and the balances, and only what isn't normal is unfolded.
- [x] **U11a. A report of what will be added.** It says what each payment was and is, which sources caused it, each source's
  payments, the rows left out, the new accounts and the balances of the accounts that have statements. Files added by hand,
  folders, downloads and files read again, also by strategy, are prepared, previewed and confirmed as one change. A question
  about a file is answered without reading the rest again. An erased file doesn't come back from its folder.
- [x] **U11b. What arrives is kept.** `keep()` stores files and downloads before they are added. Why a download went wrong
  is stored, and a stored download is read again. A folder file that can't be read is remembered. Folders and connections
  can be added without asking. A preview is worked out on a copy of the database, which pages read meanwhile, and
  confirming writes what was previewed.
- [x] **U11c. What U11b left for the pages.** The previews of Why, and what it saves at once, are worked out on a copy of
  the database. `mm import` holds back what [without asking](../design/ui/sources.md#without-asking) would, adds the rest,
  and lists what waits.
- [x] **U11d. The other previews on a copy.** Accounts, Transactions, To do, Checks, Pay, History and Set-up work theirs
  out on a copy of the database, and so does what they save without asking, as Why does. Such a save is worked out again
  if something else was saved meanwhile. Their pages take the open `Ledger` rather than its database.
- [x] **U12. Build:** [Sources](../design/ui/sources.md), with adding and the report. The list, a source's page with its rows or
  what its download asked, adding files, looking through folders and downloading, the report before and after with Undo, and
  read again, remove, restore and erase. In `app/presenter/imports` and `app/ui/imports/importDirectory`; the desktop app shows them.
- [x] **U12a. Build:** Sources, [what is covered](../design/ui/sources.md#what-is-covered): which days each account has a
  statement or a download for, and the holes. A bar for each account or strategy, a line for each kind of source, the
  sources of a day, what a balance says is missing, and "Add" for it. It takes over the old tests of the import timeline.
- [x] **U12b. Build:** Sources, [all sources](../design/ui/sources.md#all-sources) and [a source](../design/ui/sources.md#a-source).
  The list is narrowed by kind, strategy, account, owner, days and state, which is remembered, each group says how many it
  holds and how it stands, and several can be chosen and removed, restored or read again. A source shows its rows by what
  became of them and by words, a PDF's pages and text, the tables of a SQLite file, and each request of a download with its
  whole answer.
- [x] **U12c. A [file that nothing reads](../design/ui/sources.md#when-nothing-recognises-a-file).** How near it is to each
  strategy, "Read it as", making a strategy from it, leaving it out, typing what can't be read, merging a new account into
  any of one's own, and dropping files on the window. A file's page says how near it was and leads to the published
  strategies, the editor and "Read it as"; a PDF is typed page by page beside its picture; a file is dropped on the desktop
  app, and the terminal does the same but for the picture and the drop.
- [x] **U12d. [Folders](../design/ui/sources.md#folders):** a folder's page and settings, Google Drive folders, downloading a
  folder again, adding without asking, and leaving a file or a folder out. A folder's page is in `app/presenter/imports`, shown by
  the desktop app and the terminal. Folders of Google Drive are browsed and added, every file of a folder can be downloaded
  again, what was added without asking is shown afterwards, and a moved folder is found again.
- [x] **U12e. The rest of a [source's page](../design/ui/sources.md#a-source).** A file's rows under its columns, with an
  Excel file's sheets and filters on a column, a download's items with what became of each, copying why one failed, a
  download saved as a file and read back, and exporting files, several at once too. Built: `app/presenter/imports` has the grid
  and the items, a column's name opens the values to tick (on a phone, "Filter a column"), a download file (`DownloadFile`
  in `app/csvimporter`) is added like any other file, and the terminal exports a source with `e`.
- [x] **U12f. A link to a row** opens the [source there](../design/ui/sources.md#a-source), in the middle and marked, with
  the filters off. The links are the rows that a report couldn't read and those of a question in To do about them
  (`SourceRowRef`, with a `SourceSpot` of a file's row or a download's item). The terminal's source page lists no rows.
- [x] **U13. Design:** [To do](../design/ui/todo.md). One list in three parts, one answer for all that share a question, the
  form of each kind, refusing and putting off, and the same question on the transaction and the account.
- [x] **U13a. "Are these one?" without matching everything again.** Every change matches everything anyway, so it keeps the
  suggestions it finds, of [records and accounts](../design/import-engine/matching.md#kept-with-every-change), and To do only
  reads them. On 100,000 transactions that takes about 0.05 seconds instead of 17.
- [x] **U13b. What To do needs from the engine.** A "no" ends a question. A decision that lost its target is kept whole with
  both its ends, and can get a new one. Questions can be closed and put off. "I don't know" puts the rest of two amounts on
  Unidentified, and suggested answers don't match everything again. The list was in [the design](../design/ui/todo.md#what-has-to-be-added).
- [x] **U14. Build:** To do, including [corrections that lost their target](../design/database/history.md#when-a-reading-loses-a-target).
  It asks what is missing, whose a card or a name is, which records are one, which source is right, which accounts are one,
  which rows to leave out, and where a lost correction goes, with putting off, the number on the icon, and the way in from
  the account and the transaction.
- [x] **U14a. The rest of [To do](../design/ui/todo.md).** "Not added yet" for files that wait in a folder, what was typed
  and the bank doesn't list (`notListed`, in the engine), an account or an asset that isn't in the app, asset names that
  several assets have, accounts suggested by the same amounts on the same days, "yes, and it was a fee" in one request, the
  comparison of U8a for "Are these one?", saving in the background with Undo, what each source says leading to its place,
  the account of the last answer, and parts and payments read in parts.
- [x] **U14b. What [To do](../design/ui/todo.md) still lacked:** a question for a connection whose download failed, with
  the reason, which is now kept, and "Try again"; "Which account is this file for?" answered here, for a file added by hand,
  for the files of a folder or for all of it; pairs between the same two accounts as one question with ticks; "One account?"
  before the payments that led to it; putting off until a date; "Something else …", which opens the form, whose amounts put
  right what the sources say; and "what by" on a question that was answered meanwhile. Pay that isn't complete was asked
  since U16a.
- [x] **U14c. Closing waits for pending saves.** Closing the app, or replacing the database with the copy in the cloud, waits
  for what the pages are still saving, asks before it drops one that waits for an answer, and does so before the question
  about the cloud. Every queue is made by `SaveQueues` (`app/presenter/parts`), so none is forgotten. The app now also ends when its
  window is closed: the queues that waited for more kept it running.
- [x] **U15. Design:** [Pay](../design/ui/pay.md): all pay, a payslip, a year with its P60, and a pension, also without P60s.
- [x] **U15a. What pay needs from the engine.** Totals count their own payday, a year that starts half way and a missing payslip
  explain a difference, pay periods are stored, missing payslips and unexplained pay are found, and a person can type a
  document. The list was in [the design](../design/ui/pay.md#what-has-to-be-added). The old tests of the payslip and P60
  planners that are about figures and missing payslips are taken over. Those about how labels are read are U15b's, and those
  about the lists and what a form starts from are U16's.
- [x] **U15b. What pay needs from the strategies.** Deductions and contributions have figures and their totals so far are
  read, pensions are named after their provider, expenses are left out of gross pay, payslips state their period, and
  `Typed pay` reads what a person typed on a PDF's page.
- [x] **U15c. What was given up for a pension.** A line can count towards several figures, so what was given up is part of
  the gross pay and also "Given up for Harbour Pension", which the payslip's year so far is checked against. UK
  Payslips reads that total, and `Typed pay` and the pay form keep both figures. It takes over the running total tests
  of a sacrifice.
- [x] **U16. Build:** Pay. All pay, a payslip, a year, a pension, and the form that fills in, changes or corrects, each
  saved as one change with a preview. It takes over the old tests about lists and what a form starts from that it covers;
  the rest are U16a.
- [x] **U16a. What Pay still lacks** from [its design](../design/ui/pay.md): the PDF beside the correction, correcting a page of
  several payslips, "This is a payslip" on a transaction, Why and History on the payslip itself, the bar of where the pay
  went, a job's first payslip, how much of a difference a missing payslip would explain, and the ways here from an account,
  To do and Checks. It takes over the old tests of payslips and P60s, but those about a PDF that nothing reads, which are
  U16b's.
- [x] **U16b. A payslip or P60 that nothing reads, [in the form](../design/ui/pay.md#correcting-what-was-misread).** The
  page of a PDF that gave no payment offers "Type it as a payslip or P60". The form starts from the kind, the day and the
  job that can be made out of its text, and the rest from the job's payslips; the kind and the job can be chosen there, and
  what is typed is saved against the file, as the page in view.
- [x] **U17. Design:** [Checks](../design/ui/checks.md). A balance that doesn't agree is shown with what could explain it, and
  a comparison starts with what doesn't agree and counts the rest.
- [x] **U17a. What comparing needs from the engine.** One of their events agrees with several of ours, what only compares
  matches nothing again, a new account can answer whose one of theirs is, and the comparison says how it paired and what it
  left out. The list was in [the design](../design/ui/checks.md#what-has-to-be-added).
- [x] **U18. Build:** Checks. The list of what was compared, the page of a balance with what could explain each break, the
  comparison with its parts, the page of one event, and the accounts with nothing to check. The account's page leads to it.
  The queries are timed with a comparison of 60,000 events. What it leaves out is U18a.
- [x] **U18a. The rest of [Checks](../design/ui/checks.md).** The [app's own check](../design/ui/checks.md#the-apps-own-check),
  run in the background. "Add a payment" and "Add the fee" with the form filled in, and correcting a balance that was misread.
  Ticking several events, counting many at once and filtering the parts. The finding "nothing covers these days" (with
  U12a). A statement balance or an event opened at its row. Ours near an event beyond the days that the comparison covers.
  A comparison's row in Sources saying what became of it, and its files shown alone there. The day on which a person made
  a link. `mm checks`. Built; what it leaves out is U18b.
- [x] **U18b. What Checks still lacks.** A long page of balances is read in parts: the first and last ten amounts of a break
  and a hundred more when asked, and the balances that agree fifty at a time. Every change ends by comparing the history of
  names, identifiers and owners with what there is and writing the difference, so removing a file is in it, erasing one
  takes its values out, and the app's own check can replay them.
- [x] **U19. Design:** [History](../design/ui/history.md). One line for each save, named after its cause, never pruned. A
  change of thousands is counted by what differs, undoing previews what it will do, and what can't be undone says why.
- [x] **U19a. What History needs from the engine.** `planUndo` gives the request that undoes a change or why there is none,
  and what it leaves as it is. An undo keeps what it undid and can be done again, categories are changed by requests, a
  change keeps the accounts it altered and how many of its sources were erased, and a save that alters nothing is no change.
  [How it works](../design/database/history.md#undoing-a-change).
- [x] **U19b. A correction that a removal carried over is undone with its change.** When a source is removed, a decision is made
  again for another record. It now remembers which one it says again, so undoing the change that first made it withdraws
  both, and doesn't take the copy for a later change once the source is back.
- [x] **U19c. A removal keeps the latest word.** A decision that a removal makes again for another record is as old as the
  one it says again, so it doesn't replace what was said since, whether that was a description, a chosen record or that it
  happened.
- [x] **U20. Build:** History. All changes with their filters, the folding of alike lines and "Go to", the page of one
  change with what it made, changed and removed, and undoing with its preview first. A payment's and a source's history
  lead to it.
- [x] **U20a. The rest of [History](../design/ui/history.md).** `mm history` and the terminal. A payment reached from a
  change shows that entry unfolded, the accounts and names of a change lead to their pages, the message that ends long work
  leads to its change, "What" also offers what is gone, and "Undo" can't be chosen in a locked database. The history of a
  value that was copied from a source says so and opens the row, which the four tests of `SourceInfoSectionTest` are
  about. The terminal has a History place; a name leads to a page where one exists, so what was deleted is a name alone.
- [x] **U21. Design:** [Set-up](../design/ui/setup.md), with people and assets. A list of pages for the database and the device:
  people, assets and categories, [what comes in](../design/ui/setup-imports.md), and [the database and the
  device](../design/ui/setup-database.md), with what is done when two copies in the cloud differ.
- [x] **U21a. What Set-up needs from the engine.** A person sets a favourite, the kind, decimals and symbol of an asset, and
  removes a category with those inside it moved up, each undone as other changes are. The catalogue says what was added and what
  changed since, on either side. Connections are renamed, removed and given a signing key, a removed built-in strategy stays
  removed, and a location has weekend days, which matching counts with, and can be removed. Details of people and assets came
  with U9a, and what the cloud copy needs with U27a. See [Set-up](../design/ui/setup.md#what-has-to-be-added) and [what comes
  in](../design/ui/setup-imports.md#what-has-to-be-added). What [the database
  page](../design/ui/setup-database.md#what-has-to-be-added) lists is all with the page (U22b).
- [x] **U22. Build:** Set-up, with people and assets. `app/presenter/setup` and `app/ui/settings`: the list, people and their pages,
  assets and theirs, the tree of categories, locations, defaults and this device. Locations and defaults are now changes of
  the engine (`Edit.SaveLocation` and the like), which matches everything again. What comes in and the database are U22a
  and U22b.
- [x] **U22a. Build:** [What comes in](../design/ui/setup-imports.md): the page of each strategy (the list is there, and
  opens the editor), the catalogue (with
  "From catalogue" on assets and locations, whose installer then matches again), sharing, connections, folders, and names
  taken to another database or added from one. The assets' and categories' counts lead to their payments. Each
  is a page of `app/presenter/setup` with its screen. The wizard shares the catalogue, sharing and connections with them. A
  folder's own page is U12d's.
- [x] **U22b. Build:** [The database and the device](../design/ui/setup-database.md): the database's card with its copy in
  the cloud, its check, what takes up space and saving a copy, then databases and credentials. Each is a
  page of `app/presenter/database` with its screen in `app/ui/database`, reached from Set-up's list, on the desktop. The terminal's
  share of them is in U30a.
- [x] **U23. Design:** [The strategy editor](../design/ui/strategy-editor.md). One editor for files and APIs, on a real file,
  with the row, the rules and the record in view, and what each change does to the whole file.
- [x] **U23a. What the strategy editor needs of the readers.** Which rule gave each part, where a problem is, reading a file
  step by step, a try of a provider's server, secrets that only go to their own servers, and renaming. The list is in [the
  design](../design/ui/strategy-editor.md#what-has-to-be-added). Done before U24. `app/csvimporter` has `OpenedFile`
  (a file tried with one draft), `Trace`, `Problem`, `tryServer`, `guessStrategy` and `patternFrom`, and a connection's
  secrets only go to the [servers they were given for](../design/import-engine/downloads.md).
- [x] **U23b. Agreeing to a new server.** A download that names a server the secrets weren't given for is held, and the
  report in Sources names it with "Send its secrets to …", which agrees and downloads that connection again. `mm import`
  asks in a terminal and takes `--allow-server` (`ServerAgreement`, `app/importdirectory`, and `ImportRun.agree`, `app/apiimport`). Typing the
  secrets again is on the connection's page (U22a).
- [x] **U24. Build:** The strategy editor. It opens from a source's page, on a file that was read with the strategy or one from
  the computer. It has the rows, the rules and what a row becomes side by side, what differs from the saved strategy, which
  files, the query, the order of lines, about, the file as text, undo, saving and saving a copy. It takes the whole width.
  What it can't yet do is in U24a to U24d.
- [x] **U24a. The rest of the rules' forms.** Every part of "Then" is changed in the form, each line, account, person and order
  in a block of its own. A value says what it gives on the chosen row and offers the columns as they are typed, dates their
  formats, and a pattern can be made from a selection. A cell of the chosen row makes a condition, a rule, a date or a part.
- [x] **U24b. APIs in the editor.** Server, Requests with paging and dates, [trying the
  server](../design/ui/strategy-editor.md#trying-the-server) and a download as the sample. The rules of a request can be
  edited, and nothing tries them. The editor's old tests of APIs go with it.
  The server's settings, the requests with their rules beside the items of a download, and Try. A download of the database,
  a download file and the answers of a try are samples.
- [x] **U24c. Making a strategy from a file,** from a file that nothing recognises and from Set-up, with the columns found.
  Both ways say what was guessed or copied. A file that only has new columns is offered to the strategy that lacks them,
  and "Add a strategy" in Set-up takes a sample of the computer or starts one for an API. A PDF starts with its lines, and
  those with an amount that no rule catches are marked.
- [x] **U24d. The rest of the editor.** Checking all its files and seeing what would be added, a draft that is kept on the
  device and asked about on leaving, the page of a PDF and a rule made from a line, the tables of a SQLite file and
  `rowsFrom`, renaming, going back to the built-in one, a strategy changed elsewhere, a locked database, and stopping a
  large file.
  A draft is kept in the device's settings for its database. The report of what would be added is made on a copy of the
  database and can only be put away. A rule made from a line captures the parts that were marked and named.
- [x] **U24e. What the editor still lacks.** An account typed to try a file with, so that what it would add can be shown for
  one that names none; the same report for a download; the chosen line marked on a PDF's page; and "of 50,000 rows" while
  a large file is read. Also, the rows of a new SQLite query or text rule are shown while other rules are still to be
  written, so that the rules can be made from them.
- [x] **U25. Design:** [Spending](../design/ui/spending.md), with charts. A month or a year by category and currency, payments
  without a category given by who was paid, and bars and columns drawn by the app.
- [x] **U25a. What Spending needs from the engine.** `Categorise` can name a category that is typed, which is made with the
  same change. 5,000 payments are given one in under a second on a build server: what a payment refunds and shows is now
  read from its own records, not from all of them. The list is in [the design](../design/ui/spending.md#what-has-to-be-added).
- [x] **U26. Build:** Spending, with charts. A period with its totals, columns, category trees and pay, the page of a category,
  and "No category" by who was paid, with suggestions accepted one or all at once and a new category typed in the picker.
- [x] **U26a. What U26 left out of [Spending](../design/ui/spending.md).** "No category" says what the bank calls a group,
  and offers a category of that name, "according to" whoever says it. Money that came in from an account that was paid before
  offers "Find the purchase". On a phone a group opens as a page, and a transaction's category leads to the category's page
  for that month. The Curve and Barclaycard strategies now write "Bank's category", as the others do.
- [x] **U27. Design:** [The wizard, the overview and locking](../design/ui/wizard.md). The dashboard is a place called
  Overview, a locked database says so on every page in the same way, and of two copies that differ one is set aside as a file.
- [x] **U27a. What the cloud copy needs.** `CloudDatabases.status` is watched and gives the word, the lock and the trouble,
  and `look` asks nothing: what would open a browser or ask a password fails quietly. A copy says when and by which device
  it was uploaded, the device keeps the last change that the two agreed at, and whichever copy loses is set aside as a
  database, also for [Set-up](../design/ui/setup-database.md#two-copies-that-differ).
- [x] **U28. Build:** [The wizard, the overview and locking](../design/ui/wizard.md). `app/presenter/overview`, `app/presenter/status` and
  `app/presenter/wizard` with their screens: the Overview place, the line above every page of a database with a copy, the choice of
  two copies and the question before closing, choosing a database, and the wizard with the catalogue, the defaults,
  folders and the copy. The desktop app uses them. The wizard's connections step and shared strategies came with U22a.
- [x] **U28a. A lock greys out what writes.** A page's action says whether it writes, and so do the shared tick box, choices,
  picker and link row. All of them are greyed while `LocalWriteLock` holds a reason, which the desktop app provides from the
  database's lock. A dialog that is open when the lock arrives can't be saved either.

**Then what goes across all of them:**

- [x] **U29. [Search](../design/ui/README.md#search)** over everything. A page that is opened from the places or with Ctrl K
  (`app/presenter/search`, `app/ui/search`): accounts, people, payments and files, by old names, numbers and amounts. The box of
  Transactions now finds amounts and identifiers too.
- [x] **U30. The terminal,** with the pages that make sense there. `mm tui` (`app/tui`): Accounts and an account,
  Transactions and a transaction with where each figure came from, Sources with adding, looking, downloading, reading again
  and removing and their report, and the database, its cloud copy and the credentials file. What it leaves out is U30a.
- [x] **U30a. The rest of the terminal.** To do, Checks, Pay, Spending, the overview, the rest of Set-up (people, assets,
  categories, locations, connections, the catalogue, what a strategy is and adding one as a file), the database's check,
  size, tidying and copy, the other databases, what the credentials file holds, and the wizard's questions. On its pages:
  the actions on a transaction, adding and changing transactions, accounts and balances, the unidentified account, orders,
  and marking several payments. A command that tries a strategy on a file and shows each record with its rule numbers.
  History is U20a. Built: `app/tui` has a place for each of the ten, on the same `pages` as the windows; what
  writes isn't offered while the database is locked; `mm try-strategy` is the command.
- [x] **U31. The phone and the browser,** gone through page by page. `app/main/android` and `app/main/web` start the new app,
  which shares `app/ui/core` with the desktop one. Actions wrap on a narrow screen, system back and the browser's Back go
  back, no path is shown, a copy can be saved, shared and dropped files are added, and the browser says that banks refuse
  it and warns before a tab with changes is closed. `EveryPageTest` opens the places at a phone's width. The Android app asks for the large heap, as
  a preview of [a large database](../design/import-engine/README.md#what-still-grows-with-the-database) needs it. What
  could not be tried is in U31a.
- [x] **U31a. What U31 could not try.** Files were opened, added and saved and a folder chosen through the system's own
  dialogs, on an emulator image that has them, and in a browser through its own. A folder added on a phone is now called by
  its name, and a tablet and a phone held sideways got [what a short or wide screen needs](../design/ui/look.md). The
  browser build without WasmGC starts, tried by saying that the browser has none. Google was never signed in to: the browser's
  sign-in and copy in the cloud ran against a made-up Google. **Only the owner can check:** signing in on a real phone, which
  needs an Android OAuth client for `com.moneymanager` and the certificate that signs the app, signing in in a browser
  with a real web client, the dialogs of a real phone and its cloud providers, and a real browser without WasmGC.
- [x] **U32. Everything by keyboard,** readable by a screen reader, and with large type. What has the focus has a ring, Tab
  leaves a field of several lines, a day of a coverage bar is chosen with the arrow keys, every control has a name, and
  words wrap rather than being cut in large type. Set-up has a text size, as a computer's Java has none. `EveryPageTest`
  walks the pages on a phone and in a window, in normal and large type, and fails for what `test/app/ui` finds.
  No screen reader was tried: the semantics are tested, and Java has none to offer one on Linux.

## X. The switch

- [ ] **X1. Every real file gives the same balances,** or the owner agreed to the difference. The program that compares
  them, `//test/app/comparison:real_files`, reads the old database with SQL, so it works without the old app. Build it with
  `bazel build --config=rbe //test/app/comparison:real_files` and start `bazel-bin/test/app/comparison/real_files` yourself:
  `bazel run` would send the paths to BuildBuddy. Left: the owner's run on their own files.
- [ ] **X2. Every box is ticked** in [features](features.md) and [tests](tests.md).
- [ ] **X3. The programs start the new app:** desktop, Android, browser, `mm` and its terminal. The desktop installer's
  runtime includes `jdk.accessibility`, without which a screen reader on Windows hears nothing. Left: with the installed
  app, try Narrator on Windows, VoiceOver on a Mac, TalkBack on a phone and one in the browser.
- [ ] **X4. Every platform:** all labels on one pull request, with installers, the smoke test, and a start no slower than on
  `main`. The installer has its AOT caches again, trained by the startup probe on the sample database (`app_image_aot`). The
  startup times are tracked again, on the Pages site's performance page. Left: the labelled pull request.
- [ ] **X5. Lived with.** The owner uses it for real, beside the old one, until nothing is missing. What comes up becomes an
  item here.
- [x] **X6. The old app is deleted,** with its tests and the checks from G3 and G6. What the comparison expected is kept as
  text, so later changes are still checked against it. [The list of old tests](tests-by-name.txt) stays until X2 is
  ticked. The programs were pointed at v2 with it; what X3 still asks for is the screen readers.
- [x] **X10. What only the old app used in the build goes:** the compiler plugins only the old app used, and the
  libraries no module names any more. (The SchemaSpy rules stay: `//tools/schemaspy` documents the schema of the Pages
  site with them; log4j stays too, as the JVM programs' logging backend.)
- [ ] **X7. The documentation:** `CLAUDE.md`, `README.md`, the website, the guide to `mm`, its JSON and the documentation of
  the tables. `docs/v2/design` becomes the app's documentation. The differences and this plan go. Left: the differences and
  this plan go once the other boxes are ticked.
- [x] **X8. Moving over.** What someone with an old database sees, and [what they have to
  do](../differences/database/README.md#existing-databases). The screen that chooses a database names version 1's and says
  what becomes of it, and opening it says the same.
- [ ] **X9. Version 2.0.0.** `VERSION` is raised and the branch is merged into `main`, which publishes the release, and the
  new catalogue with it. Left: the merge (`VERSION` is 2.0.0).

## Risks

| Risk | What is done about it |
|---|---|
| The two apps drift apart while `main` changes | `main` only gets fixes, and they are brought over regularly |
| A cell for each row and column makes the database too large | T1 finds out before there is anything to change |
| Matching goes wrong in a case that nobody thought of | Made-up histories, real files, and S29 |
| The last 10% never ends | Features and tests are counted, so what is left can be seen at any time |
| It is correct, but no pleasure to use | U1 comes before the finished pages, and X5 before the merge |
| APIs no longer give out old payments | G5 reads those that the old database kept, so they are at least compared. A new database [starts without them](../differences/database/README.md#existing-databases) |
