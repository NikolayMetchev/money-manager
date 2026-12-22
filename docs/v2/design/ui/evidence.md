# Why, and what changed

Status: **for review**. Part of the [UI design](README.md).

## What it answers

Two questions can be asked of anything in the app, by whoever is looking at it, and they are different:

| | Asks | Answered from |
|---|---|---|
| **Why** | Why does it look like this *now*? | Its [records and decisions](../database/records.md), all still there |
| **History** | What did it look like *before*, and what changed it? | [Changes, and earlier versions](../database/history.md) |

They are two parts of one page, and are never mixed. A list of old versions doesn't explain the present, and the records
alone don't say what was different yesterday.

## What it shows

### Why

Three steps, the same for every transaction:

| | Shows | Example |
|---|---|---|
| 1. **What happened** | The transaction, and where it comes from | −47.30, *according to Monzo, 8 May* |
| 2. **Who says so** | Every record of it, which one was used, and what joined them | Two downloads |
| 3. **Where it says so** | The source itself, open at the place | The payment in the download of 8 May |

**Steps 1 and 2 are one page.** Choosing an amount, the date or the description opens its reasons under it, one at a time.
Only step 3 is a page of its own, so the paper is two clicks away from any figure.

In a window, the transaction and its source are side by side. Here −47.30 was chosen, and then its first record:

```
┌─ Hotel Bristol ─────────────────────────────────┬─ Monzo, download of 8 May ───────────────────┐
│ 2 May 2026                                      │ Item 14 of 31                  ‹ 13    15 ›  │
│                                                 │ GET /transactions?since=2026-05-01           │
│ According to Monzo, 8 May 2026.                 │                                              │
│                                                 │   id            tx_00009xQ                   │
│ ▾ Everyday card                      −47.30 GBP │   created       2026-05-02T19:12:08Z         │
│   ● Monzo, 8 May                 −47.30       › │ ▌ amount        -4730                        │
│     Used: the newest                            │ ▌ currency      GBP                          │
│   ○ Monzo, 3 May                 −50.00       › │   description   HOTEL BRISTOL                │
│     Older                            Use this   │   settled       2026-05-08T03:10:44Z         │
│     Both have the Monzo transaction id          │                                              │
│     tx_00009xQ.         Not the same payment    │ ▌ was used for this amount                   │
│                                                 │                                              │
│ ▸ Hotel Bristol                      +47.30 GBP │ What it became                               │
│     Room 40.00, breakfast 7.30                  │   This payment                               │
│     According to a receipt you typed            │                                              │
│                                                 │                                              │
│ History                                         │                                              │
│   8 May, 09:14    Monzo was downloaded          │                                              │
│                   −50.00 → −47.30             › │                                              │
│   3 May, 08:02    Monzo was downloaded          │                                              │
│                   Added                       › │                                              │
└─────────────────────────────────────────────────┴──────────────────────────────────────────────┘
```

**Two panes are the most there are,** however wide the window. Opening the source moves the list of transactions out of
the way, and closing it brings the list back at the same place.

On a phone, the reasons open in place too, and the source takes the whole screen. Back returns to the open reasons:

```
┌─ ‹  Hotel Bristol ───────────────┐      ┌─ ‹  Monzo, 8 May ────────────────┐
│ 2 May 2026                       │      │ Item 14 of 31          ‹     ›   │
│ According to Monzo, 8 May 2026.  │      │                                  │
│                                  │      │   id                             │
│ ▾ Everyday card       −47.30 GBP │      │     tx_00009xQ                   │
│   ● Monzo, 8 May     −47.30    › │  ──▶ │ ▌ amount                         │
│     Used: the newest             │      │ ▌   -4730                        │
│   ○ Monzo, 3 May     −50.00    › │      │ ▌ currency                       │
│     Older                        │      │ ▌   GBP                          │
│     Both have the Monzo          │      │   description                    │
│     transaction id tx_00009xQ.   │      │     HOTEL BRISTOL                │
│     Use this                     │      │                                  │
│     Not the same payment         │      │ ▌ was used for this amount       │
│                                  │      │                                  │
│ ▸ Hotel Bristol       +47.30 GBP │      │ What it became                   │
│ ▸ History                      2 │      │   This payment                 › │
└──────────────────────────────────┘      └──────────────────────────────────┘
```

#### Every fact says what it rests on

The amount may come from one record and the description from another. So the reason belongs to each fact, not to the whole:

