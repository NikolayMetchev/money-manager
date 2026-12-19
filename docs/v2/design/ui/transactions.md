# Transactions

Status: **outline**. Part of the [UI design](README.md).

**What happened?** Once for each event, whichever accounts it touched.

| Page | The answer | The details |
|---|---|---|
| **All transactions** | The payments that fit what was asked for | By date, with filters for account, person, asset, amount, text, source, [category](../database/categories.md) and [attribute](../database/attributes.md) |
| **A transaction** | How much went from where to where | Every amount, what it was made of, its attributes, and [why](evidence.md) |

## On a transaction's page

- **A payment between two accounts looks like one:** from, to, amount, date. Most are, and need no more.
- **More than two show all of them,** those that gave and those that received. A trade shows what was given for what, and the
  price.
- **If it isn't counted yet,** that is the first thing it says, with the amounts that don't agree.
- **A date can differ between accounts,** when one bank counted it later. Each amount then has its own.

## What can be done

| A person wants to | It becomes |
|---|---|
| Add a payment, or a trade | A typed source |
| Correct a date, amount, description or account | A [decision](../database/history.md#correcting-a-value) with the right value. The source's own stays visible |
| Use another record's value | A decision to believe that one |
| Say what it was made of, as on a receipt | A typed record that itemises it |
| Join it with another, or take apart what was joined | A decision that they are, or aren't, one event |
| Say that it didn't happen | A decision |
| Change an attribute | A decision |
| Say what it was for | A [category](../database/categories.md), which is a decision |
| Say that it [refunds](../database/transactions.md#refunds) a purchase, or doesn't | A decision |

**A payment between two accounts has one amount to correct,** for both. With more accounts each has its own, and the form says
what is still missing until they add up.

There is one form for all of them, for transactions from any source. What was typed by hand is edited itself, and needs no
decision.

## To fill in

- The form, for two accounts and for more.
- How two records that a person wants to join are found and compared.
- How the purchase that a refund is for is found.
- Changing many at once.
