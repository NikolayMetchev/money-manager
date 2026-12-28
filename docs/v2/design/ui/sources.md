# Sources

Status: **for review**. Part of the [UI design](README.md).

## What it answers

**What has the app been told, and by whom?** Files, downloads and what was typed are one list, as they all do the same thing.
Most visits have one purpose: adding last month.

| Page | The answer | The details |
|---|---|---|
| [All sources](#all-sources) | What there is, what is new, and what couldn't be read | Grouped by where they come from: a folder, a connection, or by hand |
| [A report](#the-report) | What adding will do, or did | Payments added, changed and gone, new accounts, and questions |
| [A source](#a-source) | What it gave, and what it couldn't | Its [content](evidence.md#what-the-source-looks-like), with what became of each row |
| [What is covered](#what-is-covered) | For which days we have sources for each account, and where there are holes | A bar for each source |

## What it shows

### Adding

```mermaid
flowchart LR
    F["A file is dropped,<br/>folders are looked through,<br/>or a download is started"] --> R["It is recognised<br/>and read"] --> P["<b>The report</b><br/>what it will do"] -- "Add" --> G["It is done"]
    R -- "nothing fits" --> U["It is listed,<br/>with what can be done"]
    P -- "a question is answered" --> P
    G --> T["What is left<br/>is in To do"]
```

- **There is one way to add,** whatever it is. The app finds out what sort of file it is.
- **Any number are added together,** as one change with one report.
- **One that can't be read never stops the others.** It is left out, and the report says so.
- **A folder's files are fetched and read many at once,** and each is counted as it is done.
- **It goes on [in the background](README.md#long-work).** Reading, and then working out what it does, can take a while. Until
  "Add" is chosen nothing is changed, and stopping loses nothing.

### The report

The most important page here. **Before and after are the same page.** Before, its title is "What this will do", and it has the
buttons "Add" and "Not now". Afterwards it is "What this did", with "Undo".

**A normal month is one glance:** a sentence that says nothing is wrong, and the balances. All else is folded.

```
┌─ What this will do ──────────────────────────────────────────────────────────────────────────┐
│ 4 sources, for June 2026                                                Not now    [  Add  ] │
│                                                                                              │
│ All is well. Every row was read, nothing disappears, and every balance agrees.               │
│                                                                                              │
│ Balances after this                                                                          │
│   Current account     2,140.18 GBP    Agrees with the statement, 30 June                     │
│   Everyday card         812.40 GBP    Agrees with Monzo, 1 July                              │
│   Credit card          −412.66 GBP    Agrees with the statement, 28 June                     │
│                                                                                              │
│ ▸ 129 payments are added                                                                     │
│ ▾ 2 payments change                                                                          │
│     29 May    Corner Garage       Everyday card    −99.00 → −38.20 GBP    Monzo              │
│     31 May    Hotel Bristol       Everyday card    31 May → 1 June        Monzo              │
│ ▸ 5 new payees                                                                               │
│                                                                                              │
│ Where from                                                                                   │
│   Monzo, download of 1 July       63 added, 2 changed, 18 known already                      │
│   santander-2026-06.csv           41 added, 1 row left out                                 › │
│   card-2026-06.pdf                27 added, 1 row left out                                 › │
│   payslip-2026-06.pdf             1 added                                                    │
│   3 of the 132 are in two of these, so they are 129 payments                                 │
└──────────────────────────────────────────────────────────────────────────────────────────────┘
```

On a phone:

```
┌─ ✕  What this will do ───────────┐      ┌─ ✕  What this will do ───────────┐
│ 4 sources, for June 2026         │      │ 2 sources, for June 2026         │
│                                  │      │                                  │
│ All is well. Every row was read, │      │ One thing needs you.             │
│ nothing disappears, and every    │      │                                  │
│ balance agrees.                  │      │ Which account is this for?       │
│                                  │      │ export.csv                       │
│ Current account    2,140.18 GBP  │      │   ○ Savings                      │
│   Agrees, 30 June                │      │   ○ Joint account                │
│ Everyday card        812.40 GBP  │      │   Another account…               │
│   Agrees, 1 July                 │      │   Leave this file out            │
│ Credit card         −412.66 GBP  │      │                                  │
│   Agrees, 28 June                │      │ ▸ 41 payments are added          │
│                                  │      │ ▸ 2 new payees                   │
│ ▸ 129 payments are added         │      │                                  │
│ ▸ 2 payments change              │      │ ▸ Where from                     │
│ ▸ 5 new payees                   │      │                                  │
│ ▸ Where from                     │      │                                  │
│                                  │      │                                  │
│ [             Add              ] │      │ [   Add the rest: 1 source     ] │
└──────────────────────────────────┘      └──────────────────────────────────┘
```

#### What stands out

The sentence at the top is the verdict. **What isn't normal comes straight after it, unfolded,** in this order:

| | Is said as | With |
|---|---|---|
| A file needs an answer before it can be read | "Which account is export.csv for?", "Two strategies fit export.csv" | The accounts or strategies to choose from |
| Something disappears | "3 payments disappear, as the new statement.csv no longer has them" | The payments. For a replaced file, "Keep both" |
| Rows can't be read | "2 rows of card-2026-06.pdf can't be read" | Each row, and why |
| A source is left out | "scan.pdf isn't added: nothing recognises it" | Its [page](#when-nothing-recognises-a-file) |
| A balance no longer agrees | "Current account is 12.00 short since 14 June" | The payments of those days |
| An account of one's own is new | "New account: Savings, GB 200000 12345678" | "It is one I have" |
| A new payee looks like one there is | "Is HOTEL BRISTOL LTD the same as Hotel Bristol?" | "Yes" and "No" |
| Something can't be counted | "1 payment isn't counted yet: two sources disagree" | What each says |
| A correction lost its target | "Your change of 3 May has no payment any more" | Its [question](todo.md) |

- **Only what these sources cause is here.** What was waiting before is in [To do](todo.md), and isn't repeated.
- **Only a question about a file holds it back.** "Add" then adds the others. All else can be added as it is, and settled later.
- **Disagreement that was there before is said quietly:** "Still 12.00 short, as before".
- **Balances are those of accounts that one of the sources is a statement of.** Of payees, nobody wants to know it. If no
  statement gives a balance, the line has only the amount.
- **An answer works the report out again,** with everything else that was answered.
- **"It is one I have" and "Yes" are saved with the rest,** as another name or identifier of the account that is there. So
  the new one never comes to be.
- **Counts open their lists,** in place, and read in parts. In the first year's import, 20,000 payments are one line.
- **A payment that is only seen by one more source isn't a change.** It counts as "known already".

#### Afterwards

- **"Undo" removes what was added,** and restores what it replaced. It is one press, for the whole report.
- **What is left for a person** leads to its question in To do.
- **It can be opened again** from [History](history.md) and from each source. The balances are then left out: they were those
  of that day.

#### Without asking

A person can say that a folder or a connection is **added without asking**. Its report is then only shown afterwards. It is
still shown before, and waits, if:

- a payment would disappear, or a [replaced file](#folders) would leave the list,
- a file needs an answer,
- a correction would lose its target,
- or a row that could be read before no longer can.

What needn't wait is added. If nothing else waits, its report is shown as "What this did", with "Undo". Otherwise the report
of the rest says how many payments were added without asking. What waits is a line at the top of All sources, and in To do.

### All sources

```
┌─ Sources ────────────────────────────────────┬─ santander-2026-06.csv ───────────────────────┐
│ [ Add files ]  [ Look for new ]  [ Download ]│ Santander, for Current account                │
│                                              │ 1 June to 30 June · Added 1 July, on Laptop   │
│ ▌ 2 files wait for you                     › │                                               │
│                                              │ 41 payments. Every row was read.              │
│ Search   All kinds ▾   Any account ▾         │ Its last balance agrees: 2,140.18 GBP         │
│                                              │                                               │
│ ▾ Statements · on Google Drive     312 files │ Rows   Accounts   History                     │
│   2 left out                                 │                                               │
│     santander-2026-06.csv        1–30 June   │ All 42 ▾    Search                            │
│     card-2026-06.pdf             1–28 June   │   Date    Description        Amount   Balance │
│     payslip-2026-06.pdf            26 June   │   30/06   CORNER SHOP          -8.40  2140.18 │
│     309 more                                 │     Corner Shop                             › │
│ ▸ Downloads · on Laptop             12 files │   27/06   CARD PAYMENT       -380.15  2148.58 │
│   Look at this on that device                │     Credit card, with card-2026-06.pdf      › │
│                                              │   26/06   ACME LTD           2480.00  2528.73 │
│ ▾ Monzo                         19 downloads │     Acme Ltd, with payslip-2026-06.pdf      › │
│   Up to date until 1 July                    │   …                                           │
│     1 July              25 May to 1 July     │   01/06   Opening balance               81.24 │
│     18 more                                  │     Left out by the rule "Balance rows"     › │
│ ▸ Kraken                         7 downloads │                                               │
│   Needs you to log in again                › │ Read with Santander (CSV)                   › │
│                                              │                                               │
│ ▸ Added by hand                     26 files │ Read again   Export   Remove                  │
│ ▸ Typed by you                    9 payments │                                               │
│ ▸ Removed                                  3 │                                               │
└──────────────────────────────────────────────┴───────────────────────────────────────────────┘
```

- **Grouped by where they come from,** each with its state: when it was last looked through or downloaded, and what is wrong.
  A folder shows the folders inside it, if there are any.
- **The newest come first, by the days they cover** and not by when they were added. A person looks for "June".
- **It can be filtered** by name, kind of file, strategy or none, account, owner, days, and state: in use, not added, removed,
  with unread rows. The filters are [remembered](setup.md#what-a-device-remembers).
- **A file that is in two folders is in both,** and says so. It is one source.
- **Several can be chosen,** to read again, remove, restore or export them together. "All that are shown" is a choice too.
- **What was typed is here as well.** It leads to its transaction or [payslip](pay.md), where it is changed.
- **Comparison sources,** such as Koinly, are among the others, marked "only compared".

### A source

Its verdict, its content, and what became of it. The drawing above shows a file, chosen in the list.

| Part | Shows |
|---|---|
| What it is | Its name, whose it is, for which accounts and days, when it was added and by which device, and every folder it is in |
| The answer | How many payments it gave, and how many of them nobody else says |
| The verdict | Whether every row was read, and whether its balances agree. If not, the rows, first |
| The details | Its content. Files, downloads and PDFs differ only here |
| Its accounts | What it says about each: names, numbers, owners, and the balances it states |
| History | Added, read again, removed, restored, each leading to its [report](#the-report) |

**The content is the source as it came:**

| Source | Its views |
|---|---|
| CSV, Excel, QIF, OFX | Rows, under the columns of the file. An Excel file has its sheets |
| PDF | The page, its text by lines, and the rows that were made of it |
| SQLite | Its tables, and the rows that the strategy's query made of them |
| Download | Its items, and every request with its response, headers and time. The rest of a [login](../import-engine/downloads.md#talking-to-the-server) is never kept |
| Typed | What was typed |

- **Under each row is [what became of it](evidence.md#the-other-way-round).** The rows can be filtered by that, and by text in
  any column. "Unread" is one of the filters, and is chosen at first when there are some.
- **A link to a row opens the source there,** in the middle and marked, with the filters off. The rows before it are
  a button away.
- **A wide file scrolls sideways,** and its date and amount stay.
- **A failed download is a source too,** with the requests that worked and the message of the one that didn't, which can be
  copied.

### Folders

The page of a folder opens from the first line under its heading. Which folders there are is arranged in
[Set-up](setup.md), with the same page.

```
│ Statements                                                          │
│ On Google Drive · 312 files in use · 18 March 2024 to 30 June 2026  │
│ [ Look for new files ]   Download again                             │
│                                                                     │
│ New                                                                 │
│   2026/letter.pdf       No strategy fits this file                  │
│                         Try again   Leave it out                    │
│                                                                     │
│ ▸ Files                                                         312 │
│ ▾ Left out                                                        2 │
│     old                                                 Include it  │
│ ▸ Folders inside                                                  3 │
│                                                                     │
│ Files are for      the account they name ▾                          │
│   joint/           Joint account ▾                                  │
│ ☐ Add without asking                                                │
│ It is another Drive folder now…                                     │
│ Remove…                                                             │
└─────────────────────────────────────────────────────────────────────┘
```

- **"Look for new files" looks and adds in one step:** what is found goes straight to a report. All folders that this device
  can open are looked through together, or one of them alone.
- **Nothing is fetched until a person asks,** as with a [download](../import-engine/downloads.md#when-it-happens).
- **A file that can't be read can be left out for good,** and a folder inside it too. It is then no longer new, and isn't
  fetched again. "Include it" takes that back.
- **"Download again" fetches every file once more,** also those that couldn't be read, and reads again what was read before,
  with the strategies as they are now. What was removed stays removed. Where no payment would differ, it says that nothing
  is new.
- **A replaced file is one line of the report:** "statement.csv has been replaced. 38 payments were only in the old one", with
  "Keep both" and "Use only the new one". "Keep both" is chosen at first if any would disappear, since most often it is another
  month under the same name. If none would, the old one goes without a question.
- **A folder of another device** lists its files, which can all be opened, as the database has them. Only looking for new ones
  is for that device.
- **"It is somewhere else now"** is in its page. A person chooses the place, and the app says how many of its files are
  there: "310 of 312 are here". Few or none means it is probably the wrong one. For a folder of another device it says "It is
  on this device now", and for one of Google Drive "It is another Drive folder now".
- **"Remove"** stops the app looking there. What came from the folder stays.
- **A folder of Google Drive is chosen level by level,** from My Drive or from what was shared with the person.

### When nothing recognises a file

Its page opens like any other, with its rows or its text, and says how near it was:

```
│ export-may.csv                                       Not added yet │
│                                                                    │
│ Nothing recognises this file.                                      │
│   Santander (CSV)    has no column "Balance"                       │
│   Monzo (CSV)        11 of its 16 columns are missing              │
│                                                                    │
│   Look for a published strategy                                  › │
│   Read it as …                                                     │
│   Type it as a payslip or P60                              (a PDF) │
│   Make a strategy from this file                                 › │
│   Leave it out                                                     │
```

- **"Read it as"** tries a strategy a person chooses, and shows the report. It can only read what its columns allow.
- **"Make a strategy from this file"** opens the [editor](strategy-editor.md#making-one-from-a-file) with this file as its example. It
  starts with the columns, guesses the date, the amount and the description, and starts from the nearest strategy if one is
  near. Saving comes back here, with the report.
- **"Leave it out"** removes it, as any source is removed: it is under "Removed" and can be restored.
- **A strategy that is new or changed looks at what is waiting.** "Santander (CSV) can read 3 files that aren't added" is at
  the top of the list, and leads to their report.
- **A dropped file that nothing recognises is kept,** and is under "Added by hand". One that was found in a folder stays there
  and is only listed. (This is [question 41](../../decisions.md#undecided).)

**When it is the PDF that can't be read,** such as a poor scan, a person types what it says:

- **A payslip or a P60** can also be typed in the [form in Pay](pay.md#correcting-what-was-misread), beside the page, whether
  the file was read or not. The page of a PDF that gave no payment offers it.
- **For any file** it is the text, line by line, beside the page. It starts with what was read, and one page can be corrected
  alone. The strategy reads what was typed as if it had been printed.
- **It says that it was typed,** and what was read by itself is still there to go back to.

### Reading again

After a strategy was changed, the files it had read may give something else. **They aren't read again by themselves:** saving
the strategy says "24 files were read with this. See what would differ", and leads to a report of just those.

```
│ What reading again will do                      Not now    [ Save ] │
│ 24 files, with Santander (CSV)                                      │
│                                                                     │
│ 212 payments change. Nothing disappears.                            │
│   212 descriptions     CARD PAYMENT TO CORNER SHOP → CORNER SHOP    │
│ ▸ See all 212                                                       │
│ ▸ 1 file is left as it is                                           │
│     2019-03.csv: 2 rows that were read couldn't be read any more    │
```

- **Changes that are alike are one line with an example,** as a strategy changes the same thing everywhere.
- **What would lose rows is left as it is,** and says why. It can be read again all the same, after looking at it.
- **Each file keeps the strategy and the account it had,** and [corrections](../import-engine/batch.md#importing-the-same-file-again)
  stay on their payments.
- **Downloads are read again too,** from the responses that were kept. The provider isn't asked.
- **A single source, a chosen few, or everything** can be read again at any time.

### What is covered

**Do we have everything?** For each of one's own accounts, the days for which there is a source.

```
│ What is covered                          By account ▾   All years ▾        │
│                                                                            │
│                       2024          2025          2026                     │
│ Current account       ██████████████████████████████ ███  to 30 June       │
│   March 2026 is missing. The balance says that 212.4 GBP went out  Add    │
│ Everyday card                ████████████████████████████  to 1 July       │
│ ▾ Credit card         ██████████████████████████████████  to 28 June       │
│     PDF statements                  ████████████████████  to 28 June       │
│     Yearly CSV files  ████████████████████████████                         │
│ Savings               ███████                             to 5 July 2024   │
│   Nothing since 5 July 2024                                       Add      │
```

- **By account, or by strategy.** Opened, an account shows a line for each kind of source, so that overlaps are seen.
- **What covers a day.** A file that is a statement of the account, from its first day to its last. A download, from where
  the one before it got to until when it was made, so one that found nothing new counts too. What was typed by hand is not
  a statement: it shows by strategy, and never by account. A source that was removed, or only kept, covers nothing.
- **A hole is said to be missing only if something is.** If the balances on both sides of it agree, nothing happened in it, and
  it is a gap in the bar and no more. If no source states a balance, only a whole month is said: "Nothing for March 2026",
  or "Nothing since 3 April 2026" at the end. A statement that isn't due for a few weeks is no hole.
- **It starts at the first source, and ends today.** So a statement that is due is seen too. An account has no hole before
  its first source. One year at a time can be looked at.
- **Choosing a day of a bar lists the sources** that cover it. A name opens its kinds, and a kind lists its sources.
- **"Add" asks for what is missing:** at the end of an account that is downloaded, its connection asks for what is new.
  Otherwise a file is asked for.
- **It can be filtered** by account and by owner.

## What can be done

Each is one [`ImportRequest`](../import-engine/README.md#ways-in), shown as a report before it is saved.

| A person | It becomes | Undone by |
|---|---|---|
| Adds files, or looks for new ones | `files`, `folderLinks`. With "Keep both", `keepReplacedSources` | Undo: `SourceChange.REMOVE` for each, and `RESTORE` for what they replaced |
| Downloads what is new | `downloads`, from `Connections.prepareDownload`, and what looking through every folder finds | The same |
| Downloads everything again | `downloads`, from `Connections.prepareDownload(full)` | The same |
| Says which account, or which strategy | `SourceFile.account`, or the one strategy given to `readFile` | Reading it again with another |
| Says "It is one I have" | `Edit.AddFacts` with a `TypedFact.Name` or `AccountId`, or `Edit.InstitutionName` for a name like "Savings" | `RemoveFact`, or `Withdraw` |
| Reads again | `files`, `downloads`, with the strategies as they are now | Changing the strategy back, and reading again |
| Types what couldn't be read | `files`, with `SourceFile.typed` | Reading the page by itself again |
| Removes | `SourceChange.REMOVE`. What goes with it is shown first | `RESTORE` |
| Restores | `SourceChange.RESTORE`, without reading it | `REMOVE` |
| **Erases** | `SourceChange.ERASE` | **Nothing** |
| Exports | The bytes as they came. A download is a file of its requests and responses, which can be added elsewhere | |
| Says where a folder is, leaves something out, or lets it be added without asking | Settings, with no report | Changing them back |

- **Removing leaves what others also say.** The report counts both: "41 payments were only here and disappear. 3 stay, as
  card-2026-06.pdf has them".
- **Erasing is only offered for a source that was removed.** It says what is lost, that it can't be undone, and that copies of
  the database in the cloud and elsewhere still have it. A file that is still in a folder isn't added from there again.
- **"Download" brings everything that is new,** from the connections and the folders alike, so that one action is enough.
- **"Everything again" is a choice under "Download",** with a sentence that it can take long, and that it finds what the
  provider changed long ago.
- **The credentials file is unlocked where it is needed,** at the first download, and one connection that fails doesn't stop
  the others.

## Where it leads

| From here | To |
|---|---|
| A payment in a report, or what became of a row | Its [transaction](transactions.md) |
| An account | Its [page](accounts.md) |
| What a payment rests on | [Why](evidence.md#why) |
| A strategy, or the rule that left a row out | The [editor](strategy-editor.md) |
| A connection that needs a login | Its page in [Set-up](setup.md) |
| A balance that doesn't agree | [Checks](checks.md) |
| What is left for a person | [To do](todo.md) |

It is reached from every record in Why, from a change in History, from an account ("2 sources, to 30 June"), and from
questions about a file. **A file can be dropped anywhere in the app,** and "Add files" is also in the menu.

## When things aren't normal

| | Is shown |
|---|---|
| Nothing was ever added | Three ways to begin: drop a file, choose a folder, connect a bank |
| Nothing is new | "Nothing new in 3 folders", and no report |
| The file is already there | "statement.csv was added on 2 May as may.csv", and leads to it. If it was removed, "Restore it?" |
| It is being read, or worked out | How far it is, and "Stop". The page can be left, and the report is announced when it is ready |
| Something was saved meanwhile | The report is worked out again before it can be confirmed (`RequestStatus.STALE`), and what differs is pointed out |
| The request is refused (`REFUSED`) | The source that is to blame is left out, with the reason, and the report is of the others |
| The app was closed with a report open | Files from folders are simply found again. A dropped file or a download is under "Not added yet" |
| A strategy now sends a connection's secrets to another server | Nothing is sent. The report names the server, and "Send its secrets to …" agrees to it and downloads the connection. Agreeing is kept in the credentials file, and adds nothing by itself |
| A provider refuses the login, or a server is down | Its connection says so, with the message, and what to do. What had arrived is kept, and the next download goes on from there |
| The credentials file is locked, and a person doesn't unlock it | The connections that need it are left out |
| A file in a folder can't be opened | It is listed with the reason, and tried again next time |
| A strategy is gone | Its files stay as they are, and say that they can't be read again |
| 50,000 rows, or 10,000 sources | Both lists are read in parts |
| It was erased | "A source that has been erased", in History only |
| The database is locked | All can be opened and exported. Nothing can be added, and no report worked out |

## Queries

| For | There is | How fast |
|---|---|---|
| The list | `SourceQueries.list` | 1 second a part |
| Rows, and what became of them | `SourceQueries.rows` | 1 second a part |
| What is covered | `SourceQueries.coverage`, with `checkBalances` | 10 seconds |
| Folders and connections | `SetupQueries.folders`, `connections` | 1 second |
| Looking through folders | `FolderScanner.scanLocal`, `scanDrive`, through `ImportRun.prepareFolders` | As fast as the disk or Drive, showing how far it is |
| Downloading, reading again | `ImportRun.prepareDownloads`, `prepareReadAgain` | The same |
| The report | `ImportRun.preview`, `ImportRun.confirm` | On 70,000 records, about [6 seconds](../import-engine/README.md#full-pass-baseline) for a month's file, on a computer. Confirming only writes |
| Whether balances agree | `checkBalances` | With the report |

### What has to be added

**There is,** in the engine and `app/importdirectory`:

- **A report** that says what each payment was and is and which sources caused it, counts each source by payment, lists the
  rows left out and unread, describes the new accounts, has the balances and checks of the accounts with statements, and
  keeps what was already waiting apart from what the request causes.
- **One run:** `ImportRun.prepareFiles`, `prepareFolders`, `prepareDownloads` and `prepareReadAgain` give an `Adding`, which
  `preview` and then `confirm` save as one change. A file that is refused is left out of the report. `answer`, `leavingOut`
  and `changing` take what a person says, without fetching or reading the rest again.

**What keeps what arrived** is there too:

- **`keep`** stores a file added by hand, and a download before its report. It says nothing until it is added: balances,
  and how far a connection was downloaded, don't count it. A file that was never read is read again only when it is named,
  and a download when its report wasn't confirmed likewise.
- **Why a download went wrong** is stored with it, without secrets.
- **A download is read again** from its stored responses, with the strategy as it is now. A payment that gave a record before
  and can't be read now holds the whole download back.
- **Without asking:** `ImportRun.addUnasked` adds what needn't wait, for folders and connections.
- **A folder file that can't be read is remembered,** and is only fetched and read again when it or the strategies change, or
  when a person asks. One that a person leaves out is in `import_folder_skipped`.
- **How near a file is** to each strategy is `nearness`, beside `recognise`, and `firstStrategy` gives the strategy that the
  editor starts from (both in `app/csvimporter`, `Nearness.kt`). `prepareReadAgain` reads a file as a chosen strategy, or with
  pages that a person typed.
- **A preview is worked out on a copy** of the database, so the pages show what is saved meanwhile. Confirming writes what
  was previewed, without working it out again. If anything was saved in between, it says so and writes nothing.

**The queries** came with the page: the list of sources (U12, `SourceQueries.listing`) and what the page of one says
(`SourceQueries.overview`), and what is covered (U12a, `SourceQueries.coverage`: for each account the first and last day of
each source that is its statement, and up to when each download covers), each with a limit in `QuerySpeedTest`. Holes are
found from these and `checkBalances`. Adding a folder is `addLocalFolder` or `addDriveFolder`, and its settings are in `FolderSettings.kt`
(`app/importer`). Its page is `FolderPages` (`app/presenter/imports`). The filters are applied to the list by the page
(`app/presenter/imports`, `SourceFilter`), a source's rows are filtered by `SourceQueries.rowsShown`, its PDF pages are
`PdfQueries`, and the tables of a SQLite file are `platformSqliteFiles`. Still to come:

- **The rest of a source's content** (U12e): what [Why](evidence.md#what-has-to-be-added) adds, the rows under the file's
  columns, and a download's items.
- **A download as a file** (U12e), written and read back.

## What smaller front ends leave out

| | Leaves out |
|---|---|
| **Phone** | Nothing. A source isn't beside the list, a row is a list of names and values, and coverage shows one account at a time. Files can also be shared to the app from another one |
| **Browser** | Folders on a disk, which a page can't look through. Files can be dropped. Many banks refuse a download from a web page, which is said before it is tried |
| **Terminal** | The picture of a PDF's page, and dropping files: a path is typed instead. The report is the same |
| **Commands** | The report before. `mm import` saves at once, prints [what it did](../../../cli-json.md#what-import-prints), and holds back what [without asking](#without-asking) would. A removal that was asked for isn't held: of a replaced file, or by reading again |

## Alternatives rejected

**Ask for each file.** It is exact, but a month has ten, and nobody reads the tenth. One report for all of them also knows that
the bank's payment and the card's are one.

**No report when all is well.** It would save a press. But the first time a strategy is wrong, a thousand payments are in the
ledger before anybody looked. Who wants it can [say so](#without-asking) for a folder.

**Files are first put in a waiting list, and added from there.** Then each has a state that a person has to keep in mind, and
"added" means two things. A file is either in use or it isn't.

**Read again by itself when a strategy changes.** Years of payments could change because of one rule, without anybody seeing
it.

**Any hole in the days is an error.** Few accounts have a payment every week, and a list of false alarms isn't read.
