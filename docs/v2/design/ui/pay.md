# Pay

Status: **for review**. Part of the [UI design](README.md).

## What it answers

**What did I earn, what was taken off, and is it right?** For anybody who is paid by an employer, and mostly on two occasions:
when a payslip arrives, and when a year has ended.

Pay has a place of its own, because a payslip is read as a document and not as a transaction. It is also the model for the
[parts](README.md#what-every-page-has) of every other page.

| Page | The answer | The details |
|---|---|---|
| [All pay](#all-pay) | For each job and year: is it all there, and does it add up? | What is settled is folded, and what is missing has its place among the rest |
| [A payslip](#a-payslip) | Gross, deductions and net | Earnings and deductions, who received each, the totals so far this year, and the payment at the bank |
| [A year](#a-year) | Whether the payslips, their running totals and the P60 agree | Each figure, as each document gives it, and the first month where it goes wrong |
| [A pension](#a-pension) | What was paid in, by whom | Each year, and what it is said to be worth |

**Nothing here is stored for this place.** It is a view of transactions and of
[stated totals](../database/reconciliation.md#stated-figures), found by their [figures](../database/attributes.md#figures).

- **A job is the subject of those figures:** the employer and the employee number, "Acme Ltd, employee 7". A new number at the
  same employer is another job, as its totals start again.
- **A payslip is one transaction.** This is its page as a document. Its [page as a transaction](transactions.md) says "This is
  a payslip", and each leads to the other.
- **It is the pay of whoever owns the account it was paid into.** A payslip that hasn't met its payment belongs to the owner of
  the job's other payslips. The [filter by person](README.md#finding-things) goes by that, and says how many jobs have no
  owner.

## What it shows

### All pay

Jobs, the one paid last first. Under each, its years, and under those its payslips, newest first. In a window the chosen page
is beside the list:

```
┌─ Pay ─────────────────────────────┬─ Payslip ────────────────────────────────────────────────────┐
│ ● To check 2   ○ Everything       │ Acme Ltd                                                     │
│                                   │ Employee 7 · paid 28 February 2026 · month 11                │
│ ▾ Acme Ltd, employee 7        2   │                                                              │
│   ▾ 2025/26, so far           1 › │  Gross              Deductions         Net                   │
│     ▌ 28 Feb    2,480.00  month 11│  3,000.00           520.00             2,480.00 GBP          │
│       30 Jan    Missing   month 10│                                                              │
│     ▸ 9 payslips that agree       │ ✓ It adds up, and Everyday account received it on            │
│   ▾ 2024/25                   1 › │   28 February.                                               │
│       P60       Tax differs       │ ! Month 10 is missing, just before this one.       Fill in   │
│     ▸ 12 payslips that agree      │                                                              │
│                                   │ Where it went                                                │
│ ▸ Birch Ltd, employee 1183    ✓   │  ████████████████████████████████████████▓▓▓▓▒▒░░            │
│                                   │  Net 2,480.00   Tax 260.00   NI 140.00   Pension 120.00      │
│ Pensions                          │                                                              │
│   Harbour Pension        5,660.00 │ Earnings                    Deductions                       │
│   Pension                2,424.00 │  Salary       2,800.00 ›     Income tax  HMRC      260.00  › │
│                                   │  Overtime       200.00 ›     NI          HMRC      140.00  › │
│                                   │                              Pension     Pension   120.00  › │
│                                   │  Gross        3,000.00       Deductions            520.00    │
└───────────────────────────────────┴──────────────────────────────────────────────────────────────┘
```

- **It starts with what is to be checked.** What agrees is one line with a count, which can be opened. "Everything" opens all
  of them. The choice is remembered, as is what was chosen last.
- **What is missing has its place among the rest,** at the day it would have been paid.
- **The number is that of problems,** each counted once, where it is put right:

| Problem | Said as |
|---|---|
| A payslip is missing, by the step from one to the next | "Missing", with its month |
| The employer paid, and there is no payslip for it | "Paid, and no payslip" and the amount. If a payslip is missing for that day, the two are one line |
| The net pay hasn't arrived | "Not at the bank" |
| The bank received something else within a few days | "20.00 more at the bank" |
| The totals so far stop adding up, with no payslip missing | "Totals differ", at the first payslip where they do |
| A total that the job's other payslips give isn't there | "No totals so far" |
| The P60 and the payslips don't agree | "Tax differs", on the year |
| A P60 should be here | "No P60" |
| Two payslips are for one period, with the same net pay | "Twice?" |

**A payslip that doesn't add up isn't in the list.** It [isn't counted](../database/records.md#3-check), so it can't be shown as
pay. The list has a line for it above the jobs, "1 payslip couldn't be used", which leads to
[correcting it](#correcting-what-was-misread).

On a phone the list and the page are one after the other. Tiles become lines, and the totals follow further down:

```
┌─ Pay ────────────────────────────┐      ┌─ ‹  Payslip ─────────────────────┐
│ ● To check 2   ○ Everything      │      │ Acme Ltd                         │
│                                  │      │ Employee 7 · 28 February 2026    │
│ ▾ Acme Ltd, employee 7         2 │      │ Month 11                         │
│   ▾ 2025/26, so far          1 › │      │                                  │
│       28 Feb        2,480.00   › │      │ Net              2,480.00 GBP    │
│       30 Jan        Missing    › │  ──▶ │ Gross            3,000.00        │
│     ▸ 9 payslips that agree      │      │ Deductions         520.00        │
│   ▾ 2024/25                  1 › │      │                                  │
│       P60           Tax differs› │      │ ✓ It adds up, and Everyday       │
│     ▸ 12 payslips that agree     │      │   account received it on         │
│                                  │      │   28 February.                   │
│ ▸ Birch Ltd, employee 1183     ✓ │      │ ! Month 10 is missing.  Fill in  │
│                                  │      │                                  │
│ Pensions                       2 │      │ ▾ Earnings             3,000.00  │
│                                  │      │     Salary             2,800.00 ›│
│                                  │      │     Overtime             200.00 ›│
│                                  │      │ ▸ Deductions             520.00  │
│                                  │      │ ▸ So far this year               │
│                                  │      │ ▸ Why                            │
│                                  │      │ ▸ History                      2 │
└──────────────────────────────────┘      └──────────────────────────────────┘
```

### A payslip

The [parts of every page](README.md#what-every-page-has), in the words of a payslip. After the earnings and deductions comes
what the drawing above had no room for:

```
│ So far this year          Before      + this    = expected     printed            │
│   Gross               25,200.00    3,000.00    28,200.00    31,000.00   2,800.00  │
│   Income tax           1,980.00      260.00     2,240.00     2,460.00     220.00  │
│   National Insurance   1,116.00      140.00     1,256.00     1,380.00     124.00  │
│   Pension              1,008.00      120.00     1,128.00     1,240.00     112.00  │
│   The missing month 10 explains the difference.                          Fill in  │
│                                                                                   │
│ Net pay                                                                           │
│   Into Everyday account, according to Monzo, 28 February            2,480.00    › │
│                                                                                   │
│ ▸ Why        payslip-2026-02.pdf                                                  │
│ ▸ History    2                                                                    │
```

- **A line leads to where it was read.** In a window the PDF opens beside the payslip, with the
  [line marked](evidence.md#what-the-source-looks-like). The account that received it is a link of its own.
- **The bar shows only what adds up.** Without a gross or a net figure there is none, and the page says what is missing.
- **The totals so far are quiet when they agree:** "The totals so far agree", which can be opened.
- **What came back is called a refund,** and is added to the pay. It isn't a negative deduction.
- **Expenses that were paid back with the pay** are among the earnings, marked "not pay". They are left out of the gross pay so
  far, as the employer leaves them out.
- **What the payslip doesn't say isn't invented.** Taxable pay that was worked out from two running totals says so.

What is sacrificed never reaches the person, and what the employer adds isn't part of the gross. Each is shown as what it is:

```
│ Earnings                              │ On top of the pay, from Birch Ltd          │
│   Basic pay               2,700.00  › │   National Insurance  HMRC       250.00  › │
│   Overtime                  400.00  › │   Pension  Harbour Pension        60.00  › │
│   Given up for a pension   −100.00  › │                                            │
│     To Harbour Pension                │   Together                       310.00    │
│   Gross                   3,000.00    │                                            │
```

### A missing payslip

It has a page too, so that a link to it leads somewhere:

```
│ Missing payslip                                                                   │
│ Acme Ltd, employee 7 · month 10 · about 30 January 2026                           │
│                                                                                   │
│ Month 9 and month 11 are here, and this one isn't.                                │
│ Everyday account received 2,344.00 from Acme Ltd on 30 January.                 › │
│                                                                                   │
│   Add the file        Fill it in        There was none                            │
```

A payment that no payslip explains has the same page, with the payment first.

### A year

**The P60, the payslips and their running totals are one page,** because they are three answers to one question: how much was
it? (This is [question Q-U15-1](../../decisions.md#undecided).) The year is chosen in the list, on the line that has its name.

```
┌─ ‹  Acme Ltd, employee 7 ─────────────────────────────────────────────────────────────────────────┐
│ 2024/25                                              6 April 2024 – 5 April 2025 · tax code 1257L │
│                                                                                                   │
│ ! The P60 has 30.00 more income tax than the payslips. Everything else agrees.                    │
│                                                                                                   │
│                          12 payslips    Last payslip             P60                              │
│   Taxable pay              31,104.00       31,104.00       31,104.00   ✓                          │
│   Income tax                2,400.00        2,400.00        2,430.00   P60 has 30.00 more       › │
│   National Insurance        1,392.00        1,392.00        1,392.00   ✓                          │
│   Pension                   1,296.00        1,296.00               –   ✓                          │
│                                                                                                   │
│ ▾ Month by month, as printed                                                                      │
│                                 Gross          Tax           NI      Pension                      │
│   Month 1      30 Apr     ✓  2,700.00   ✓   200.00   ✓   116.00   ✓   108.00                    › │
│   Month 2      30 May     ✓  5,400.00   ✓   400.00   ✓   232.00   ✓   216.00                    › │
│   …                                                                                               │
│                                                                                                   │
│ ▸ Why        p60-2025.pdf, and 12 payslips                                                        │
│ ▸ History    3                                                                                    │
└───────────────────────────────────────────────────────────────────────────────────────────────────┘
```

- **The table is folded if all of it agrees.** Otherwise it is open at the first month that doesn't.
- **A month is marked only where a difference begins or changes.** The months after it say how far off they still are, but
  aren't marked. So one mistake is one mark.
- **A missing payslip is a row of its own,** with "Fill in". What it should be is in it, as the difference between its
  neighbours:

```
│   Month 9      31 Dec     ✓ 25,200.00   ✓ 1,980.00   ✓ 1,116.00   ✓ 1,008.00                    › │
│   Month 10     Missing     + 2,800.00     + 220.00     + 124.00     + 112.00              Fill in │
│   Month 11     28 Feb     ✓ 31,000.00   ✓ 2,460.00   ✓ 1,380.00   ✓ 1,240.00                    › │
```

- **What came before the first payslip that we have is a row too,** "Before month 7", and no mistake.
- **A total that wasn't printed is empty,** and says so.
- **Agreeing allows for rounding:** a penny between a payslip's running total and the payslips, and up to a pound between a P60
  and either of them.
- **A P60 is compared with taxable pay,** and with gross pay only if no payslip says what was taxable.
- **On a phone, the first table has a line for each figure,** with its three amounts under it. The second shows one figure at a
  time, chosen above it.

### A pension

What went in from both sides, over the years, for each account that pay has gone to as a pension:

```
│ Harbour Pension                                                                   │
│ 5,660.00 GBP paid in                                                              │
│ Worth 6,310.00 on 31 January 2026, according to its letter                      › │
│                                                                                   │
│                       You     Before tax     Employer     Otherwise      Together │
│   2025/26, so far       –       1,100.00       660.00             –      1,760.00 │
│   2024/25               –       1,200.00       720.00        500.00      2,420.00 │
│   2023/24          480.00         400.00       600.00             –      1,480.00 │
│                    480.00       2,700.00     1,980.00        500.00      5,660.00 │
```

- **"You" was taken off the net pay, "Before tax" was given up,** and "Employer" came on top. "Otherwise" is what no payslip
  explains, such as a payment from a bank or tax relief that the pension claimed. Only columns with something in them are shown.
- **An amount leads to its payments.** The name leads to the [account](accounts.md), which has everything else.
- **What it is worth is never added to what was paid in,** as [one is an opinion](../database/reconciliation.md#what-an-account-is-worth).

### Pay in other countries

Nothing above depends on the United Kingdom, except its words:

| | Where it comes from | Without it |
|---|---|---|
| **The year** | The strategy says when it begins, as in "6 April" | The calendar year. It is called "2025", or "2025/26" if it spans two |
| **The month or week** | The period that the payslip states, in its own words | The pay day alone |
| **P60** | The attributes name the document. The column has that name | There is no column, and nothing is missing |
| **Income tax, National Insurance** | The figures that the strategy gives, in its words | It is shown, and not checked |
| **The currency** | Each amount has one. Amounts in two are never added up | |

**A P60 is only expected where there were some before:** the job has one for another year, this year has ended, and two months
have gone by since. A job that never had one is complete without.

## What can be done

Each is one [`ImportRequest`](../import-engine/README.md#ways-in), previewed and then saved.

| A person | It becomes | Undone by |
|---|---|---|
| Fills in a payslip or P60 | A record that a person typed, from a source of kind `PERSON`, with the same lines and figures that a file would give | Removing what was typed |
| Changes what was typed | The same, in place of the one before | Undoing the change |
| [Corrects what was misread](#correcting-what-was-misread) | A `FileBatch` with the same bytes, whose page was `TYPED`: a new [reading](../database/content.md#pdf-text) of the file | "Go back to what the PDF says", which reads it without the typed page |
| Says "This is the net pay" of a payment | `RequestDecision.SameEvent` between the payslip's record and the bank's, with `same = true` | `Withdraw` |
| Says that it isn't | The same, with `same = false` | `Withdraw` |
| Says "There was none" of a missing payslip | `RequestDecision.NoPayslip` for that period, as after unpaid leave | `Withdraw` |
| Adds the file of a missing payslip | [Adding](sources.md#adding), like any other file | Removing the file |

### Filling in what is missing

One form for payslips, and a shorter one for P60s. **It starts from the payslip before it that adds up,** with the day and
the period of the one that is missing, as pay is mostly the same from month to month:

```
┌─ Fill in a payslip ───────────────────────────────────────────────────────────────┐
│ Acme Ltd, employee 7                          Started from month 9, 31 December   │
│ Pay day  30 January 2026      Period  month 10                                    │
│                                                                                   │
│ Earnings                                                                          │
│   Salary                                       2,800.00                        ×  │
│   + Add                                                                           │
│ Deductions            To             Counts as                                    │
│   Tax                 HMRC           Income tax                    220.00      ×  │
│   NI                  HMRC           National Insurance            124.00      ×  │
│   Pension             Pension        Pension                       112.00      ×  │
│   + Add                                                                           │
│ ▸ On top of the pay, from Acme Ltd                                                │
│ ▾ So far this year, as printed                                                    │
│   Gross                                      ________      would be 28,000.00     │
│   Income tax                                 ________      would be  2,200.00     │
│                                                                                   │
│ Gross 2,800.00  −  456.00  =  net 2,344.00                                        │
│ ✓ Everyday account received 2,344.00 on 30 January.                               │
│                                                                                   │
│                                                         Cancel      Preview       │
└───────────────────────────────────────────────────────────────────────────────────┘
```

- **The sum is always in view,** with what the bank received on that day and how far off it is.
- **What we only worked out is beside the field, and not in it.** Taking it is a click, for one or for all. Otherwise our own
  sum would come back as something that a payslip said, and agree with itself. A P60 starts in the same way from the sum of
  its payslips, with the tax code of the year before.
- **"Counts as" is known from the job's other payslips.** It is asked only for a line that they don't have.
- **What doesn't add up can't be saved,** and the form says what is missing, in words.
- **Only a net pay is worked out, never typed.** If the paper has another one, a line is missing or wrong.

### Correcting what was misread

The same form, beside the page of the PDF. It starts with what was read, and marks what was changed since:

```
┌─ payslip-2026-02.pdf ── 1 of 1 ─────────────────┬─ Correct this payslip ───────────────────────┐
│                                                 │ Acme Ltd, employee 7                         │
│   ACME LTD               Payslip                │ Pay day  28 February 2026   Period  month 11 │
│   Employee 7             28/02/2026             │                                              │
│                                                 │ Earnings                                     │
│   Salary   2,800.00      Tax        260.00      │   Salary                       2,800.00   ×  │
│ ▌ Overtime   200.00      NI         140.00      │ ▌ Overtime                       200.00   ×  │
│                          Pension    120.00      │     Was 209.00                               │
│                                                 │ Deductions                                   │
│   Gross    3,000.00      Net      2,480.00      │   Tax          HMRC              260.00   ×  │
│                                                 │   …                                          │
│                                                 │ Gross 3,000.00 − 520.00 = net 2,480.00  ✓    │
└─────────────────────────────────────────────────┴──────────────────────────────────────────────┘
```

- **A document that nothing could read opens the same form.** It starts from what can be made out, the kind, the day and the
  job, and the rest from the nearest payslip that adds up. A badly read one is never the start for another.
- **The page stays the one that the PDF has.** Each field that was typed leads to it, unmarked.
- **On a phone** the page is above the form, and can be folded away.
- **It is about the whole page.** If two payslips are on it, both are typed, one after the other.
- **What a person decided about it stays,** as it is still the same payslip. If its day or its job was wrong, it is another one,
  and those decisions [wait for an answer](../database/history.md#when-a-reading-loses-a-target).
- **Only here is it a reading.** On the [transaction's page](transactions.md), changing an amount is a decision like any other.
  For one wrong digit either will do. For a page that was read badly, typing it is less work.

### Which payment was the net pay

Mostly the app finds it. If it didn't, or several fit, the payslip lists the payments of that asset within a few days, those of
the right amount first. One with the right amount can be chosen. **One with another amount can't,** as the payslip would no
longer add up. The page then says by how much they differ, and offers to correct the payslip.

## Where it leads

| From here | To |
|---|---|
| A line of a payslip or a P60 | [Where it was read](evidence.md#what-the-source-looks-like) |
| Who received it, the employer | Their [account](accounts.md) |
| The net pay | The bank's record of it, in Why |
| A month in a table | Its payslip |
| "This is a payslip", on a transaction | Its page here, and back |

It is reached from its place, from any transaction that is a payslip, from the account of an employer or a pension, from
[To do](todo.md), where missing payslips and unexplained pay are questions, and from [Checks](checks.md), which counts the
totals that don't agree.

## When things aren't normal

| | Is shown |
|---|---|
| No pay yet | What it would show, "Add a payslip" and "Fill one in". If there is no strategy for payslips, a way to [get one](setup.md) |
| One payslip only | It, and its totals so far as given. Nothing can be missing yet |
| All is well | "Nothing to check", above the folded jobs |
| Forty years of weekly pay | The years folded, and the payslips of a year only when it is opened |
| The step between payslips changes, as from weekly to monthly | Nothing is missing. A payslip is missing where a step is longer than those around it, and with monthly pay in every month that was skipped |
| A payslip without a period | Its pay day. If it falls where a payslip would be missing, none is |
| A payslip that was typed, and its file was added later | The two are one, by their identifier. If they differ, "The file says something else", with both, and "Remove what you typed" |
| A payslip whose day was misread, so it is there twice | "Twice?" on both. The wrong one is corrected, or a person says that they are two |
| The employer's name was misread | A job with a single payslip. Correcting the name moves it |
| A payslip that is paid in two parts, or into two accounts | The net pay as not arrived, and both payments beside it. They can't be joined yet |
| Only a P60, and no payslips | Its figures, and that there is nothing to check them against |
| A P60 for a year with a missing payslip | How much of the difference the missing one would explain, before the rest |
| A figure that only some payslips have | It is checked for those. The page says for how many |
| The payment was in another currency | Both amounts, and no difference |
| A payslip that didn't happen, or whose file was removed | It isn't here. If that leaves a hole, it is missing |
| The database is locked | Everything can be opened, and nothing filled in |

## Queries

| For | There is | How fast |
|---|---|---|
| All pay | `PayQueries.overview`: each payslip's figures and each stated total | 10 seconds, on the large ledger |
| One figure of one job against its totals | `CheckQueries.totals`, which is `checkTotals` | With the list |
| A payslip's amounts and records | `DetailQueries.transaction` | 1 second |
| Where a line was read | `DetailQueries.evidence` | 1 second |
| What a pension is worth | `CheckQueries.worth`, which is `accountWorth` | 1 second |
| A preview, and saving | `previewRequest`, `ImportPreview.confirm` | [Seconds](../import-engine/README.md#full-pass-baseline) |

### What has to be added

**The engine, before the page can be built** (U15a):

- **A total counts its own payday.** The built-in strategies end a period at the *start* of the pay day, and `checkTotals`
  counts a payslip's lines at the end of it, or at the time the bank gives. So today every payslip that is right fails its own
  totals. A period is whole days, and a payslip's lines count on its own pay day, whenever the bank received the net pay.
- **What came before the first payslip isn't a mistake.** `checkTotals` starts every year from nothing. If the first payslip of
  a year isn't its first period, `TotalCheck` gives the first difference as `before`.
- **A figure that is only printed for the year so far,** such as taxable pay. `checkTotals` then adds up just the first of the
  totals. What a payslip adds is the difference from the one before it, if none is missing between them.
- **What agrees:** a penny between payslips, and one unit of the currency with a document that states a whole year.
- **A difference that a missing payslip explains** is marked with it, and isn't a problem of its own.
- **`checkAllTotals()`,** for every job, figure and asset, reading what they share once, as `checkAllBalances` does. It never
  adds two assets, which `checkTotals` would.
- **The [pay period](../database/attributes.md#pay-periods)** that a record states: its first and last day, and when its year
  began. `ImportRecord` and the strategies' `Then` get a `payPeriod`.
- **`missingPayslips()`,** from those periods, by the rule [above](#when-things-arent-normal), with the day and the period of
  each. **`unexplainedPay()`,** the payments from an employer's account that aren't on a payslip. To do uses both.
- **`RequestDecision.NoPayslip(record, from, through)`,** about the payslip before the hole, with a table of its own.
- **A typed document.** The record that a person types for a [payment](transactions.md) has to be able to hold what a payslip
  does: claims without an own line, parts, figures, stated totals, an identifier, attributes and a pay period. It has to be
  possible to change and remove it.

**The strategies, before the page can be built** (U15b):

- **Figures for every deduction and contribution.** The employee's pension has none, and what was given up for one counts only
  as gross pay. The year so far is read for gross, taxable pay and income tax. It is printed for National Insurance of both
  sides, pensions and loans as well.
- **A pension has the name of its provider,** if the payslip prints it. Now two pensions are both called "Pension", and are
  one account.
- **Expenses that were paid back** don't count as gross pay.
- **The pay period and the year,** from "month 11" or "week 48".
- **A P60's National Insurance earnings,** as attributes. They are shown and not checked.
- **`Typed pay`, a built-in strategy for what a person typed on a page.** The form writes one line for each thing, with its
  kind, account, currency and figure, and this strategy reads it back. The strategies for printed payslips can't: they expect
  the layout of a payroll, and only of a British one. A test writes and reads every kind of line.

**The queries, with the page** (U16), each with a limit in `QuerySpeedTest`:

- **`PayQueries.overview`:** jobs with their years, payslips, documents that state a year, and problems, instead of loose
  figures. For each payslip its record, period, gross, net, the owner of the account that was paid, and whether the bank has
  it. Its limit goes down to 3 seconds, as nobody has more than a few thousand payslips.
- **`PayQueries.payslip(transaction)`:** every line, also those without a figure, with its kind (earning, deduction, on top,
  given up, refund, not pay), its account, and the totals so far. 1 second.
- **`PayQueries.year(job, year)`:** the two tables. 1 second.
- **`PayQueries.pension(account)`,** and the list of pensions. 1 second.
- **`PayQueries.possiblePayments(transaction)`:** the payments that could be the net pay. 1 second.
- **`PayQueries.start(job, day)`:** what the form starts from, and what each total should be. 1 second.

## What smaller front ends leave out

| | Leaves out |
|---|---|
| **Phone** | Nothing. The PDF is above the form instead of beside it |
| **Browser** | Nothing |
| **Terminal** | The picture of the PDF. The form is beside the text that was read. The bar is left out too |
| **Commands** | The whole place, for now. `mm transaction` prints a payslip like any other transaction |

## Alternatives rejected

**Payslips and P60s as two places, or two tabs.** Each is simpler alone. But they have the same jobs and years, and a P60 that
doesn't agree sends people to the payslips at once. One list says what a year still lacks.

**A page for a payslip that is only its transaction.** There would be one page less. But a payslip has a period, totals and a
gross pay, which no other transaction has, and people compare it with the paper.

**Correct a figure by changing it on the payslip itself.** It is quicker for one digit, and the transaction's page can do it.
But a scan that was read badly is wrong in ten places, and each would be a decision that has to find its line again when the
file is read again.

**Let a person edit the text that was read, line by line.** It would work for any document. But people would have to know which
layout the strategy expects, and a line with a missing space would fail without a reason that they can see.

**Expect a P60 for every year.** People in other countries, and those who left a job, would have problems that nobody can solve.
