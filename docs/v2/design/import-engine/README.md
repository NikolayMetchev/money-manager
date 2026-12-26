# Import engine design

Status: **for review**.

The import engine is the only code that writes to the database. Its main job is to take what a source says and work out what
happened. It works the same way for every source, because a strategy has already put each one into the same form: an **import
batch**.

```mermaid
flowchart LR
    subgraph S["Strategies: one for each format"]
        CSV["CSV, Excel"]
        DOC["QIF, OFX"]
        PDF["PDF"]
        API["API"]
    end
    B["<b>List of ImportBatch</b><br/>one for each source"]
    subgraph E["Import engine: the same for all"]
        I["Recognise accounts"] --> M["Match records"] --> T["Build transactions"]
    end
    DB[("Database")]
    CSV --> B
    DOC --> B
    PDF --> B
    API --> B
    B --> I
    T --> DB
```

| Page | Covers |
|---|---|
| [Strategies](strategies.md) | How a file or a response is turned into batches |
| [Downloading from APIs](downloads.md) | What a strategy asks a provider for, and how |
| [Import batch](batch.md) | What a strategy hands over, and what importing the same file again does |
| [Recognising accounts, people and assets](accounts.md) | Working out which account a sort code or a name means, and which asset a code means |
| [Matching](matching.md) | Finding the records of one event, across any number of sources |

It writes the tables of the [database design](../database/README.md), and uses its words.

## Who knows what

| | Strategy | Engine |
|---|---|---|
| The file's format, columns and codes | Yes | Never |
| That a minus sign means money out | Yes | Never |
| Which account the file is about, and what it calls the others | Says what the file says | Works out which accounts those are |
| What is already in the database | Never | Yes |
| Whether two records are one event | Never | Yes |
| Balances, fees, double counting | Never | Yes |

A strategy is therefore a function: content in, batches out. It can be tested with a file and no database. The engine can be
tested with batches and no files.

