# Spending

Status: **waiting** for the design of categories. Part of the [UI design](README.md).

**What did the money go on?** [Accounts](accounts.md) says where it is, and [Transactions](transactions.md) lists the
payments. Neither says what a month cost, or whether food costs more than it did last year.

| Page | The answer | The details |
|---|---|---|
| **A period** | What came in, what went out, and on what | Each category, next to the period before |
| **A category** | What was spent on it, over time | Its smaller categories, its shops, and its transactions |

## How it works

- **Moving money isn't spending it.** A payment between two of our own accounts isn't counted, and neither is paying off a
  card.
- **Every total leads to its transactions,** and those lead [further](evidence.md).
- **What has no category is shown as that,** with how much it is. It is never left out of a total.
- **Categories themselves are arranged in [Set-up](setup.md).** Giving one is done wherever the shop, the payment or the item
  is shown.

## What it waits for

- **What a category belongs to.** A shop is enough for most payments. A supermarket sells food and wine, so a payment, or one
  item of a receipt, may need its own. This is [an open question](../database/transactions.md#decisions-needed) of the
  database design.
- **Adding up several currencies,** which needs [prices](../database/assets.md#still-to-design).

## To fill in

- The pages, once the above is settled.
- Pay, which is most of what comes in, and should look the same here as in [its own place](pay.md).
- Budgets, if there are to be any.
