# Why, and what changed

Status: **for review** as an outline. Part of the [UI design](README.md).

Two questions can be asked of anything in the app, and they are different:

| | Asks | Answered from |
|---|---|---|
| **Why** | Why does it look like this *now*? | Its [records and decisions](../database/records.md), all still there |
| **History** | What did it look like *before*, and what changed it? | [Changes, and earlier versions](../database/history.md) |

They are two parts of one page, and are never mixed. A list of old versions doesn't explain the present, and the records alone
don't say what was different yesterday.

## Why

### From an amount to the paper

Three steps, the same for every transaction:

| | Shows | Example |
|---|---|---|
| 1. **What happened** | The transaction, each amount with a line saying where it comes from | −47.30, *according to the card, 8 May* |
| 2. **Who says so** | Every record of it, side by side, and which one was used | Two records of the card |
| 3. **Where it says so** | The source itself, open at the place | The payment in the download of 8 May |

```mermaid
flowchart LR
    subgraph one["1. What happened"]
        T["<b>Hotel</b>, 2 May<br/>Card −47.30<br/>Hotel +47.30"]
    end
    subgraph two["2. Who says so"]
        R1["<b>Card, download of 8 May</b><br/>−47.30, settled<br/><i>used: the newest</i>"]
        R2["<b>Card, download of 3 May</b><br/>−50.00, pending<br/><i>older</i>"]
        R3["<b>Receipt, typed by you</b><br/>Room 40.00, breakfast 7.30<br/><i>used: the only one with items</i>"]
    end
    subgraph three["3. Where it says so"]
        S1["The item in the response"]
        S2["The item in the response"]
        S3["What you typed"]
    end
    T --> R1 --> S1
    T --> R2 --> S2
    T --> R3 --> S3
```

### Every fact says what it rests on

The amount may come from one record and the description from another. So the reason belongs to each fact, not to the whole:

| Reason | Shown as |
|---|---|
| Only one source says it | "According to Monzo" |
| Several say the same | "According to Monzo and 2 others" |
| They differ, and the newest was taken | "According to Monzo, 8 May. An older one says 50.00" |
| A person chose one | "From January.csv, chosen by you" |
| A person typed it | "Changed by you. Monzo says 47.30" |
| A newer source disagrees with what a person decided | The same, and **it is pointed out** |
| Nobody says it | "Nobody has said where this went", for what is on Unidentified |

### Why these belong together

For each record, the page says [what joined it](../import-engine/matching.md#steps) to the others, in a sentence: "both have
the Monzo transaction id …", "the bank says it paid this account, and this account says it was paid the same day", "you said
so". Beside it is "These aren't the same payment".

### What the source looks like

| Source | Opens as |
|---|---|
| CSV, Excel, QIF, OFX | Its rows, at this one, with the columns that were used marked |
| PDF | The page itself, and beside it the text that was read, with the line marked |
| API | The item in the response, with the fields that were used marked, and the request |
| Typed | What was typed, and when |

Where one record takes several rows, all of them are marked.

### The other way round

Every row or item of a source says what became of it:

| | Leads to |
|---|---|
| It became, or supports, a transaction | That transaction, and the other sources that support it |
| It couldn't be read | The message, and the strategy |
| The strategy left it out | The rule that did |
| It isn't counted yet | What is in the way |
| It only says something about an account | That account |

### Accounts, people and assets

The same, for each name, identifier and owner: every source that gives it, and where. An account page can therefore answer
"why did this payment go to this account?" with "because that file calls it JO SAVINGS, and this account has that name".

## History

### Of one thing

A timeline, newest first. Each entry is one [change](../database/history.md#the-model):

| Part | Example |
|---|---|
| When, and on which device | 19 January, 10:42, laptop |
| What caused it | "card.pdf was added", "You changed it", "Wise CSV was read again" |
| What it altered here | Card: 5 January → 2 January. Nothing else is listed |
| Where it leads | The file, and everything else that this change altered |

- **The cause is the title.** "Who did this?" is the question, and "an update" isn't an answer.
- **Only differences are shown,** as before and after. Any entry can be opened to see the whole thing as it was.
- **What the app recalculated with the same result isn't there,** because it isn't stored.
- **An entry that a person made can be undone from here.**
- **It begins with how the thing came to be, and goes on after it ends.** A deleted transaction can still be found through the
  change that removed it.

### Of one change

What did adding this file do? It is the same report as [when it was added](sources.md): transactions made, changed and gone,
new accounts, and what still needs a person. Thousands of them are counted by kind, and each count opens the list.

### Of everything

The list of all changes is a [place](history.md) of its own.

## To fill in

- **Where on a PDF's page a line is.** The [text](../database/content.md#pdf-text) is kept by page and line. Marking the place
  on the page itself needs its position too.
- **How three steps fit on a phone,** and how many are open at once on a large screen.
- **Many records.** An account with two overlapping exports has two records for everything. Those that say the same should be
  one line, with a count.
- **Trades and payslips,** where one transaction has many amounts, each with its own records.
- **What is shown after the app itself improves.** A new version may match better, and alter transactions with no file added
  and no person deciding. The [change](../database/history.md#schema) has no way to say that yet.
