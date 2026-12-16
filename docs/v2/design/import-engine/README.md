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
interface ImportEngine {
    /** Keeps a file or a download as it arrived, before anything has read it. Keeping it twice gives the same source. */
    suspend fun keep(content: SourceContent): SourceKey

    /** Makes the records of each batch's source be exactly that batch's, then rebuilds what depends on them. */
    suspend fun import(batches: List<ImportBatch>): ImportReport

    /** The report [import] would give. Writes nothing. */
    suspend fun preview(batches: List<ImportBatch>): ImportReport

    suspend fun remove(sources: Set<SourceKey>): ImportReport

    suspend fun restore(sources: Set<SourceKey>): ImportReport

    /** What a person decided: these two are one event, this amount is wrong. */
    suspend fun decide(decisions: List<Decision>): ImportReport

    /** Everything a person sets up: accounts, people, assets, strategies, settings. */
    suspend fun edit(edits: List<Edit>): ImportReport
}
```

- **A batch holds one source's records, and how they were read.** Renaming an account or installing a strategy is an `edit`,
  so `ImportBatch` can't grow into a list of everything the app can do.
- **Content is kept first**, because a file that no strategy can read yet still has to be stored and shown.
- **All of them end in the same steps.** A decision, a merged account and a new file can each change which records belong
  together. None of them has its own way of updating transactions.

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
    R["Left out, and reported"]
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
| 7. Write | The result, and what is stored | One `change` |

**Read, then think, then write.** The engine loads what it needs, steps 1 to 6 work in memory, and step 7 saves the
difference. No step in the middle touches the database. This is what keeps the engine small: each step is a function from one
type to another, can be tested alone, and can't quietly rely on what another step has half written. It is also why a preview
is exact: it is the same work without step 7.

**One list is one change.** All its batches are saved together, or none are. History says "12 files added", and stopping half
way leaves nothing behind. A batch refused in step 1 is left out, and the rest go on. Only one call runs at a time.

## What it promises

| # | Promise | Meaning |
|---|---|---|
| 1 | **The batch is the truth about its source.** | Afterwards, the source's records are exactly the batch's: no more, no fewer. |
| 2 | **Doing it twice changes nothing.** | Importing the same batch again writes no rows. |
| 3 | **Order doesn't matter.** | The same sources and decisions give the same transactions, whichever came first. |
| 4 | **Other sources are never altered.** | Importing a file can change transactions that other files share, but not what those files said. |
| 5 | **People are never overruled.** | Decisions survive. One that no longer applies is reported. |
| 6 | **All or nothing.** | A failure leaves the database as it was. |
| 7 | **Nothing is silent.** | Anything refused, set aside or uncertain is in the report. |

Every one of these can be tested for any strategy, without knowing what its files look like.

## The report

`ImportReport` is all that a screen or the command line needs, for a preview and a real import alike:

- For each source, how many records are new, changed, gone and the same, and which parts of it could not be read.
- The transactions made, changed and removed.
- What needs a person: refused batches, events set aside, [suggestions](matching.md#suggestions), and decisions whose record
  is gone.
- New accounts and assets, as an unexpected one is often a sign that a name or a code was not recognised.

## Matching everything, or only what changed

Promise 3 is easiest to keep if every import matches all records again and writes only what differs. Matching is mostly
sorting and looking up. A trial of these rules on a real database of about 70,000 records took two seconds, in a slow language
and not counting the time to load them.

So that is the starting point. If it is too slow on a phone, the engine can match only the records that a change can reach:

1. Start from the new, changed and removed records, and those that decisions or changed accounts touch.
2. Add every record in the same transactions, and every record that any matching step could pair with one of these.
3. Repeat until nothing is added.

This is an optimisation, so it has to give the same answer as matching everything. Tests run both and compare.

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
