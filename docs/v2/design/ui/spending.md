# Spending

Status: **for review**. Part of the [UI design](README.md).

## What it answers

**What did the money go on?** For a month or a year: what came in, what went out, on what, and how that compares with the
time before. [Accounts](accounts.md) says where the money is, and [Transactions](transactions.md) lists the payments.
Neither says what a month cost, or whether food costs more than it did last year.

| Page | The answer | The details |
|---|---|---|
| [A period](#a-period) | What came in and what went out | Each [category](../database/categories.md), next to the period before, and the months around it |
| [A category](#a-category) | What was spent on it | Its months, its smaller categories, who was paid, and the payments |
| [No category yet](#no-category-yet) | How much isn't explained | Those payments, by who was paid, to be given one many at once |

There are no budgets.

## How it works

- **Moving money isn't spending it.** What counts is what [our own accounts](accounts.md#which-accounts-are-ours) gained or
  lost together. A payment between two of them isn't counted, and neither is paying off a card. A fee on the way is.
- **An exchange isn't spending either.** Buying euros, shares or coins changes what is held. Only its fee was spent.
- **A refund is taken off what was spent,** in the category of its purchase, **in the month it arrived.** A month that is over
  doesn't change later, and agrees with what the accounts did in it. (This is [question
  44](../../decisions.md#undecided).)
- **Each currency has its own totals.** They are side by side and never added up, as the app has [no
  prices](../database/assets.md#what-something-is-worth).
- **What has no category is shown as that,** with how much it is. It is never left out of a total.
- **Every total leads to its transactions,** and those lead [further](evidence.md).

**The [filter by person](README.md#finding-things) says whose accounts are our own.** If only one of two people is chosen, what
they paid the other is spent.

## What it shows

### A period

It opens with the latest month that has a payment, and later with what was looked at last. A period is a month, a year, or
the days between two dates. In a window the period is the list, and what is chosen in it is beside it:

```
┌─ Spending ─────────────────────────────────────┬─ Food ────────────────────────────────────────┐
│ ‹  April 2026  ›       Month · Year · Dates    │ April 2026                      412.60 GBP    │
│ ● GBP   ○ EUR                                  │ 32.40 more than March                         │
│                                                │                                               │
│ Came in      Went out      Left over           │ 500 ┤                                         │
│ 2,492.40     2,000.00      492.40 GBP          │     │          █                    █         │
│                                                │     │ ▄  █  ▆  █  ▇  █  █  ▆  █  ▇  █  ▓      │
│  3k ┤                       █                  │     │ █  █  █  █  █  █  █  █  █  █  █  ▓      │
│     │ ▢█ ▢█ ▢█ ▢█ ▢█ ▢█ ▢█ ▢█ ▢█ ▢█ ▢▇ ▢▓      │     │ █  █  █  █  █  █  █  █  █  █  █  ▓      │
│     │ ▢█ ▢█ ▢█ ▢█ ▢█ ▢█ ▢█ ▢█ ▢█ ▢█ ▢█ ▢▓      │   0 ┼──────────────────────────────────       │
│   0 ┼─────────────────────────────────────     │       M  J  J  A  S  O  N  D  J  F  M  A      │
│      M  J  J  A  S  O  N  D  J  F  M  A        │ Usually 390.00                     As a table │
│ ▢ came in   █ went out             As a table  │ Smaller categories                            │
│                                                │   Groceries   ████████████████   301.40     › │
│ Went out                     than March        │   Eating out  ██████             111.20     › │
│ ▸ Home          ██████████│ 1,150.00  same    ›│                                               │
│ ▌ Food          ███│          412.60  +32.40  ›│ Who was paid      Every payment (19) ›        │
│ ▸ No category   █│            202.10  +107.10 ›│   Tesco          8 payments      231.40     › │
│   Travel        █ │           148.00  −62.00  ›│     after 10.00 refunded                      │
│   Holidays      │█             87.30  +87.30  ›│   Luigi's        2 payments       76.00     › │
│                                                │   Saturday market 4 payments      70.00     › │
│ Came in                      than March        │   Corner Cafe    5 payments       35.20     › │
│ ▸ Pay, Acme Ltd          2,480.00   same     › │                                               │
│     Gross 3,000.00, deductions 520.00          │                                               │
│ ▸ No category               12.40   +0.30    › │                                               │
└────────────────────────────────────────────────┴───────────────────────────────────────────────┘
```

- **The currency is chosen at the top,** and everything under it is of that one. The default currency is first, then those
  with the most payments, and more than three are behind "More". With one currency there is nothing to choose.
- **The categories are a tree,** folded to the top ones. A category's figure includes all that is in it. What was given the
  category itself, and no smaller one, is a line of its own under it: "Food, not said which".
- **The largest comes first.** "No category" takes its place among them by size, and isn't at the end where it is missed.
- **A category without payments in this period or the one before isn't listed.**
- **What changed is said in words or with a sign,** never by colour alone. More spending isn't marked as bad.
- **A period that isn't over is compared with the same days of the one before:** "April so far, 1 to 21 April".
- **A refund is said where it was taken off:** "after 10.00 refunded". If more came back than was spent, the figure is below
  nothing, and says "more came back than was spent".
- **What may be missing is said** under the totals: "Everyday card has nothing after 21 April", or "3 payments of April
  [aren't counted yet](transactions.md)". Each leads there. An account ends early if its payments stop more than a week
  before the latest payment of any account. One that wasn't used for three months before the period isn't named. More than
  two such lines are folded.

On a phone, the pages are one after the other, and the chart is folded:

```
┌─ ‹  Spending ────────────────────┐      ┌─ ‹  Food ────────────────────────┐
│ ‹  April 2026  ›                 │      │ April 2026                       │
│ ● GBP   ○ EUR                    │      │ 412.60 GBP                       │
│                                  │      │ 32.40 more than March            │
│ Came in               2,492.40   │      │                                  │
│ Went out              2,000.00   │      │ ▸ Month by month                 │
│ Left over               492.40   │ ──▶  │                                  │
│                                  │      │ Groceries                301.40 ›│
│ ▸ Month by month                 │      │ ████████████████████             │
│                                  │      │ Eating out               111.20 ›│
│ Home                  1,150.00 › │      │ ███████                          │
│ ████████████████████  same       │      │                                  │
│ Food                    412.60 › │      │ ▸ Who was paid                   │
│ ███████               +32.40     │      │ Every payment (19)             › │
│ No category             202.10 › │      │                                  │
└──────────────────────────────────┘      └──────────────────────────────────┘
```

### Pay

**Pay is most of what comes in, and is said as [Pay](pay.md) says it.** A payment that is a payslip is under "Pay", one line
for each employer, with the gross pay and the deductions. It leads to the payslips of that period.

- **The figure that counts is what reached our accounts.** It is usually the net pay. If a pension is one of them too, it says
  "2,480.00 net pay, and 120.00 into Pension".
- **Tax and what else was taken off isn't spending.** It never reached us. It is on the Pay line, and in Pay.
- **A payslip needs no category,** so it is never in "No category". If a person gave it one, it counts there instead.
- **Pay without a payslip is money that came in,** like any other.

### A category

The drawing above has its parts. Who was paid is the other account of each payment, with what it came to and how many there
were. "Every payment" is the [list of transactions](transactions.md#all-transactions), with the category and the period as
filters. Choosing one who was paid adds that filter. A smaller category has the same page.

- **"Usually"** is the middle one of the months before that are shown, so one large payment doesn't move it.
- **A category can be chosen for a year too,** and then the columns are years.
- **Its payments can be given another category from there,** as [many at once](transactions.md#changing-many-at-once).

### No category yet

**This is used most at first,** when nothing has one. So it asks about who was paid, and not about each payment: one answer for
all 212 payments to a supermarket. It is opened from the "No category" line, for that period, or for all time.

```
┌─ No category ──────────────────────────────────────────────────────────────────────────────────┐
│ ● Went out   ○ Came in                               All time · 1,204 payments · 18,340.25 GBP │
│ 14 have a suggestion, for 402 payments                                  Accept all suggestions │
│                                                                                                │
│ ▾ Tesco              212 payments    6,480.20 GBP    Suggested: Groceries  Accept   Choose ▾   │
│     ☑ 28 April    Weekly shop            50.00                                             ›   │
│     ☑ 21 April    Weekly shop            46.20                                             ›   │
│     ☐ 14 April    Present for Sam        25.00                                             ›   │
│     … 209 more                                                                                 │
│     211 of 212 chosen                                             Give these a category ▾      │
│ ▸ City buses         180 payments      412.00 GBP                                   Choose ▾   │
│ ▸ Corner Cafe         96 payments      288.40 GBP    Suggested: Eating out Accept   Choose ▾   │
│ ▸ Bookshop            74 payments    1,105.66 GBP    Monzo says: Shopping           Choose ▾   │
│ ▸ Unidentified        12 payments      900.00 GBP    Nobody has said where this went       ›   │
│ ▸ 141 more who were paid                                                                       │
└────────────────────────────────────────────────────────────────────────────────────────────────┘
```

- **Who was paid most often comes first,** as each answer then clears the most. It can be sorted by name or, within the
  chosen currency, by amount.
- **A suggestion is what the latest earlier payment to the same account was given.** It isn't stored or counted until it is
  accepted.
- **What a bank calls it is shown beside, as its words:** the [detail](../database/attributes.md) "Bank's category" that
  most of the group has, and of one payment the newest source's. If exactly one category has that name, whatever its capitals
  and with "_" read as a space, it is also offered as a suggestion, "according to Monzo". What an earlier payment was given
  comes first, and then the bank's words are only shown. (This is [question 45](../../decisions.md#undecided).)
- **A group can be unfolded to leave some out,** or to give one payment something else.
- **"Accept all suggestions" shows the list of them first,** each with its count, and any can be taken out.
- **What was answered goes,** and the next one moves up. "Undo" is beside it until the next answer, and in History after that.
- **A category that isn't there yet is typed in the picker,** which offers to make it, and asks what it is part of. It can be
  left at the top. The tree is otherwise arranged in [Set-up](setup.md).
- **A database starts without categories.** (This is [question 46](../../decisions.md#undecided).)
- **A payment to several accounts** is under the one that got the most.
- **Money that came in from an account that was paid before** also offers "Find the purchase", as it may be a
  [refund](transactions.md#the-purchase-of-a-refund). It is beside each such payment of an unfolded group, and beside a
  group of one. A refund of a payment without a category goes when its purchase is answered.
- **Unidentified has no "Choose" for all at once,** as its payments have nothing in common. It leads to them, and to
  [To do](todo.md), where saying where the money went may show that it wasn't spending at all.

Having no category isn't a problem to solve, as not every payment needs one. So it isn't in To do.

### Charts

There are two forms, and both are drawn by the app itself, with no chart library. Each is rectangles, and every one has to be
reachable, named and coloured like the rest of the app.

| Form | Shows | Used for |
|---|---|---|
| **Bars across,** one under the other, each with its name and amount | How large the parts are | Categories of a period, smaller categories. A `│` on the bar marks the period before |
| **Columns,** one for each month or year | How it went over time | A period and a category. A period shows two for each: came in, outlined, and went out, filled |

- **The last twelve months or years that end with the one chosen** are shown. Choosing a column chooses that period. The
  chosen one is marked by its pattern and by its name under the axis, not by colour alone.
- **One chart, one currency.** The scale starts at nothing, and what is below nothing goes down or to the left of it.
- **No pies or stacked columns.** Small slices can't be compared, a refunded category has less than nothing, and each part
  would need a colour of its own.
- **Nothing is only in a picture.** A bar is beside its name and figure. A chart of columns has "As a table", which lists the
  months with their figures and is remembered.
- **Readable in light and dark:** one colour for the bars, from the [look](README.md), at least 3 to 1 against what is behind
  it, and filled and outlined to tell the two apart. Figures and names are in the colour of text.
- **For a screen reader, a chart says what it is and its largest and smallest,** and each column or bar says its month or name
  and amount. The arrow keys go from one to the next, and Enter chooses it. Pointing at one shows the same words.
- **In large type, or in a narrow window,** fewer months are shown rather than smaller ones, and the table is never cut off.

## What can be done

Each save is one [`ImportRequest`](../import-engine/README.md#ways-in). Categories change no match, so they are [saved at
once](transactions.md#saving).

| A person | It becomes | Undone by |
|---|---|---|
| Gives payments a category | `RequestDecision.Categorise`, with a record of each (U7a) | `Withdraw` of each |
| Accepts a suggestion, or all of them | The same, one for each category, in one request | The same |
| Types a category that isn't there | The same, with the new one in it (U25a) | `Withdraw`. The category stays, and is removed in Set-up |
| Says that money that came in is a refund | `RequestDecision.Refund` | `Withdraw` |

Renaming, moving and removing categories is in [Set-up](setup.md). Giving one payment a category is also on [its
page](transactions.md#a-transaction).

## Where it leads

| From here | To |
|---|---|
| A category | [Its page](#a-category), for the same period |
| The category of a transaction | [Its page](#a-category), for the month of the payment |
| "No category" | [No category yet](#no-category-yet), for the same period |
| Pay | [The payslips](pay.md#all-pay) of the period |
| Who was paid, or a column of a category | [Transactions](transactions.md), filtered |
| A payment | [Its page](transactions.md#a-transaction) |
| "Has nothing after", "aren't counted yet" | [The account](accounts.md), or the payments |

It is reached as a place, from the category of a [transaction](transactions.md), and later from the
[dashboard](README.md#still-to-design). Its page of a category is the page of that category, wherever one is named.

## When things aren't normal

| | Is shown |
|---|---|
| Nothing there yet | "Nothing has been added", with "Add a file" |
| No payments in the period | That, with the nearest period that has some |
| Nothing has a category | The totals and the columns as usual, one line "No category", and "Say what these were" |
| Loading | The period and the headings at once, and the figures when they are known |
| Which accounts are ours is wrong, so that moving money looks like spending | Who was paid shows the account. Its [page](accounts.md) is where it is made ours |
| Money sent to an account that isn't named | It counts as spent, under "No category", as Unidentified |
| A currency with no spending | Its chip isn't there |
| Dozens of currencies and coins | Three chips and "More" |
| Deep trees | Each level is unfolded by itself. A phone opens the category instead |
| A removed category | It isn't shown. Its payments are where its removal put them |
| The period starts before the first file of an account | Said, as for what is missing after it |
| The database is locked | Everything can be opened. What can be done is shown, and can't be chosen |

## Queries

| For | There is | How fast |
|---|---|---|
| The totals of a period by category and currency | `SpendingQueries.period`, with refunds taken off and fees of exchanges | 10 seconds |
| The tree | `SpendingQueries.categories` | 1 second |
| What may be missing | `SpendingQueries.gaps` | 10 seconds |
| The default currency | `SetupQueries.defaults` | 1 second |
| Which payments are payslips | `PayQueries.overview` | 3 seconds |
| The payments of a category | `TransactionQueries.page`, with `TransactionFilter` | 1 second a part |
| A payment | `DetailQueries.transaction` | 1 second |
| Saving | `applyRequest` | Seconds for thousands. Nobody waits |

### What has to be added

**The engine, before the page can be built** (U25a):

- **`Categorise` can name a category that isn't there yet,** by its name and the one it is part of. It is made with the same
  save, and the change holds both. Two groups of one request with the same new name make one category. A category that is already
  there under that name, in that place, is the one that is given.
- **Thousands of payments at once stay quick.** `Categorise` keeps an earlier version and writes a decision for each,
  one at a time. Giving 5,000 payments a category takes a few seconds at most, with a test.

**The queries, with the page** (U26), each with a limit in `QuerySpeedTest`:

- **`SpendingQueries.periods`:** several periods read in one pass, for the columns and the period before. `period` is one of
  them. It takes the people to look at, so that `ownAccounts` is theirs. 10 seconds.
- **Pay in `SpendingLine`:** a payslip without a category of its own is under its job, with gross pay and deductions, and
  what went into each of our accounts. The job and figures are those of `PayQueries`.
- **Also asked for:** how much of what went out was refunded (in `SpendingLine`), and `SpendingQueries.gaps`: how many events of the period aren't counted, and the
  accounts of ours whose payments end before it does, or begin after it starts.
- **`SpendingQueries.paid(category, period)`:** each account on the other side, with its number of payments and totals. It
  takes a category with all that is in it. 10 seconds.
- **`SpendingQueries.uncategorised(period)`:** by account on the other side: how many, the totals, a record of each payment,
  the suggestion and what the bank's category says. Linked refunds and payslips aren't among them. The payments of one group
  are read in parts. 10 seconds.
- **`TransactionFilter`'s category** ([U8](transactions.md#what-has-to-be-added)) means the category and all in it.

## What smaller front ends leave out

| | Leaves out |
|---|---|
| **Phone** | Nothing. The columns are folded, and a group of "No category" opens as a page |
| **Browser** | Nothing |
| **Terminal** | Columns: it has the table. Bars are drawn with block characters |
| **Commands** | The whole place, for now. `mm transaction` prints a payment's category |

## Alternatives rejected

**Count a refund in the month of its purchase.** What a holiday cost would be in one place. But a month that was looked at
would change weeks later, and a year's figures after the year has ended.

**Give a shop's later payments the category by themselves.** There would be nothing to do each month. But a supermarket also
sells presents, and a wrong category would be counted without anybody having seen it. "Accept all suggestions" is one step.

**Ask about one payment at a time,** as cards to go through. It is pleasant for twenty, and hopeless for 1,204.

**A chart library.** It would bring more forms than are used here, and its own idea of colour, focus and what a screen reader
hears, on every platform. Two forms of rectangles are less code than fitting one in.

**One total of all currencies, at today's prices.** The app has none.
