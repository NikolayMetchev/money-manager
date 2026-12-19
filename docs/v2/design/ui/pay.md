# Pay

Status: **outline**. Part of the [UI design](README.md).

**What did I earn, what was taken off, and is it right?** Pay has a place of its own, because a payslip is read as a document
and not as a transaction. It is also the model for the [parts](README.md#what-every-page-has) of every other page.

| Page | The answer | The details |
|---|---|---|
| **All payslips and P60s** | For each employment and tax year: is it all there, and does it add up? | What is settled is folded, and what is missing has its place among the rest |
| **A payslip** | Gross, deductions and net | Earnings and deductions, who received each, the totals so far this year, and the payment at the bank |
| **A tax year** | Whether the P60, the payslips and their running totals agree | Each figure, as each document gives it, and the first month where it goes wrong |

## What it rests on

Nothing here is stored for this place. It is a view of transactions, and of
[stated totals](../database/reconciliation.md#stated-figures), found by their [figures](../database/attributes.md#figures).
Every amount leads to its transaction, and every document to its [source](evidence.md).

## What can be done

- **Fill in what is missing,** starting from the payslip before it. It is typed, and says so.
- **Correct what was misread,** next to the PDF. It is a new [reading](../database/content.md#pdf-text) of the same file.
- **Say which payment at the bank was the net pay,** if it wasn't found.

## To fill in

- The pages themselves, starting from those that people already like.
- What it shows for pay in other countries, which have no P60 and other tax years.
- Pensions: what went in from both sides, over the years.
