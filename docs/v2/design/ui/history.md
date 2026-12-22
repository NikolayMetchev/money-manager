# History

Status: **for review**. Part of the [UI design](README.md).

## What it answers

**What changed, when and why?** The history [of one thing](evidence.md#of-one-thing) is on its own page. This place has all of
it, for someone who sees that something is different and doesn't yet know what. Or who did something and wants it back.

| Page | The answer | The details |
|---|---|---|
| [All changes](#all-changes) | What was done, newest first | One line each, named after its cause |
| [A change](#a-change) | What it did | [Everything that it altered](evidence.md#of-one-change), before and after |

## What it shows

### All changes

A line is one [change](../database/history.md#the-model): everything that was saved together.

```
┌─ History ──────────────────────────────┬─ You gave 31 payments a category ────────────────────┐
│ Only what I did ○      What ▾   More ▾ │ 2 July 2026, 19:40 · Phone                  [ Undo ] │
│                                        │                                                      │
│ July 2026                              │ 31 payments have the category Groceries.             │
│   You gave 31 payments a category    › │ It is still so for all of them.                      │
│     Groceries · 2 July, Phone          │                                                      │
│   You answered 12 questions          ▸ │ ▾ Before                                             │
│     2 July, Laptop                     │     27 had no category                             › │
│ ▌ 4 files were added                 › │      4 had Eating out                              › │
│     129 new · 1 July, Laptop           │                                                      │
│   Monzo was downloaded, 9 times      ▸ │ ▾ Payments                                        31 │
│     Nothing new · Laptop               │     28 June   Corner Shop            −8.40 GBP     › │
│ June 2026                              │     21 June   Tesco                 −46.20 GBP     › │
│   You merged two accounts            › │     29 more                                          │
│     Current into Everyday · 28 June    │                                                      │
│   card-2025.pdf was removed          › │                                                      │
│     Undone · 12 June, Laptop           │                                                      │
└────────────────────────────────────────┴──────────────────────────────────────────────────────┘
```

On a phone:

```
┌─ History ────────────── Filter ──┐      ┌─ ‹  You gave 31 payments a ──────┐
│ July 2026                        │      │ 2 July 2026, 19:40 · Phone       │
│ You gave 31 payments a category ›│      │                                  │
│   2 July · Groceries · Phone     │      │ 31 payments have the category    │
│ You answered 12 questions      ▸ │      │ Groceries.                       │
│   2 July · Laptop                │ ──▶  │                                  │
│ 4 files were added             › │      │ Before                           │
│   1 July · 129 new, 2 changed    │      │   27 had no category           › │
│ June 2026                        │      │    4 had Eating out            › │
│ You merged two accounts        › │      │                                  │
│   28 June · Phone                │      │ 28 June  Corner Shop   −8.40   › │
│ card-2025.pdf was removed      › │      │ 21 June  Tesco        −46.20   › │
│   12 June · Undone               │      │ 29 more                          │
│                                  │      │ [             Undo             ] │
└──────────────────────────────────┘      └──────────────────────────────────┘
```

#### What a line says

**The title is the cause, and the line under it is what came of it.** Then the device, as there are
[no users](../database/folders.md#devices).

| The change | Title | Under it |
|---|---|---|
| Sources were added | "bank.csv was added", "4 files were added", "Monzo was downloaded" | "340 new payments, 5 changed" |
| Sources were read again, removed or restored | "Wise.csv was read again", "card.pdf was removed" | "212 payments changed", "27 are gone" |
| A source was [erased](../database/history.md#removing-and-erasing) | "A source was erased" | What went with it, without its name |
| A newer version of the app | "Money Manager 2.3.0 [worked these out again](../database/history.md#when-the-app-improves)" | "18 payments changed" |
| A person decided or edited one thing | "You changed Hotel Bristol" | "Description" |
| The same for many | "You gave 31 payments a category" | "Groceries" |
| A person arranged something | "You merged two accounts", "You renamed a category" | The names |
| A person typed something | "You added a payment", "You typed a payslip" | What it is |
| A change was undone | "You undid: card.pdf was removed" | "27 payments are back" |

- **One save is one line,** however much was in it. A file added with two answers is "bank.csv was added", and says "with 2
  answers".
- **A change that was undone says "Undone",** and stays where it is. The one that undid it is a line of its own. Each leads to
  the other.
- **What was added and brought nothing is there too,** as "Nothing new". It was done, and a source was kept.
- **What an erased source had done says "A source that has been erased".**

#### Alike lines fold

Answering [To do](todo.md) saves each answer by itself, and a download every morning brings mostly nothing. **Lines that
follow each other, of one kind, from one device, on one day, are one line with a count,** which unfolds: "You answered 12
questions", "Monzo was downloaded, 9 times". Downloads that brought nothing fold across days, up to a month. A folded line
has no "Undo" of its own.

#### Where it ends

**It doesn't. Nothing in History is ever thrown away,** and after years there are tens of thousands of lines.

- **It is read in parts,** newest first, as it is scrolled.
- **Lines are under their month,** and the month stays in view.
- **"Go to"** jumps to a month, and both ways can be scrolled from there.
- **The last line of all is the first change,** with "This is where the database began".

#### Filtering

| Filter | Leaves |
|---|---|
| **Only what I did** | What a person typed, decided, edited, removed or restored, and what they undid. Not what was added or downloaded or read again, nor the app's own changes. (This is [question Q-U19-1](../../decisions.md#undecided).) |
| **What** it altered | One account, person, asset or category, also one that is gone |
| **Cause** | Files and downloads, by hand, or the app |
| **Source** | One file, or one connection's downloads |
| **Device** | One device |
| **Dates** | From a day to a day |

- **"Only what I did" is a switch of its own,** as it is what people come for.
- **The filters are [remembered](setup.md#what-a-device-remembers).** What is left out is said at the top: "Only what you did.
  1,204 other changes are left out".
- **The app's filter by person doesn't apply here,** as a change is often about no one person.
- **One payment isn't a filter.** Its own page has its history.

### A change

**What did it do?** It is said as sentences with counts, never as a list of thousands.

| Part | Shows |
|---|---|
| What it is | The title, when, and the device |
| The answer | What came of it, in a sentence |
| The verdict | Whether it still holds: in force, undone, or partly replaced by later changes |
| The details | The counts below, each of which opens its list |
| Why | Its sources, or what was decided, and by which |

**For sources, this is the [report](sources.md#the-report) that was shown before they were added,** as "What this did". What is
only true at that moment, such as the balances and how much was known already, is left out.

**For what a person did,** it is each thing that differs, before and after, as in the drawing above.

#### Thousands of things

Reading a strategy's 24 files again, or the first year's import, alters thousands:

```
│ Wise.csv and 23 other files were read again                                       Undo isn't  │
│ 2 July 2026, 19:40 · Laptop                                                        possible   │
│                                                                                               │
│ 3,412 payments changed. 2 are new, and none are gone.                                         │
│                                                                                               │
│ ▾ Changed                                                                              3,412  │
│   ▸ Another description                                                                3,401  │
│       CARD PAYMENT TO CORNER SHOP → CORNER SHOP                                               │
│   ▸ Another date                                                                          11  │
│       30 May → 31 May                                                                         │
│ ▸ New                                                                                      2  │
│ ▸ Accounts and names                                                                      38  │
│                                                                                               │
│ Search                                                                        Any account ▾   │
```

- **The counts come first,** by what happened, and then by what differs: the date, an amount, the account, the description, the
  category, or whether it counts. One payment can be under two.
- **Each kind has one example.** Unfolded, it is its list, read in parts, newest first.
- **The lists can be searched and narrowed** to one account. So "what did this do to my savings?" doesn't need scrolling.
- **A row leads to its payment,** with this entry of its history unfolded.
- **A count of one is shown as the payment itself.**

## What can be done

### Undo

**Undoing adds a change. It takes none away.** Both stay in the list.

**It shows what it will do first,** as a [report](sources.md#the-report):

```
┌─ What undoing will do ─────────────────────────────────────────────────────┐
│ You merged Current account into Everyday account, 28 June                  │
│                                                                            │
│ Both accounts are as they were.                                            │
│                                                                            │
│ ▸ Payments that go back to Current account                             212 │
│                                                                            │
│ Changed again since, and left as they are                                  │
│   You renamed Everyday account to Daily, 30 June                         › │
│                                                                            │
│                                                        Cancel    [ Undo ]  │
└────────────────────────────────────────────────────────────────────────────┘
```

| The change | Undoing it | It becomes |
|---|---|---|
| Sources added or downloaded | They are removed, and what they replaced is restored. What was answered with them is withdrawn | `SourceChange.REMOVE`, `RESTORE` |
| Sources removed | They are restored | `SourceChange.RESTORE` |
| Sources restored | They are removed again | `SourceChange.REMOVE` |
| Decisions | Each that is still in force is withdrawn | `RequestDecision.Withdraw` |
| A name, number or owner added or removed | The opposite | `Edit.RemoveFact`, `Edit.AddFacts` |
| A rename | The old name is shown again | `Edit.Rename` |
| A merge | Both are as they were | `RequestDecision.Withdraw` |
| An account was made by hand | It goes, if nothing uses it | `Edit.Delete` |
| A category made, renamed, moved or removed | It is as before, and so are the payments that had it | [Has to be added](#what-has-to-be-added) |
| An undo | It is done again: "Do it again" | [Has to be added](#what-has-to-be-added) |

- **It reverses only what is still as that change left it.** A later change of the same fact wins, and is listed as "changed
  again since". If nothing is left to reverse, there is no button, and the page says which change replaced it.
- **What later changes built on it is listed:** an answer about a removed file's payment, say. The preview is the engine's, so
  what happens to each is exact. A correction that would lose its payment is kept, and becomes a
  [question](todo.md).
- **A download that is undone isn't fetched again** by the next one. The preview says so, and that restoring brings it back.
- **A whole change is undone.** To undo only one part of it, the thing's own page is used: "Put back" on a value, or the form.

### What can't be undone

**Where "Undo" would be, a sentence says why not and what can be done instead.** The button is never there and greyed out.

| The change | Is said as |
|---|---|
| Read again | "Reading again can't be undone. To get the old result, change the strategy back and read them again" |
| Worked out by a newer version | "This came with Money Manager 2.3.0, and can't be undone. A payment that is wrong now can be corrected" |
| Erased | "Erasing can't be undone. The content is gone from this database" |
| Something was deleted that nothing used | "Deleting can't be undone. It can be added again" |
| Removed, and erased since | "It has been erased since, so it can't be restored" |
| Added, and removed since | "It was removed on 12 June", which leads there |

Settings, strategies and folders have [no history](../database/strategies.md#no-history), and aren't in the list. The page
says so under its last line.

### The rest

Choosing, filtering and going to a month change nothing. A source is read again, removed or erased from
[its own page](sources.md#a-source), and a value is changed with the [form](transactions.md).

## Where it leads

| From here | To |
|---|---|
| A line | [The change](#a-change) |
| A payment in it | [The transaction](transactions.md), with its history unfolded |
| An account, a person, an asset, a category | Its page |
| A source | [Its page](sources.md#a-source) |
| What is still open after it | [To do](todo.md) |

It is reached from the places, from an entry of the [history of one thing](evidence.md#of-one-thing), from a source's history,
and from the message that ends [long work](README.md#long-work).

## When things aren't normal

| | Is shown |
|---|---|
| Nothing has happened yet | "What you add and change is listed here" |
| Nothing fits the filters | What the filters are, and "Show all" |
| Still loading | The titles first, then the counts. A count is never shown before it is right |
| A change with 100,000 things | The counts, and each list in parts |
| The thing that it altered is gone | Its name as it was, and its page, which says when and why it went |
| Its source was erased | "A source that has been erased", with no name and nothing to open |
| Something was saved meanwhile | New lines appear above, without moving what is read. An open preview is worked out again (`RequestStatus.STALE`) |
| Undoing is refused (`REFUSED`) | The reason, in the preview, and nothing is changed |
| The database is locked | Everything can be opened. "Undo" is shown, and can't be chosen |

## Queries

| For | There is | How fast |
|---|---|---|
| The list | `HistoryQueries.changes` | 1 second a part |
| One change | `HistoryQueries.change`, which lists all of it for now | Counts 10 seconds, a list 1 second a part |
| The history of a payment | `HistoryQueries.transaction` | 1 second |
| Which version of the app | `workedOutAgainBy`, in the engine | With the list |
| A preview of undoing, or doing it | `previewRequest`, `ImportPreview.confirm` | As for [Why](evidence.md#queries) |

### What has to be added

**What [U5a](evidence.md#what-has-to-be-added) brings,** and this page needs: one change per request, its device, what it did
to each source, which transactions it made, and complete earlier versions.

**The engine, besides, before the page can be built** (U19a):

- **The request that undoes a change.** A function beside `previewRequest` that makes an `ImportRequest` of what the change
  recorded, by the [table above](#undo), and says what it left out because a later change replaced it, and why nothing can be
  undone. It is then previewed and saved like any request.
- **That a change undid another:** a table `change_undo`, written from the request. Without it, neither line can say so.
- **What a change did that nothing records.** `createCategory` leaves only an empty change, and `category_version` has no name
  for one that was made or moved. A worth, a comparison's link and a closed question are decisions, and have only to be kept
  apart by kind when read.
- **Category changes in a request.** `createCategory`, `editCategory`, `removeCategory` and `undoCategoryRemoval` are outside
  `ImportRequest`, so they can't be previewed or undone like the rest.
- **Doing again what was undone:** a new decision with the same content as a withdrawn one.
- **What an erased source leaves behind.** `eraseSourceWithHistory` takes the source's rows from `change_source`, so the change
  that added it looks empty. It keeps how many there were.
- **Which accounts a change altered:** a table `change_account`, written where the earlier versions are. Otherwise the filter
  by account would have to read every version.
- **No change when nothing is altered and no source is added,** as when a form is saved as it was.

**The queries, with the page** (U20), each with a limit in `QuerySpeedTest`:

- **`HistoryQueries.changes`:** the filters above, and a start at a month. For each line its cause (the sources with their
  action, the decisions and edits by kind, the version), the names it needs, the counts, and whether it was undone. Folding
  alike lines is worked out in the page's model.
- **`HistoryQueries.change`:** on top of what U6 adds: the counts by what differs, and each list in parts, with search and one
  account. "After" is the earlier version that the next change of that payment kept, or the payment as it is now.
- **Later changes of the same things,** by transaction and by entity and fact.

## What smaller front ends leave out

| | Leaves out |
|---|---|
| **Phone** | Nothing. The list and a change are one after the other, and the filters are on a sheet |
| **Browser** | Nothing |
| **Terminal** | Nothing. A change opens in place of the list, and Enter unfolds a count |
| **Commands** | Undoing. `mm history` lists the changes, with the filters, and `mm history` with a change's number prints it. Both as text and JSON |

## Alternatives rejected

**Go back to how everything was on a day.** It sounds like the simplest undo. But it would also throw away every file added
since, and the earlier versions are a [log that nothing is worked out from](../database/history.md#earlier-versions).

**Take an undone line out of the list.** The list would be shorter. But then it couldn't say why the balance was different
yesterday.

**Keep only the last year.** Old changes are seldom read, but they are small, and the question "when did this become wrong?"
is often about something old.

**One line for each thing that changed.** Nothing would need to be opened to see it. But one file would fill a month, and what
a person did would be lost among what it did.