| Reason | Shown as |
|---|---|
| Only one source says it | "According to Monzo" |
| Several say the same | "According to Monzo and 2 others" |
| They differ, and the newest was taken | "According to Monzo, 8 May. An older one says 50.00" |
| Dates differ, and the earliest was taken | "According to the card, 2 January. The bank says 5 January" |
| A person chose one | "From January.csv, chosen by you" |
| A person typed it | "Changed by you. Monzo says 47.30" |
| A newer source disagrees with what a person decided | The same, and **it is pointed out**: "A newer one says 47.30" |
| The app worked it out | "Worked out: 1 was sent, and 0.9995 arrived" |
| Nobody says it | "Nobody has said where this went", for what is on Unidentified |

**What everything has in common is said once,** at the top. A fact gets a line of its own only if it rests on something else,
if its sources differ, or if a person decided it. Every fact can still be opened, and then says it in full. (This is
[question 33](../../decisions.md#undecided).)

#### Many amounts

A trade has two or three amounts, and a payslip can have fifteen. Saying it once keeps them readable:

```
│ Pay, Acme Ltd                                     28 February 2026 │
│ According to payslip-2026-02.pdf.                                  │
│                                                                    │
│ ▸ Acme Ltd                                         −3,000.00 GBP   │
│     Salary 2,800.00, overtime 200.00                               │
│ ▸ HMRC                                               +400.00 GBP   │
│     Income tax 260.00, National Insurance 140.00                   │
│ ▸ Pension                                            +120.00 GBP   │
│ ▸ Everyday account                                 +2,480.00 GBP   │
│     According to Monzo, 28 February, and the payslip               │
```

- **Only the reasons of the chosen amount open.** For HMRC, the source opens at its two rows of the payslip, and at none
  of the others.
- **A part has no reasons of its own.** It is in the record that itemises the amount, the one that is marked as used.
- **A trade reads as one line, "gave 100.00 GBP for 115.00 EUR",** with its amounts under it. If it was filled in several
  goes, the fills are records of the same amount: "Kraken, 4 fills, together 0.25 BTC".

#### Many records

Two exports that overlap give two records of every payment. **Records that say the same are one line, with a count:**

```
│ ▾ Everyday account                                   −640.00 GBP   │
│   ● Santander, 3 files                               −640.00       │
│       January.csv, "CARD PAYMENT 0412"                           › │
│       2026.csv, "CARD PAYMENT 0412"                              › │
│       January.pdf, "Bill payment to card"                        › │
```

- **They say the same if they are from one institution, and give the same date and the same amounts for the same
  accounts.** Different words don't count as a difference. The words that are used are marked.
- **Folded, the line leads to the one that was used.** With only one record there is nothing to fold.
- **The one that is used comes first, then those that differ, then those that agree.**
- **What isn't used says why:** "older", or "Curve itself says where this went".

#### Why these belong together

Between records that aren't folded, the page says [what joined them](../import-engine/matching.md#steps), in a sentence:

| Joined by | Said as |
|---|---|
| A person | "You said that these are one payment" |
| A shared identifier | "Both have the Monzo transaction id tx_00009xQ" |
| The same line twice | "Both list this amount on this account, on the same day" |
| Each names the other | "Each says that it was the other" |
| One names the other | "The bank says it paid this card, and the card was paid the same day" |
| Several that add up | "21.58 and 0.27 add up to 21.85" |
| Amount and time alone | "The same amount, one working day apart, and nothing else fits" |
| Two halves of an exchange | "Two halves of one exchange, 2 seconds apart" |
| An answer | "You gave this as what was missing" |

#### What the source looks like

| Source | Opens as |
|---|---|
| CSV, Excel, QIF, OFX, SQLite | Its rows, at this one, under the names of the columns, with the cells that were used marked |
| PDF | The page itself, with the [line marked on it](../database/content.md#pdf-text), and the text that was read beside it |
| API | The item in the response, with the fields that were used marked, and the request |
| Typed | What was typed, and when |

- **Where one record takes several rows,** all of them are marked, and "Next" goes to the next one.
- **An amount that no cell gave,** such as a fixed fee, opens its row with nothing marked, and says "set by the strategy".
- **On a phone, a row is a list of names and values.** Fifteen columns don't fit side by side. A PDF opens at the marked
  line, and can be made larger.

#### The other way round

Every row or item of a source says what became of it:

| | Leads to |
|---|---|
| It became, or supports, a transaction | That transaction, and the other sources that support it |
| It couldn't be read | The message, and the strategy |
| The strategy left it out | The rule that did |
| It isn't counted yet | What is in the way |
| It only says something about an account | That account |

#### Accounts, people and assets

The same, for each name, identifier and owner: every source that gives it, and where. An account page can therefore answer
"why did this payment go to this account?" with "because that file calls it JO SAVINGS, and this account has that name".

```
│ Holiday fund                                                       │
│ ▾ Also called  JO SAVINGS                                          │
│     bank.csv, and 11 other files                                 › │
│ ▸ Bank account  GB 200000 12345678                                 │
│ ▸ Owner  Jo                                         Added by you   │
```

### History

#### Of one thing

A timeline, newest first. Each entry is one [change](../database/history.md#the-model):

```
│ History                                                            │
│                                                                    │
│ You changed it                                   3 February, 18:20 │
│   Phone                                                            │
│   Description   CARD PAYMENT 0412 → January card bill              │
│                                                          Undo    › │
│ card.pdf was added                               19 January, 10:42 │
│   Laptop                                                           │
│   Date          5 January → 2 January                            › │
│ bank.csv was added                                5 January, 09:03 │
│   Laptop                                                           │
│   This payment was added                                         › │
```

- **The cause is the title.** "Who did this?" is the question, and "an update" isn't an answer. It is a source and what
  happened to it ("Wise.csv was read again"), a [newer version of the app](../database/history.md#when-the-app-improves)
  ("Money Manager 2.3.0 worked it out again"), or "You".
- **Only differences are shown,** as before and after. An entry can be opened to see the whole thing as it was.
- **What the app recalculated with the same result isn't there,** because it isn't stored.
- **The latest three entries are shown,** with a count of the rest. On a phone only the count is.
- **It begins with how the thing came to be, and goes on after it ends.** If a payment turned out to be part of another, its
  last entry leads to that one.

#### Of one change

What did adding this file do? It is the same report as [when it was added](sources.md): transactions made, changed and gone,
new accounts, and what still needs a person. Thousands of them are counted by kind, and each count opens the list, read in
parts. The page belongs to [History](history.md).

#### Of everything

The list of all changes is a [place](history.md) of its own.

## What can be done

Each is one [`ImportRequest`](../import-engine/README.md#ways-in), which gives a preview and is then saved.

| A person | It becomes | Undone by |
|---|---|---|
| Says "Use this" beside a record | `RequestDecision.Believe`, for the `ChosenFact` that is open: amount, date, description, or whether it happened | `Withdraw`, or "Use this" beside another |
| Says "Not the same payment" | `RequestDecision.SameEvent` with `same = false`, between each record of that line and each of the others | `Withdraw` of all of them |
| Settles "a newer one says 47.30" | `Believe` the newer one, or the same decision again. Either clears it | `Withdraw` |
| Undoes an entry of their own | `Withdraw`, for each decision of that change that is still in force. A name or an owner that was typed: `Edit.RemoveFact`, or `Rename` to what it was | Deciding it again |
| Undoes "card.pdf was added" | `SourceChange.REMOVE`. For one that was removed, `RESTORE` | The other one |

- **"Not the same payment" always shows what it will do first,** as it makes a payment of its own: "This will be two
  payments". "Use this" only asks if something else changes too, such as the other side.
- **It is offered only where there is more than one record,** and never for a record of what was typed as an answer to a gap.
  There, undoing the answer is what is meant.
- **Reading again, and a newer version of the app, can't be undone.** The entry says so, instead of offering it.
- **An entry is undone as a whole.** The amount, date and description that were saved together go back together.
- **Typing another value isn't here.** That is the [form](transactions.md), which every fact leads to.

## Where it leads

| From here | To |
|---|---|
| A record | Its source, at the place |
| A row or item of a source | What it became |
| An account, a person, an asset | Its page |
| An entry of the history | The [change](history.md), with everything else that it altered |
| A strategy, or the rule that left a row out | [The strategy](setup.md#the-strategy-editor) |
| "Edit" | The [form](transactions.md) |

It is reached from every page, as "Why" and "History" are [parts of it](README.md#what-every-page-has). A link to a
transaction opens the page with nothing unfolded. A link from a problem, such as a balance that doesn't agree, opens it with
the amount in question unfolded.

## When things aren't normal

| | Is shown |
|---|---|
| Still loading | The transaction at once, with room kept for its reasons. The source's page or rows after it |
| It isn't counted yet | That it isn't, and why, before anything else: "Two records of 8 May disagree: 47.30 and 50.00". Both are open, each with "Use this" |
| It didn't happen | "Didn't happen, according to Monzo: declined", and the amounts struck through |
| Dozens of records of one amount, as of a trade filled in 60 goes | The first ten, and "50 more" |
| A source with 50,000 rows | The rows around this one, and more as it is scrolled |
| A record's source was removed | The transaction has been worked out without it, so it isn't in Why. History says when it went |
| It was erased | "A source that has been erased", with no name and nothing to open |
| A PDF's page can't be drawn | The text that was read, with the line marked, and why there is no picture |
| A PDF's line has no known place, as when it was typed | The page unmarked, and the text beside it marked |
| Nothing explains why two records were joined, as after the rules changed | "The app takes these for one payment", and "Not the same payment" beside it |
| The transaction is gone | When and why, with its history, and the one that took its place if there is one |
| Something was saved meanwhile | An open preview is worked out again before it can be confirmed (`RequestStatus.STALE`) |
| The database is locked | Everything can be opened. What can be done is shown, and can't be chosen |

## Queries

| For | There is | How fast |
|---|---|---|
| The transaction, its amounts, parts and records | `DetailQueries.transaction` | 1 second |
| The reasons of one amount, and their places | `DetailQueries.evidence`, asked when the amount is opened | 1 second |
| A source's rows, and what became of each | `SourceQueries.rows` | 1 second a part |
| "A newer one says" | `newerEvidence`, in the engine | With the transaction |
| The history of a transaction | `HistoryQueries.transaction` | 1 second |
| One change | `HistoryQueries.change`, which lists all of it for now | 1 second a part |
| A preview, or saving | `previewRequest`, `ImportPreview.confirm`. Each matches everything, so on 70,000 records it takes [seconds](../import-engine/README.md#full-pass-baseline). The page stays usable, and says that it is working it out | |

### What has to be added

**The engine, before the page can be built** (U5a). History can't say what isn't kept:

- **One request is one change.** `run` in `Requests.kt` starts a new change for every source change, edit and decision, so a
  form with a new date and a new description has two entries, and can't be undone as one.
- **Every change has its device.** `ImportRequest.device` only reaches the change that reads files and downloads.
- **What a change did to a source:** `change_source.action`, as in the [design](../database/history.md#schema). Without it,
  "added", "read again", "removed" and "restored" look alike.
- **Which change made a transaction:** [`transaction_made`](../database/history.md#schema). Only later changes leave
  a trace now, so the first entry is missing, and a change can't say how many it made.
- **Parts and "worked out" in the earlier versions.** `TransactionVersion` has neither.
- **An earlier version when a category is undone.** `assignCategories` keeps one, and `withdrawDecision` doesn't.

**The queries, with the page** (U6), each with a limit in `QuerySpeedTest`:

- **`DetailQueries.transaction`:** a reason for the date, the description, whether it happened, and each amount. It says
  which of the kinds [above](#every-fact-says-what-it-rests-on) it is, the record that was used, what the others say, the
  decision if there is one, and the newer value. The engine works it out with the code that concludes the transaction
  (`conclude`), so that the two can't disagree. Also each decision in force, with its id and change, as `Withdraw` needs it.
- **What joined the records:** a function of the engine that runs the matching steps over the records of this transaction
  alone, with the days that their sources cover, and says which step joined which two. Nothing is stored for it. Matching
  forgets the step now.
- **`DetailQueries.evidence`:** the names of the columns. For a PDF, the page, the line's text, its box, and how the page
  was read. For an API, the item alone and the paths that were used, instead of the whole response, which can hold a
  thousand items.
- **`SourceQueries`:** the source's `SourceKey`, which `sourceChanges` needs. Rows before a place as well as after it. The
  same for the items of a download. The bytes of a PDF. For each row, all five of the [outcomes](#the-other-way-round): now
  one that only names an account looks like one that was left out. The rule that left it out isn't stored, and is found by
  reading the source again without saving.
- **`DetailQueries.entity`:** each name, identifier and owner with the sources that give it, and their places.
- **`HistoryQueries`:** the history of an entity. For a transaction, entries with the cause, the device, and the differences,
  instead of the stored text. For a change, its cause, and what it made, changed and removed, counted, and listed in parts.

## What smaller front ends leave out

| | Leaves out |
|---|---|
| **Phone** | Nothing. The source isn't beside the transaction |
| **Browser** | Nothing |
| **Terminal** | The picture of a PDF's page. It shows the text that was read, with the line marked. The rest is the same, and Enter goes a step deeper |
| **Commands** | Everything that is done here. `mm transaction` prints the amounts, the records and their places, and gets the reasons and the history as well |

## Alternatives rejected

**A page of its own for step 2.** It is one more tap on the way to the paper, and hides the amount from its reasons.

**Three panes on a wide window: list, transaction and source.** It looks complete, but each is then too narrow for a CSV or
a PDF, and going back would mean something else depending on the width.

**Store what joined two records.** It could be shown without working anything out. But it would be one more conclusion to
keep true for every pair of records, and it is only asked for one transaction at a time.

**Count records that say the same, without a way to open them.** They look like noise until one of two files is removed. Then
it matters that the other one also says it.
