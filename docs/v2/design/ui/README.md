# UI design

Status: **for review**. This is the framework: what the app is for, which places it has, and what every page has in common.
Each place has a page of its own. It is an **outline** until it is [filled in](#filling-it-in), one at a time.

It says what the UI does. How it looks is decided once, for all pages, and is only mentioned where it changes what a person
can do.
It says what the UI does. How it looks is in [the look](look.md), and is only mentioned here where it changes what a person can do.

**The main idea: every number can be opened, until you are looking at the paper it came from.** The database keeps apart what
we were told and what we conclude. The UI shows the conclusion first, because that is what people come for. What we were told
is one step behind it, everywhere, in the same way.

```mermaid
flowchart LR
    B["<b>A balance</b><br/>1,240.50"] --> T["<b>A transaction</b><br/>Hotel, −47.30"] --> R["<b>Its records</b><br/>Card, 8 May: −47.30<br/>Card, 3 May: −50.00"] --> S["<b>The source</b><br/>The download of 8 May,<br/>at this payment"]
    S -. "and back: what did this become?" .-> T
```

| Page | Covers |
|---|---|
| This one | Places, what pages have in common, and the plan |
| [Why, and what changed](evidence.md) | Records, sources and history, which every page leads to |
| [The wizard, the overview and locking](wizard.md) | How a database begins, and its copy in the cloud |
| [The look](look.md) | Type, colours, spacing, and how amounts, lists and problems are drawn |

## Places

A place answers one question. If a screen doesn't help to answer it, it belongs somewhere else.

| Place | Answers |
|---|---|
| [Overview](wizard.md#the-overview) | How do things stand, and is anything waiting? |
| [Accounts](accounts.md) | What do I have, and where? |
| [Transactions](transactions.md) | What happened? |
| [Pay](pay.md) | What did I earn, what was taken off, and is it right? |
| [Spending](spending.md) | What did the money go on? |
| [To do](todo.md) | What does the app need from me? |
| [Sources](sources.md) | What has the app been told, and by whom? |
| [Checks](checks.md) | Does it all agree with what others say? |
| [History](history.md) | What changed, when and why? |
| [Set-up](setup.md) | How is it all arranged? |

```mermaid
flowchart LR
    SRC["<b>Sources</b><br/>what arrives"] --> TX["<b>Transactions</b><br/>what happened"]
    TX --> ACC["<b>Accounts</b><br/>what it adds up to"]
    TX --> PAY["<b>Pay</b><br/>the payslips among them"]
    TX --> SP["<b>Spending</b><br/>what it went on"]
    ACC --> CHK["<b>Checks</b><br/>does it agree?"]
    PAY --> CHK
    SRC -- "a question" --> TODO["<b>To do</b>"]
    TODO -- "an answer" --> TX
```

History records every step of this, and Set-up is what it all rests on.

**A small screen shows Accounts, Transactions, Pay and To do, and the rest behind "More".**

## What the app opens with

**Where the person left off.** Only a database that isn't set up yet comes first:

```mermaid
flowchart TD
    S(["The app is opened"]) --> D{"Is there a database?"}
    D -- no --> N["<b>Choose one,</b><br/>or where to keep a new one"] --> W
    D -- yes --> W{"Is it set up?"}
    W -- no --> Z["<b>The wizard</b>"]
    Z -- "finished or skipped" --> A["<b>Overview</b>"]
    W -- yes --> L{"Is a place<br/>remembered?"}
    L -- no --> A
    L -- yes --> P["<b>That place</b>"]
```

- **The [wizard](wizard.md#the-wizard) always ends on the [overview](wizard.md#the-overview),** whatever was open before.
- **Only a place is remembered, such as Sources,** and not the page of one account or transaction. That may be gone, or
  another database may be open. Someone who leaves the app on an account's page returns to the last place they were at.
- **The place is remembered by the device,** outside the database. Looking something up on the phone doesn't move the
  computer.
- **That it is set up is kept in the database.** So opening the same one on a second device doesn't ask everything again.

## What is shown

**A page is about one thing that a person would name:** an account, a transaction, a payslip, a file. It isn't about a table
of the database, or a step of an import.

| Thing | Its page is in |
|---|---|
| Account | Accounts |
| Transaction | Transactions |
| Payslip, P60 | Pay |
| File, download, something typed | Sources |
| Statement balance, comparison source | Checks |
| Category | Spending |
| Exchange order | Accounts |
| Change | History |
| Person, asset, strategy, connection, import folder | Set-up |

- **Wherever a thing is mentioned, it is a link to its page.** There is one page for each thing, whichever way it was
  reached.
- **A page that is open stays right.** If something else changes it, it is shown as it is now. If the thing was merged, the
  page is that of the one that stayed. If it is gone, the page says when and why, with its history.

## What every page has

The same parts, in the same order. A page leaves out what it has no use for.

| Part | Says |
|---|---|
| **What it is** | Its name, and the two or three facts that tell it from others |
| **The answer** | The figure or the state that people open the page for |
| **The verdict** | Whether it agrees with what else is known. If not, what is wrong, in a sentence, with the button that puts it right |
| **The details** | What the answer is made of. Each line leads to its own page |
| **Why** | [The records behind it, and where they were read](evidence.md#why) |
| **History** | [What changed](evidence.md#history), newest first |

A payslip shows what this gives:

| Part | On a payslip |
|---|---|
| What it is | Acme Ltd, employee 7, paid 28 February, month 11 |
| The answer | Gross 3,000.00, deductions 520.00, net 2,480.00 |
| The verdict | It adds up. The bank received the net pay on 28 February. But month 10 is missing: **fill in** |
| The details | Earnings and deductions, each leading to its transaction |
| Why | The PDF, with the line of each figure marked |
| History | "Added", "Pension corrected by you" |

**A list and the page of what is chosen in it belong together.** They are side by side where there is room, and one after the
other where there isn't. Going back returns to the same place in the list.

## Principles

1. **The answer first, then the reason.** Ids, formats and matching steps are never in the way, and never out of reach.
2. **What is settled is quiet.** A hundred rows that agree are one line, which can be opened. What doesn't agree stands out.
3. **A problem is shown where it matters, with its solution.** It is also in [To do](todo.md), but nobody has to go there to
   find out that the account they are looking at is wrong.
4. **Say who says so.** "According to Monzo", "chosen by you", "worked out". What we conclude is never shown as if a bank had
   said it.
5. **Nothing is silent.** Whatever the app left out, filtered or couldn't read, it says how many, and leads to them.
6. **Show what it will do, before it is done.** An import, a merge or a removed file can change hundreds of transactions. The
   person sees which, and then agrees.
7. **What a person did can be undone,** from the same place and in the same way. The exception is erasing, which says so.
8. **One way to do each thing.** The same form edits a transaction wherever it is opened. One list, one filter and one picker
   are used everywhere.

## Doing things

A person never edits what a source said. What they do is kept beside it, so the UI always offers the same three kinds of
thing:

| A person | Examples | Undone by |
|---|---|---|
| **Tells** the app something | A cash purchase, a payslip typed by hand, an account's other name | Removing it |
| **Decides** between what it was told, or against it | Another description, "these two are one payment", "this didn't happen", a merge | Undoing the decision |
| **Arranges** things | A favourite, a location, a connection, a strategy | Changing it back |

- **Nobody has to know which kind it is.** They edit a field. The app stores it in the [right
  way](../database/entities.md#sources-decisions-and-settings), and can say afterwards "you changed this on 9 January".
- **The effect is shown before it is saved,** if it goes beyond what is on the page. It is the engine's
  [preview](../import-engine/README.md#ways-in). If another save intervened, show the updated preview before confirming.
- **Save the form together.** Fields with history share one change and are undone together. Settings have no history.

## Finding things

- **One search, over everything:** accounts, people, transactions, files. It also finds old names, identifiers and amounts.
  It is [reachable from every page](#search).
- **One filter by person, for the whole app.** It starts with the [favourites](../database/accounts.md#owners), and applies to the
  overview, Accounts, Transactions, Pay, Spending, Checks and To do. Each says what it is leaving out, such as "3 accounts have
  no owner". Search and links ignore it.
- **Other filters belong to a list,** such as dates, an asset or an amount. They are part of where a person is, so going back
  brings them back.

### Search

It is above the places, and behind "More" on a phone. Ctrl or Command with K or F opens it from anywhere. It is a page: going
back returns to where one was.

```
┌─ Search ─────────────────────────────────────────┐
│ 12.50                                            │
│ Accounts (1)                                     │
│   Coffee stand                                   │
│     Also called THE COFFEE STAND LTD             │
│ Files (1)                                        │
│   statement-2026-05.csv                          │
│ Payments                     Also those of 12.50 │
│   Everyday → Coffee stand             −12.50 GBP │
│     3 May 2026                                   │
│   All of these payments                        › │
└──────────────────────────────────────────────────┘
```

- **What is found comes in groups:** accounts, people, files and payments. A name that starts with what was typed comes first.
  A group shows its first few, and the rest on asking.
- **What was found by something else than its name says so:** "Also called …", or the number with what it is. A number is found
  however it is spaced or hyphenated.
- **Payments are found as the box of [Transactions](transactions.md) finds them:** by the description, what a record calls them,
  an account, a detail, an identifier or an amount, whether it went in or out. The newest are shown, and the rest is that list.
- **Choosing one opens its page beside.** A chosen payment can also be shown among all payments, to see what was around it.

## Words

The design's own words are for us. The UI uses plain ones:

| In the design | In the UI |
|---|---|
| Leg | An amount in or out of an account. The word isn't shown |
| Sub-leg | What it was made of |
| Record | What a source says: "Monzo says …" |
| Claim | "According to Monzo" |
| Evidence | "Because" |
| Decision | "You decided", "You changed" |
| Void | "Didn't happen" |
| Set aside | "Not counted yet" |
| Gap | "Missing" |
| Entity | Account, person or asset |
| Reading again | "Read again". It is never "re-import" |

## Long work

Adding files, downloading and reading again can take minutes. They go on in the background, and the app stays usable. What is
running is shown in one place, can be stopped, and ends with a [report](sources.md), which can be opened later from History.
An import that is stopped half way changes nothing.

## Front ends

The app has windows on a computer, a phone and a browser, a full-screen terminal, and commands that print text or JSON.

```mermaid
flowchart LR
    Q["<b>Queries</b><br/>one for each page"] --> M["<b>Page</b><br/>what is shown, and what can be done"]
    E["<b>Import engine</b>"] --> Q
    M -- "what a person did" --> E
    M --> D["Windows, phone, browser"]
    M --> T["Terminal"]
    Q --> J["Commands, JSON"]
```

- **What a page shows is worked out once,** without knowing how it is drawn. Each front end draws it.
- **Commands print a transaction as its legs:** the account, asset and amount of each. When one account is listed, its own leg
  comes first, and the others are in a list.
- **A page never writes.** It hands the [engine](../import-engine/README.md#ways-in) one request for the whole form.
- **A page asks for what it shows,** and no more. Long lists are read in parts.
- **Not every front end has every page.** But what it does have means the same.

### How fast

Every query has a limit on a ledger of 100,000 transactions, all in one account, checked by `QuerySpeedTest` in
`core/queries`. The limits are several times what a CI machine takes, so that only a query that got much slower fails.

| Query | Limit |
|---|---|
| A part of a list, one transaction, Why, "Are these one?" | 1 second |
| A part of one account's transactions, with the balance after each | 3 seconds |
| Accounts, Spending, Pay, Checks, To do, Set-up | 10 seconds |

No part of a list reads a large table from end to end. The balance after each row is the exception in cost, not in plan:
it adds up every older amount of the account, through an index.

## Filling it in

Each place gets a pull request of its own, which turns its outline into a design. Every design has the same headings, in this
order. [Why, and what changed](evidence.md) is an example:

| Heading | Says |
|---|---|
| **What it answers** | The question, and for whom |
| **What it shows** | The [parts](#what-every-page-has) above, with drawings |
| **What can be done** | Each action, what it becomes in the engine, and what undoes it |
| **Where it leads** | And from where it is reached |
| **When things aren't normal** | Nothing there yet, too much, still loading, something wrong |
| **Queries** | Which there are, and how fast they have to be. **What has to be added** lists what is missing, for the item that builds the page |
| **What smaller front ends leave out** | The phone, the browser, the terminal and the commands |
| **Alternatives rejected** | If there are any |

**Drawings show what is there and in which order, not how it looks.** That is decided once, for all pages.

- **They are plain text,** in a code block, drawn with box characters and at most about 100 columns wide. So they can be
  changed and compared like the rest of the page.
- **At least one is for a window and one for a phone.** A detail can be drawn alone.
- **What is in them is made up but realistic,** with names, dates and amounts that add up. Never use real ones.
- **`›` leads to another page.** `▸` can be unfolded, `▾` is unfolded, `●` is chosen or used, `○` isn't, and `▌` marks a
  place.
- **A flow with several steps is a mermaid diagram.**

**Every query and request is named as it is in the code.** A question that only the owner can answer goes to
[decisions](../../decisions.md#undecided), and the page is written with the answer that is recommended there.

| Order | Page | Because |
|---|---|---|
| 1 | [Why, and what changed](evidence.md): **for review** | Every other page leads to it, and it is the most different from what people know |
| 2 | [Transactions](transactions.md): **for review** | Shows whether evidence works in practice |
| 3 | [Accounts](accounts.md): **for review** | The page that is opened most |
| 4 | [Sources](sources.md): **for review**, and [To do](todo.md) | Together they are what happens when a file is added |
| 5 | [Pay](pay.md) and [Checks](checks.md): **for review** | |
| 6 | [History](history.md): **for review**, and [Set-up](setup.md), with the page of a [person](setup.md#a-persons-page) | |
| 7 | [Spending](spending.md): **for review** | Nothing has a category at first |
| 8 | [The wizard, the overview and locking](wizard.md): **for review** | They are made of the other pages |

## Alternatives rejected

**A place for each kind of input,** such as CSV, PDF and API. That is how importers are built, but nobody thinks "I want to
see my CSVs". They are all sources, and differ only in what is shown when one is opened.

**A separate audit screen for each kind of thing.** It was natural when history was kept separately for each. Now a change is
one thing, whatever it altered, and "Why" and "History" are parts of every page.

**Show the records only to advanced users.** The page would be simpler. But the first time that two banks disagree, everybody
is an advanced user. One step behind the answer is out of the way enough.

**Put everything that is wrong in To do, and nowhere else.** There would be one place to look. But an account that shows a
wrong balance, without saying so, is worse than one that shows nothing.
