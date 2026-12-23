# Accounts

Status: **outline**. Part of the [UI design](README.md).

**What do I have, and where?** Opened most often, and mostly for one number.

| Page | The answer | The details |
|---|---|---|
| **All accounts** | What each holds, in each asset | Our own accounts first. Shops and other payees are found by searching, not by scrolling |
| **An account** | Its balance, and the last date it was confirmed by a statement | Its transactions, with the balance after each, as a bank statement has them |

## On an account's page

- **The verdict** says whether it agrees with its [statements](checks.md): "agrees with the statement of 31 January", or where
  it first doesn't.
- **A row is one amount of one transaction.** If the transaction has one other side, that is named. Otherwise it says "3
  accounts". A fee is shown beside the amount. What the amount was [made of](../database/transactions.md) is under it,
  folded.
- **What it has besides transactions:** owners, names, identifiers, its fee account and its location. Each
  [says where it comes from](evidence.md#accounts-people-and-assets).
- **If a source says what it is [worth](../database/reconciliation.md#what-an-account-is-worth),** that is shown beside what
  was paid in, with its date.
- **An exchange's [orders](../database/orders.md)** are listed apart from its transactions: what was asked for, what became of
  it, and the trades that filled it.
- **An account with dozens of coins** shows those it holds. The others are a count.

## What can be done

Add one, name it, say whose it is, add an identifier or a pattern, merge it with another, and say that a payment was really
for another account.

**Unidentified is an account like any other,** but its page is about what is still unexplained. It leads to
[To do](todo.md).

There is no total over several assets, as the app has [no prices](../database/assets.md#what-something-is-worth).

## To fill in

- What a list of accounts is grouped by: owner, kind, or bank.
- A chart of the balance.
- The page of a shop, where the balance means little, and what was spent there is the answer.
- Accounts with the same name, and what tells them apart.