**A new bank is a new strategy, and the engine doesn't change.** If a source can't be matched, either its strategy leaves out
something the source says, or the matching rules lack something that every source should have. There is never a rule for one
source. What a strategy can do is change a [setting](matching.md#settings): for now, only how many days apart two records may
be.

## Ways in

```kotlin
// Each is a function on the database.
suspend fun MoneyManagerDatabase.keep(files: List<KeptFile>, downloads: List<DownloadBatch>)
suspend fun MoneyManagerDatabase.previewRequest(request: ImportRequest): ImportPreview // .report, and .confirm()
suspend fun MoneyManagerDatabase.applyRequest(request: ImportRequest): ImportReport
// Saves, unless a transaction that isn't in `known` would be made, changed or removed. Then it is a preview.
suspend fun MoneyManagerDatabase.applyUnlessMore(request: ImportRequest, known: Set<Long>): ImportPreview

data class ImportRequest(
    val files: List<FileBatch> = emptyList(),               // each reads one source
    val time: ChangeStamp,                                  // when, and on which device
    val sourceChanges: Map<SourceKey, SourceChange> = emptyMap(), // REMOVE, RESTORE or ERASE
    val edits: List<Edit> = emptyList(),                    // accounts, people and assets: create, rename, merge, …
    val decisions: List<RequestDecision> = emptyList(),     // corrections, choosing a record, joining, voiding, …
    val typed: List<TypedRecord> = emptyList(),             // what a person typed: adds a record, or changes one
)
```

Decisions are withdrawn first. Then files are read and removed ones restored, sources are removed, and edits, typed records
and new decisions follow. So one form can edit an account and decide about the records it was just given.

**A typed record** is a source of its own, with a time, a description, details and claimed lines. A line can be one side of
an exchange, a fee of another line, and made of parts. The report gives its `SourceKey`, by which it is changed, removed,
restored and erased. A decision of the same request can be about it, as `typedRecordId(0)` for the first one, so a payment is
saved with its category and a fee with the decision that joins it. Changing one keeps its ids and what was decided about them.

**One request describes one save, and is one [change](../database/history.md#the-model).** The rules are checked at its end,
so both sides of a payment can be corrected by two decisions of one request. A request that only says what a transaction
is like (a category or a detail) or which refund belongs to it matches nothing again, and its report only says whether
something changed. A batch still describes just one source. A form can include both an edit
and a decision. A [folder replacement](../database/folders.md#when-a-file-is-replaced) can read a new file,
remove the old one and update the folder's file link in one request. No caller has to order separate writes.

- **Keep content first.** Even a file no strategy can read can be shown. This separate write doesn't replace
  anything. Cancelling the subsequent import leaves the file available to read.
- **Check the request as a whole.** At most one action per source. If any part fails validation, report the
  problems and apply none of it. To proceed with just the good files, submit those as a new request. In
  particular a refused replacement can never remove its predecessor. A valid batch can still report
  [unread rows](batch.md#importing-the-same-file-again).
- **Work out the result once.** Steps 1 to 6 produce the proposed writes and their report from one snapshot.
  Apply edits and decisions to the in-memory inputs before deriving the result. Skip irrelevant steps, e.g.
  changing a favourite needs no matching. A preview holds the plan, its report and the snapshot's
  [database mark](../database/history.md#knowing-that-something-changed) privately in the open session.
  Only the report is exposed to the caller.
- **Use one writer.** `apply` plans and writes in one call. `confirm` writes the previewed plan. Check the
  mark inside the write transaction before writing anything. If it changed, or the session closed, discard
  the plan and ask for a fresh preview. Never hold a lock while a person is deciding.

## Steps

```mermaid
flowchart TD
    A["<b>1. Check the batch</b><br/>Complete, and makes sense by itself?"]
    B["<b>2. Recognise</b><br/>accounts, people and assets"]
    C["<b>3. Compare</b><br/>with the source's records in the database"]
    D["<b>4. Match</b><br/>Which records are one event?"]
    E["<b>5. Conclude</b><br/>The legs of each event"]
    F["<b>6. Check the transactions</b><br/>Do they add up?"]
    G["<b>7. Write</b><br/>Only what differs, as one change"]
    R["Refuse the request and report why"]
    X["Set aside for a person"]
    A --> B --> C --> D --> E --> F --> G
    A -- no --> R
    F -- no --> X --> G
```

| Step | Takes | Gives |
|---|---|---|
| 1. Check | A batch | The batch, or why it is refused |
| 2. [Recognise](accounts.md) | What lines call their accounts and assets | Accounts and assets, some of them new |
| 3. [Compare](batch.md#importing-the-same-file-again) | The batch, and the source's stored records | Records that are new, changed, gone or the same |
| 4. [Match](matching.md) | All records, and decisions, with what people [corrected](matching.md#corrected-values) | Groups of records, and suggestions |
| 5. [Conclude](../database/records.md#2-work-out-the-legs) | One group, and the decisions about it | Legs and sub-legs |
| 6. [Check](../database/transactions.md#rules) | Legs | A transaction, or an event set aside |
| 7. Write | Proposed writes and the snapshot mark | One atomic commit if anything changed |

**Read, then think, then write.** The engine loads what it needs, steps 1 to 6 work in memory, and step 7 saves the
difference. No step in the middle touches the database. This is what keeps the engine small: each step is a function from one
type to another, can be tested alone, and can't quietly rely on what another step has half written. It is also why a preview
is exact: it is the same work without step 7.

**One commit for the whole request.** Save the differences, any [history](../database/history.md) and a fresh
mark together. A no-op writes none of them. A settings-only save can renew the mark without a history entry.
Stopping part way rolls back the entire request.

### The Monzo and Marcus slice

A date with no time can corroborate a timestamped record from the same statement date. The first matcher links
records when their own and claimed lines name the same accounts and asset, the amounts agree and each record
has exactly one candidate. If either record has several candidates, it leaves the records separate. E5 adds the
full time and business-day rules.

Each record keeps its own signed reading of the amount and the original text of its input cell. When two records
match, each account contributes one leg. Why can show both the account's own line and the other account's claim,
even when a strategy obtained the claim by reversing the sign of the same input cell. If the strategy supplies
a literal, Why still opens the originating row and leaves its cells unmarked.

F deduplicates identical file bytes. E4 compares readings of a source when the strategy changes or a later file
covers some of the same rows.

## What it promises

| # | Promise | Meaning |
|---|---|---|
| 1 | **The batch is the truth about its source.** | After a successful read, the source's records are exactly the batch's: no more, no fewer. |
| 2 | **Doing it twice changes nothing.** | Importing the same batch again writes no rows. |
| 3 | **Order doesn't matter.** | The same sources and decisions give the same transactions, whichever came first. |
| 4 | **Other sources are never altered.** | Importing a file can change transactions that other files share, but not what those files said. |
| 5 | **People are never overruled.** | Decisions survive. One that no longer applies is reported. |
| 6 | **All or nothing.** | A failure leaves the database as it was. |
| 7 | **Nothing is silent.** | Anything refused, set aside or uncertain is in the report. |

Every one of these can be tested for any strategy, without knowing what its files look like.

## The report

`ImportReport` is all that a screen or the command line needs, for a preview and a real import alike:

- Whether the request is ready, saved, refused or needs a fresh preview (`RequestStatus`: `READY`, `SAVED`, `REFUSED`,
  `STALE`), with the problems that refused it. Only a ready preview can be confirmed, and confirming it gives the report it
  showed.
- For each source, how many records are new, changed, gone and the same, and which parts of it could not be read.
- The transactions made, changed and removed, and the date, description and amounts of each, before and after.
- When a transaction would not add up, by how much and in which asset.
- What needs a person: refused batches, events set aside, [suggestions](matching.md#suggestions), and decisions whose
  record or line is gone.
- New accounts and assets, as an unexpected one is often a sign that a name or a code was not recognised.

## Matching everything, or only what changed

Promise 3 is easiest to keep if every change matches all records again and writes only what differs. Matching is mostly
sorting and looking up, but a person waits for it in every preview, and on a hundred thousand payments it took seconds. So
a request matches only the records that its changes can reach, and keeps the events and the
[suggestions](matching.md#kept-with-every-change) of the rest:

1. Start from the new, changed and removed records, and those that no stored event holds.
2. Add those that what is asked of all the records at once now answers differently: whether a source's statements of an
   account cover their day, and whether there is a statement of an account in an asset.
3. Add every record of the same events and questions, and every record that any matching step could pair with one of
   these. Of the step that [adds up](matching.md#several-that-add-up-to-one), only the lines of a set that does add up.
4. Repeat until nothing is added.

This is an optimisation, so it has to give the same answer as matching everything. Tests run both on made-up changes and
on imports, and compare. Whatever a step comes to ask about two records has to be asked here too.

Everything is matched if more than half of the records are reached, after a location changed, and when a new version of
the engine [works everything out again](../database/history.md#when-the-app-improves).

A change that brings no source, only what a person says, does no more than it must for the rest either:

- The records are read once before the change. After it only those are made again that it says something else about.
- A transaction whose records are all the same, and that no merge could change, stays as it is without being worked out.
- The [report](../ui/sources.md) compares only the transactions that were written, and adds up what an account holds
  only where one of them moved it.

These are optimisations too: tests make a long series of changes both ways and compare.

Reading the records and indexing them for step 3 is most of what a small change costs on a large database, and it is the
same before one change as before the next. So both are kept in memory from one request to the next, for the database last
changed:

- What sources said (records, lines, identifiers, orders and rows) is read again only when the database says that some of it
  was written: its [second mark](../database/history.md#knowing-that-something-changed). What edits and decisions say is
  read every time, and a record that they say the same about is the very same one.
- The index is of records, and a change looks in it for those that are still the very same ones, and builds another of only
  the rest. It is built again once more than one record in ten is another.

Both are optimisations, and tests compare them with reading and indexing everything, also after another program's writes.
They take some hundreds of megabytes on a hundred thousand payments. They are let go when the database is closed, and on
the JVM and Android before anything fails for lack of memory, after which the next change reads everything again.

A preview works on a [copy of the database](../ui/sources.md#the-report). On a computer and Android it is written to a file
without passing through memory, on a computer page by page.

### What still grows with the database

The rest of a preview grows with the database, as making it independent would take keeping a second record of what every
write touched, which is more to get wrong than the time is worth. Measured on a sample of 100,000 payments, warm, on a
computer's JVM:

| | Time |
|---|---:|
| A merge or rename of an account with 4,800 payments | about 5.5 s |
| Saying that one payment didn't happen | about 2.5 s |
| Of those: the copy | 0.2 s |
| Of those: what edits and decisions say, read before the change and again after it | 0.5 s each time |
| Of those: recognising every account and asset again, for a merge or rename | 0.7 s |

- **The first preview** after opening a database, or after a source wrote, also reads and indexes every record: about twice
  as long as a later one, or more.
- **What statements cover** is worked out over every record, about 0.1 s of each preview.
- **On a phone** memory counts more than time. On an Android emulator, 20,000 payments preview within the 192 MB an app
  gets by default, and keep 70 MB. 50,000 need the large heap (`largeHeap`), and keep 180 MB. 100,000 fit a large heap of
  576 MB, keep 350 MB, and a merge there takes half a minute or more.


### Matching and summing trial

A Kotlin prototype read saved observations from a real ledger. The 187,020 input entries were transfer observations and
the two sides of trade observations. The matching pass sorted them by timestamp and indexed candidates by the two accounts,
asset and exact amount, with a three-day cutoff. The summing pass added signed amounts by account and asset with
arbitrary-precision decimals. The inputs contain overlapping observations, so those totals measure the cost of summing
and are separate from customer-visible balances.

| Host | Read and decode input | Candidate pass | Sum |
|---|---:|---:|---:|
| Desktop JVM on i5-8250U | 370 ms | 46 ms | 24 ms |
| Android 36 emulator on the same host | 888 ms | 104 ms | 68 ms |
| Chrome on the same host | 284 ms | 106 ms | 65 ms |

The input was a local tab-separated export. The Chrome run compiled the same sort and candidate lookup to Kotlin/JS
and summed exact fixed-scale integers with JavaScript BigInt. Its decode measurement starts with the text already loaded.
Pass times are warm medians across ten runs. Keep a full-pass baseline in E17 and measure load, matching and writing
separately. The candidate pass excludes choosing matches, summing fills, date calendars and decisions. The full matcher,
production browser build and physical phone still need to be measured.

A desktop follow-up replayed 595 input batches in saved import order and ran both passes over the entire prefix
after each batch. At the last batch it processed all 187,020 entries. The candidate scan took 24 ms at the median,
38 ms at the 95th percentile and 52 ms on the last batch. Exact summing took 18 ms, 31 ms and 22 ms,
respectively. All 5,842 account and asset totals from the observation input agreed with an independent decimal sum.
This measures the growth of a full rescan. The full matcher still needs a repeat of this experiment because
the candidate scan does not measure the more expensive steps or durable writes.

### Full-pass baseline

`MatchingSpeedTest` (E17) imports generated statements: four accounts with a file a month each over two years, 50,000
events between them and 200 outsiders, 69,787 records in all. One run on BuildBuddy's JVM, when every import matched all
records:

| Step | Time |
|---|---:|
| Import every file but the last, as one request | 12.4 s |
| Load the records for matching | 0.8 s |
| Match and conclude them all | 2.0 s |
| Import one file again, unchanged | 3.6 s |
| Import the last month's file | 5.8 s |

Matching is at the two seconds the trial found. Importing one file then cost a load and a match, writing what differs and the report. The first
measurement, before these were in place, was quadratic: 14,000 records did not finish in five minutes. What it took:

- **Indexes for the later steps.** Sums, amount and time alone, and two names that differ look only at records sharing an
  account or an amount, within the furthest window a step allows (`Neighbours`). Pairs of decided records are found by
  their decision, not by comparing every two.
- **Kept statements.** SQLDelight's JDBC driver prepares every statement each time it runs, which was most of the time
  spent writing. `LedgerDriver` keeps a compiled statement per query and connection.
- **One pass a change.** The [suggestions](matching.md#kept-with-every-change) that matching finds are kept with the change,
  and the report reads them. Nothing is matched again to ask for them, nor when a file is imported again unchanged: that
  took 5.2 to 10.2 seconds before, and 0.9 to 1.5 after, on a day when importing one more file took 7 to 14 either way.
- **Smaller sums.** Adding up parts stops at sets that already pass the total, and amounts two or more apart are never
  compared at their common decimals.

## Alternatives rejected

**Let a strategy say how its records match.** It knows its source best. But matching is about two sources, and neither
strategy knows the other. Each would need settings for every source it might meet, and the result would depend on which of the
two was imported last.

**Match as each file arrives, against what is there.** It is less work for each import. But then a file that fits better can
arrive too late, and the same files give different transactions in a different order.

**Delete what a file made, and import it again.** It is the simplest way to update. But everything gets a new id, and
decisions lose what they were about.

**Let each part of the app write its own tables.** The engine would be smaller. But locking a database, recording a change and
rebuilding transactions would each have to be remembered everywhere.
