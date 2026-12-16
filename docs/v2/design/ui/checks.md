# Checks

Status: **outline**. Part of the [UI design](README.md).

**Does it all agree with what others say?** Nothing here has to be done. It is for being sure.

| Page | Compares | The answer |
|---|---|---|
| **Statement balances** | Our balance of each account with the [balances that its statements state](../database/reconciliation.md#checking-balances) | Until when it agrees, and the first place where it doesn't |
| **Comparisons** | Our transactions with those of a [comparison source](../database/reconciliation.md#comparison-sources), such as Koinly | What only they have, and what only we have |
| **Totals** | Payslips with their own running totals, and with P60s | Shown in [Pay](pay.md), and counted here |

## How it works

- **It starts with one line for each thing that was compared:** agrees, or how many differences.
- **What agrees is folded.**
- **A difference is shown between the last moment that was right and the first that wasn't,** with the transactions of those
  days. The cause is nearly always among them.
- **An account's page says the same about itself,** and leads here.

## What can be done

- Say that two of them correspond, or don't.
- Ignore one of theirs, such as a worthless coin that was sent to everybody.
- Count one of theirs, because we lack it.
- Say which of our accounts is theirs, or that none is.

## To fill in

- The page that compares us with another program. It has the most rows of all, and nearly all of them agree.
- How a person gets from a difference to its cause.
- The app's own [integrity check](../database/entities.md#knowing-that-nothing-is-missed), and whether a person ever sees it.
