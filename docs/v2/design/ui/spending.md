# Spending

Status: **outline**. Part of the [UI design](README.md).

**What did the money go on?** [Accounts](accounts.md) says where it is, and [Transactions](transactions.md) lists the
payments. Neither says what a month cost, or whether food costs more than it did last year.

| Page | The answer | The details |
|---|---|---|
| **A period** | What came in, what went out, and on what | Each [category](../database/categories.md), next to the period before |
| **A category** | What was spent on it, over time | Its smaller categories, and its transactions, by shop if wanted |
| **No category yet** | How much isn't explained | Those payments, to be given one, many at once |

## How it works

- **Moving money isn't spending it.** A payment between two of our own accounts isn't counted, and neither is paying off a
  card.
- **A refund is taken off what was spent,** in the category of its purchase.
- **Each currency has its own totals.** They are side by side and never added up, as the app has [no
  prices](../database/assets.md#what-something-is-worth).
- **Every total leads to its transactions,** and those lead [further](evidence.md).
- **What has no category is shown as that,** with how much it is. It is never left out of a total.
- **Categories themselves are arranged in [Set-up](setup.md).** Giving one is done wherever a payment is shown.

## What can be done

- **Give a payment a category,** or many payments at once. It is a decision, like a corrected amount.
- **Accept what the app suggests,** which is what the last payment to that shop was given.

## To fill in

- The pages. The one for payments without a category will be used most at first, when nothing has one.
- Whether a refund counts in the month it arrived, or in that of its purchase.
- Pay, which is most of what comes in, and should look the same here as in [its own place](pay.md).

There are no budgets.
