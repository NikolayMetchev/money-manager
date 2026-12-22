# Transactions

Status: **for review**. Part of the [UI design](README.md).

## What it answers

**What happened?** Once for each event, whichever accounts it touched. There are two pages and one form:

| | The answer | The details |
|---|---|---|
| **All transactions** | The payments that fit what was asked for, how many, and what they come to | By date |
| **A transaction** | How much went from where to where | Every amount, what it was made of, its category and attributes, and [why](evidence.md) |
| **The form** | What it should be | The same form for every transaction, to add one or to change one, wherever it is opened |

An account's own list, with the balance after each, is in [Accounts](accounts.md). A row there opens the same page.

## What it shows

### All transactions

In a window, the list and the chosen transaction are side by side:

```
┌─ Transactions ───────────────────────────────────────┬─ Hotel Bristol ───────────────────────────┐
│ Search or filter…                                Add │ 2 May 2026                         Change │
│ [Since 28 April ×]                            Select │                                           │
│ 7 transactions                   Went out  87.30 GBP │ 47.30 GBP                                 │
│                                                      │ from  Everyday card                    ›  │
│ 2 May                                                │ to    Hotel Bristol                    ›  │
│ ▌ Hotel Bristol                           −47.30 GBP │                                           │
│ ▌   Everyday card → Hotel Bristol · Holidays         │ According to Monzo, 8 May 2026.           │
│ 1 May                                                │                                           │
│   To savings                              200.00 GBP │ Category   Holidays                    ▾  │
│     Everyday account → Holiday fund                  │ Refund     None. Find the refund          │
│   Card bill                          Not counted yet │                                           │
│     The bank says 650.00, and the card 640.00        │ ▸ Everyday card          −47.30 GBP       │
│ 30 April                                             │ ▾ Hotel Bristol          +47.30 GBP       │
│   Bought ETH                 100.00 GBP for 0.05 ETH │     Room                  40.00           │
│     Everyday exchange                                │     Breakfast              7.30           │
│   Bus                                  Didn't happen │                                           │
│     Everyday card → Bus · declined                   │ Bank's category   Travel                  │
│ 29 April                                             │                                           │
│   Tesco                                   +10.00 GBP │ Join with another                         │
│     Tesco → Everyday account · refund · Groceries    │ It didn't happen                          │
│ 28 April                                             │                                           │
│   Weekly shop                             −50.00 GBP │ ▸ History                              2  │
│     Everyday account → Tesco · Groceries             │                                           │
└──────────────────────────────────────────────────────┴───────────────────────────────────────────┘
```

- **The amount is what our own accounts gained or lost,** as in [Spending](../database/categories.md#adding-them-up). Moving
  money between two of them has no sign. "Our own" follows the [filter by person](README.md#finding-things).
- **A row names the two ends.** An account that the money only passed through is left out. With more than two ends it says
  "Acme Ltd → 3 accounts".
- **An exchange says what was given for what,** with no sign.
- **What isn't counted is in the list, at its date, and says so.** Without that, a payment whose records disagree would be
  missing here and only be found in [To do](todo.md).
- **The line at the top is about everything that fits,** not only what is on the screen: how many, and what came in and went
  out in each currency, counted as Spending does. It is worked out after the list is shown.
- **Everything else is quiet.** A row doesn't say which bank it is from, or that it was matched.

On a phone, the list and the form each take the whole screen:

```
┌─ Transactions ───────────────────┐      ┌─ ✕  Change this payment ─────────┐
│ Search or filter…                │      │ From                             │
│ [Since 28 April ×]               │      │   Everyday card                ▾ │
│ 7 transactions     Out 87.30 GBP │      │ To                               │
│                                  │      │   Luigi's                      ▾ │
│ 2 May                            │      │ Amount                           │
│ Hotel Bristol         −47.30 GBP │      │   64.00                      GBP │
│   Everyday card · Holidays       │      │   card.pdf says 69.00            │
│ 1 May                            │      │   Put back                       │
│ To savings            200.00 GBP │      │ Date                             │
│   Everyday → Holiday fund        │      │   14 March 2026      time        │
│ Card bill        Not counted yet │      │ Description                      │
│   650.00 or 640.00?              │      │   Dinner with Jo                 │
│ 30 April                         │      │ Category                         │
│ Bought ETH              0.05 ETH │      │   Eating out                   ▾ │
│   for 100.00 GBP · Exchange      │      │ Add: account  fee  parts  detail │
│                                  │      │                                  │
│ Accounts  Transactions       Add │      │ Cancel                      Save │
└──────────────────────────────────┘      └──────────────────────────────────┘
```

#### Filters

Account, person, dates, asset, amount, text, source, [category](../database/categories.md) (or none),
[attribute](../database/attributes.md), and "isn't counted". Each is a chip that can be taken away, and they all have to fit.

- **Text looks in** the description, what every record calls it, the names of the accounts, and the values of attributes.
- **An amount is without a sign,** exact or from and to. It fits if any amount of the transaction does.
- **A filter that finds little may have to look through years.** The list shows what it has found so far, and says how far it
  has looked: "Looked back to March 2023". It goes on while the list is open.

### A transaction

The page is drawn above. It has the [parts of every page](README.md#what-every-page-has), and Why opens [in
place](evidence.md#why).

| It is | The answer is |
|---|---|
| **A payment between two accounts** | From, to, one amount, and the date |
| **More than two** | All that gave, then all that received, each with its amount |
| **An exchange** | "Gave 100.00 GBP for 115.00 EUR", and the price: "1 GBP was 1.15 EUR". A fee is apart, and isn't part of the price |

- **Two accounts can have two dates,** when one bank counted it later. Then each amount shows its own. Otherwise the date is
  said once.
- **The verdict comes first if there is one:** it isn't counted yet, something is missing ("the fee of this withdrawal"), or
  a newer source says something else than what was decided. Each has its button beside it. A transaction with nothing wrong
  has no verdict.
- **What it was made of is under the amount.** What the parts leave over is shown as "not itemised".
- **It leads to what belongs to it:** the purchase it refunds, or its refunds, and the [order](../database/orders.md) that a
  trade filled.

### The form

**It is about what happened, and not about records.** It has the values that are shown now. Under one that a person changed
is what the source says, and "Put back". For two accounts:

```
┌─ Change this payment ──────────────────────────────────────────────────────┐
│ From          Everyday card                                              ▾ │
│ To            Luigi's                                                    ▾ │
│ Amount        64.00  GBP                                                   │
│               card.pdf says 69.00                                 Put back │
│ Date          14 March 2026          Add a time                            │
│ Description   Dinner with Jo                                               │
│               card.pdf says LUIGIS 0412                           Put back │
│ Category      Eating out                                                 ▾ │
│                                                                            │
│ Details                                                                    │
│   Merchant type     Restaurant                                      Remove │
│                                                                            │
│ Add  another account · a fee · what it was made of · a detail              │
│                                                                            │
│ Cancel                                                                Save │
└────────────────────────────────────────────────────────────────────────────┘
```

**One amount and one date for both sides,** as they are one payment. If the two dates differ, there are two. Most payments
need no more than this.

#### More than two accounts

"Another account" and "a fee" turn it into this, and it is shown at once for a transaction that has more:

```
┌─ Change this payment ──────────────────────────────────────────────────────┐
│ Date          14 March 2026          Description   Dinner with Jo          │
│                                                                            │
│ Gave                                                                       │
│   Everyday card           ▾     60.00 GBP    card.pdf                      │
│ Received                                                                   │
│   Luigi's                 ▾     40.00 GBP    you, card.pdf says 60.00      │
│   Bar Roma                ▾     15.00 GBP    added by you         Remove   │
│ Add an account                                                             │
│                                                                            │
│ 5.00 GBP was given, and nobody received it.                                │
│   Give the rest to Luigi's · to Bar Roma · It was a fee · Nobody knows     │
│                                                                            │
│ Cancel                                                                Save │
└────────────────────────────────────────────────────────────────────────────┘
```

- **Each amount has its own field, without a sign.** Where it stands says which way it went.
- **What is missing is said while typing,** with ways to put it right. The form does this sum itself, so it is immediate. It
  can't be saved until every currency adds up.
- **"Nobody knows"** puts the rest on Unidentified, where it waits for another source.
- **A fee goes to the [fee account](../database/accounts.md) of the account that paid it.** Nobody has to pick or make one.

#### An exchange

```
┌─ Add an exchange ──────────────────────────────────────────────────────────┐
│ Account       Everyday exchange       ▾     Date  30 April 2026  09:14     │
│                                                                            │
│ Gave          1        BTC                                                 │
│ Received      15       ETH            1 BTC was 15 ETH                     │
│ Fee           0.02     BNB                                                 │
│                                                                            │
│ Add  another coin · another account · a detail                             │
│                                                                            │
│ Cancel                                                                 Add │
└────────────────────────────────────────────────────────────────────────────┘
```

**The person says that it is an exchange,** by adding one, or with "It is an exchange" on a payment. It isn't guessed from
two currencies: [a forgotten fee would look like one](../database/transactions.md#rules). What is exchanged needn't add up,
and everything else must. The two sides can be on different accounts, like a card in pounds and a shop in dollars.

#### What it was made of

```
┌─ Weekly shop, Tesco ───────────────────────────────────────────────────────┐
│ What was the 50.00 GBP made of?                                            │
│                                                                            │
│   Groceries              32.00                                      Remove │
│   Wine                   20.00                                      Remove │
│   Multibuy saving        −2.00                                      Remove │
│   Add a part                                                               │
│                                                                            │
│ It adds up.                                                                │
└────────────────────────────────────────────────────────────────────────────┘
```

"Fill in the rest" takes what is left. **The parts need not add up,** and then it says "4.00 isn't itemised". They never
change the amount. If a source has itemised it already, what is typed is shown instead, and the source's own stays in Why.

### Joining two

```mermaid
flowchart LR
    A["<b>A transaction</b><br/>Join with another"] --> B["<b>Choose</b><br/>the likely ones first"] --> C["<b>Compare</b><br/>side by side"]
    C -- "they agree" --> D["<b>What it will do</b>"] --> E["Saved"]
    C -- "they don't" --> F["What was the<br/>difference?"] --> D
```

The likely ones are shown first, and why:

```
┌─ Join the card bill with… ─────────────────────────────────────────────────┐
│ Likely                                                                     │
│   2 May   Card, PAYMENT RECEIVED                               +640.00 GBP │
│           3 days earlier, 10.00 less                                       │
│   6 May   Card, PAYMENT RECEIVED                               +650.00 GBP │
│           Already joined with Savings, 6 May                               │
│                                                                            │
│ Not there? Search all transactions…                                        │
└────────────────────────────────────────────────────────────────────────────┘
```

**Likely** is, in this order: what [matching suggests](../import-engine/matching.md#suggestions), the same amount, and nearly
the same amount, each within a month and the nearest first. "Search all" is the ordinary list with its filters, where
choosing a row comes back here. Then they are compared:

```
┌─ Are these one payment? ───────────────────────────────────────────────────────────┐
│                  Santander, May.csv              Card statement, May.pdf           │
│ Date             5 May                           2 May              3 days apart   │
│ Amount           −650.00 GBP                     +640.00 GBP        10.00 apart    │
│ Account          Everyday account                Everyday card                     │
│ Other side       CARD PAYMENT 0412               nothing said                      │
│ Description      CARD PAYMENT 0412               PAYMENT RECEIVED                  │
│                                                                                    │
│ The amounts have to agree. What happened to the 10.00?                             │
│   ○ It was a fee, paid by Everyday account                                         │
│   ○ May.csv is wrong: it was 640.00                                                │
│   ○ May.pdf is wrong: it was 650.00                                                │
│                                                                                    │
│ Cancel                                                                They are one │
└────────────────────────────────────────────────────────────────────────────────────┘
```

- **What agrees is plain, and what differs stands out,** with by how much. Several records of one side are folded, as in
  [Why](evidence.md#many-records).
- **Two currencies** ask: "Was 80.00 GBP changed into 100.00 USD?"
- **Two lines of one statement can be joined,** but it says that the statement lists two.
- **An earlier "Not the same payment" between them is taken back,** and it says so.

[Are these one?](todo.md) in To do is this same comparison. Taking apart is in [Why](evidence.md#what-can-be-done).

### The purchase of a refund

```
┌─ What does this refund? ───────────────────────────────────────────────────┐
│ Tesco                                          29 April         +10.00 GBP │
│                                                                            │
│ Likely                                                                     │
│   2 April    Wine, Tesco                                        −10.00 GBP │
│   28 April   Weekly shop, Tesco                                 −50.00 GBP │
│   21 April   Weekly shop, Tesco                                 −46.20 GBP │
│              5.00 of it was refunded on 23 April                           │
│                                                                            │
│ Search all transactions…                    It isn't a refund              │
└────────────────────────────────────────────────────────────────────────────┘
```

**Likely** is an earlier payment to the same account, in the same currency, of at least that amount after its other refunds.
The nearest is first, and one of exactly that amount before all others. If the money came back from somewhere else, as when a
bank returns a payment, one of exactly that amount from this account is likely too. From a purchase, "Find the refund" is the
same the other way round.

A refund takes the category of its purchase, unless it has its own. Both count, so no balance changes.

### Changing many at once

```
┌─ Transactions ─────────────────────────────────────────────────────────────┐
│ 412 selected, of 1,204 that fit             Select all 1,204          Done │
│                                                                            │
│ Give a category   Suggested: Groceries                           ▾         │
│ Add a detail · Change a detail · They didn't happen                        │
│                                                                            │
│ ☑ 28 April   Weekly shop, Tesco          Groceries              −50.00 GBP │
│ ☑ 21 April   Weekly shop, Tesco          no category            −46.20 GBP │
│ ☐ 20 April   Bus                         no category             −1.75 GBP │
└────────────────────────────────────────────────────────────────────────────┘
```

- **What can be changed is what many can share:** a category, a detail, and that they didn't happen. Amounts, dates and
  accounts belong to one payment.
- **"Select all 1,204"** takes everything that fits the filters, also what was never scrolled to.
- **All of them are one change,** and are undone together.
- **If it was one account that was wrong,** the form of any of them can change it for all, as below.

## What can be done

Each save is one [`ImportRequest`](../import-engine/README.md#ways-in). **New** is what [has to be
added](#what-has-to-be-added).

| A person | It becomes | Undone by |
|---|---|---|
| Adds a payment, an exchange, or one like this | A typed record (**new**) | Removing it |
| Changes one that was typed | The typed record, changed (**new**). It needs no decision | Changing it back |
| Changes the amount | `CorrectAmounts`, with every side in one | `Withdraw` ("Put back") |
| Changes the date or the description | `CorrectDate`, `CorrectDescription` | `Withdraw` |
| Changes an account or a currency | `CorrectAccount`, `CorrectAsset` (**new**) | `Withdraw` |
| Uses what another record says | [`Believe`](evidence.md#what-can-be-done) | `Withdraw` |
| Adds an account or a fee that no source has | A typed record with that amount, and `SameEvent` (**new**, together) | Removing it |
| Says what it was made of | A typed record that only [itemises](../database/records.md#2-work-out-the-legs) (**new**) | Removing it |
| Joins two | `SameEvent` with `same = true`, for one record of each. `Withdraw` for what they were told apart by | `Withdraw` |
| Says what the difference was | With it: a typed fee, that it is an exchange (**new**), or `CorrectAmounts` | `Withdraw`, or removing it |
| Says that it didn't happen, or shouldn't count | `Void`, with the reason | `Withdraw` |
| Says that it did happen, though its source says declined | `Happened` (**new**), or `Believe` if another record says so | `Withdraw` |
| Gives, changes or removes a detail | `SetAttribute`, `RemoveAttribute` (**new**) | `Withdraw` |
| Gives a category, or none | `Categorise` (**new**) | `Withdraw` |
| Says what it refunds, or that it doesn't | `Refund` | `Withdraw` |
| Says what is missing | [`AnswerGap`](todo.md), `NothingMissing` | `Withdraw` |

- **Only what was changed is sent.** Opening the form and saving it does nothing.
- **A changed account asks how far it goes:** "Only this payment", or "All 12 that say JO SAVINGS". All of them is
  `Edit.Merge` of the account that was made for that name, and is previewed.
- **An account that isn't there yet can be typed.** It is made with the same save.
- **If an account's own statement lists the payment,** changing that account asks first whether the whole file was for
  another one, and leads to [the file](sources.md).
- **An amount that a source gives can't be removed,** only changed. One that was typed can.
- **When adding, the form looks for the same payment:** "Santander already lists 50.00 to Tesco on 28 April". If the bank
  reports a typed payment later, the two are [matched](../database/records.md#reading-a-source) like any others.
- **The app suggests a category:** what the last payment to the same account was given. It is shown as a suggestion until it
  is accepted.

### Saving

A changed amount can make other records fit. So the engine has to match everything again to know what a save does, and on a
large ledger that takes [seconds](../import-engine/README.md#full-pass-baseline). Nobody waits for it:

```mermaid
flowchart TD
    S(["Save"]) --> Q{"Can it change<br/>any match?"}
    Q -- "no: category, detail" --> D["<b>Saved at once</b>"]
    Q -- yes --> C["<b>The form closes.</b><br/>The row says 'Saving'"]
    C --> W{"Does it change only<br/>this transaction?"}
    W -- yes --> D2["<b>Saved,</b> with 'Undo'"]
    W -- no --> A["<b>It asks,</b><br/>and shows what else"]
    W -- "it can't be done" --> R["<b>The form opens again,</b><br/>and says why"]
```

- **What the form can check, it checks before it closes:** that everything needed is there, and that it adds up. So opening
  again is rare.
- **The next one can be changed meanwhile.** Saves are done one after another, and each is worked out on top of the one
  before.
- **Until it is saved, the row shows the old values** and "Saving". What isn't true yet is never shown as if it were.
- **Leaving the app while something is being saved, or is waiting for an answer,** asks first.
- **Joining always shows what it will do,** and so does changing an account for all. The comparison says "Working out what
  this changes" until it is known, and can be left.

(Whether the form closes at once is [question 36](../../decisions.md#undecided).)

If more than this transaction changes, it asks:

```
┌─ This changes more than this payment ──────────────────────────────────────┐
│ Card bill, 5 May: 640.00 GBP, as you changed it                            │
│ Payment received, 2 May: 640.00 GBP                                        │
│                                                                            │
│ These will be one payment.                                                 │
│                                                                            │
│ Don't save                                                            Save │
└────────────────────────────────────────────────────────────────────────────┘
```

## Where it leads

| From here | To |
|---|---|
| An account, in a row or on the page | [Its page](accounts.md), at this transaction |
| An amount, the date or the description | [Why](evidence.md#why), in place |
| "Not counted yet" | The page, with the records that disagree open |
| The purchase, a refund, another part of a join | That transaction |
| A trade's order | [The order](accounts.md) |
| A payslip or a P60 | [Its page in Pay](pay.md), which reads better |
| The category | [What was spent on it](spending.md) |

The list is reached with a filter already set from an account, a category, a source, a person and a change. Every mention of
a transaction opens its page.

## When things aren't normal

| | Is shown |
|---|---|
| Nothing there yet | "Nothing has been added", with "Add a file" and "Add a payment" |
| Nothing fits the filters | That, with how many there are without them |
| Loading | The list keeps the room, and fills in parts. What is already there stays |
| A part can't be read | What went wrong, in its place in the list, with "Try again" |
| It isn't counted yet | Why, before anything else, and the amounts that disagree, each with "Use this". It has no transaction, so the page is that of its records |
| It didn't happen | "Didn't happen", with the reason, and the amounts struck through |
| Its account was merged | The account that stayed. The name that the source used is in Why |
| Hundreds of amounts, as when small coins are swept | The largest ten, and "214 more" |
| It changed while the form is open | The form keeps what was typed, says what is different now, and can be saved |
| Something was saved between the preview and the answer (`STALE`) | It is worked out again, and asks again only if the answer would be about something else |
| The database is locked | Everything can be opened. What can be done is shown, and can't be chosen |

## Queries

**The list stays instant on 100,000 transactions,** as it is read in parts of a few hundred rows, along an index. Only the
rows that are on the screen or near it are kept.

| For | There is | How fast |
|---|---|---|
| The list, from the newest or at one transaction | `TransactionQueries.page`, with `PageAnchor` | 1 second |
| Filters: account, dates, asset | `TransactionFilter` | 1 second |
| A transaction, with its records | `DetailQueries.transaction` | 1 second |
| Categories to choose from | `SpendingQueries.categories` | 1 second |
| What matching suggests | `ToDoQueries.possibleMatches`, which matches everything for now (U13a) | |
| Which accounts are our own | What `SpendingQueries.period` uses | With the list |
| A preview, or saving | `previewRequest`, `ImportPreview.confirm`, `applyRequest` | Seconds. Nobody waits |

### What has to be added

**What the form decides** (U7a), in the engine:

- **Decisions that the tables allow, and no request makes:** `CorrectAccount(line, account)`, where the account is an
  `AnswerAccount`, so that a new one can be typed. `CorrectAsset(line, asset)`. `SetAttribute(records, name, value)` and
  `RemoveAttribute(records, name)`. `Categorise(records, category)`, taking the place of `assignCategories`, which is no part
  of a request. `ChooseAccount` is only for comparisons, and becomes part of `CorrectAccount`.
- **`Happened(record)`,** with [`decision_happened`](../database/history.md#schema). If every record says declined, there is
  none to believe.
- **A request is worked out once.** Each decision matches everything again now, so a form with five changes takes five times
  as long, and 200 at once can't be done. That it adds up is checked at the end too, as an account and an amount can depend
  on each other.
- **A request that can't change a match doesn't match.** Categories and attributes don't. Neither does its report.
- **Save, unless it changes more:** one call that is given the transactions that a person knows about. It saves if no other
  is made, changed or gone, and otherwise saves nothing and gives the preview. Previewing and then confirming does the work
  twice.
- **What will be different, in the report.** `ImportReport` has only the ids of transactions, and after a preview is rolled
  back those that it made can't be read. It needs the date, description and amounts of each, before and after.
- **When it doesn't add up, by how much and in which asset,** instead of only "would not add up".
- **Which records of an event that isn't counted belong together.** `record_set_aside` has a reason for each record alone. It
  gets the event's oldest record, by which its page is found.

**What a person types** (U7b), in the engine. The [design](../database/records.md#reading-a-source) has it, and only
`AnswerGap` writes such a record so far:

- **A typed record in a request:** a time, a description, attributes, and lines like `AnswerLine`, which also say if they are
  exchanged, a fee of another line, and what they were made of. All are claims, as a person is no account's statement.
- **Change, remove, restore and erase one,** by a `SourceKey` of its own. `changeFileSource` only finds files and downloads.
  Changing one keeps its ids and decisions, by the [same rules](../import-engine/batch.md#importing-the-same-file-again) as a
  file.
- **Decisions of the same request can be about it,** so that a new payment is saved with its category, and a fee with
  `SameEvent`.
- **[Itemising](../database/records.md#2-work-out-the-legs) never decides an amount.** Otherwise a receipt typed for 50.00 would
  disagree with the bank, once that says 47.30.
- **Joining two that differ:** by a fee, which is typed, or as an exchange, for which both lines have to be marked as
  exchanged. Now both are refused as not adding up, though
  [matching](../import-engine/matching.md#an-amount-that-includes-a-fee) promises them.

**A date and a time for each amount** (U7c). The [design](../database/transactions.md#schema) has them, and the database has
one date for the whole transaction, without a time. So a day's payments are in the order they were added, and an account
isn't in the order of its statement:

- `leg` and `ledger_transaction` get their time, and whether it is only a date. Both lists and the balance after each row are
  in that order. `TransactionPosition` holds it, and `LegLine` has its own.
- `CorrectDate` takes a time as well (`EventTime`). It is about one record, so it changes the dates of the amounts that this
  record knows about, and no others.

**The queries, with the page** (U8), each with a limit in `QuerySpeedTest`:

- **`TransactionFilter`:** person, amount, text, source, category or none, attribute, and "isn't counted". For what has no
  index, a part looks through a limited number of transactions, and `TransactionPage` says how far it got. Each part stays
  within 1 second, whatever is asked for.
- **`TransactionRow`:** its category, whether it is a refund or an exchange, and what our own accounts gained or lost. Events
  that aren't counted, at their date, with a key of their own.
- **`TransactionQueries.totals(filter)`:** how many, and what came in and went out in each asset, with the sum that
  `SpendingQueries` uses. 10 seconds.
- **`TransactionQueries.records(filter)`:** one record of each, for changing all that fit.
- **`DetailQueries.transaction`:** what it refunds and its refunds, its order, its open gaps, which amounts are exchanged,
  and which records were typed. The same for an event that isn't counted. The decisions in force come [with
  U6](evidence.md#what-has-to-be-added).
- **`DetailQueries.likelyMatches` and `likelyPurchases`:** as [described](#joining-two), found by date, asset and amount
  without matching everything. 1 second.
- **Suggestions while typing:** the category last given for an account, and the names and values of attributes in use.

## What smaller front ends leave out

| | Leaves out |
|---|---|
| **Phone** | Nothing. The comparison is one above the other, and only what differs is shown at first |
| **Browser** | Nothing |
| **Terminal** | Adding and changing an exchange or more than two accounts, and choosing many. It has the list, the page, and the form for two accounts |
| **Commands** | Everything that is done here. `mm transactions` lists by account, dates and asset, and `mm transaction` prints one |

## Alternatives rejected

**A form for each kind:** a payment, an exchange, a receipt, a fee. Each would be simpler. But a payment that turns out to
have a fee would have to be begun again in another form, and each would have its own idea of what can be corrected.

**Change values on the page itself, without a form.** It is one step less. But two sides, or an amount and a fee, are only
right together, and each field would be a change of its own.

**Wait in the form until the engine is done.** It is simpler, and any question is asked at once. But someone who corrects
twenty payments would wait twenty times.

**A list with a page number, or with "load more".** Nothing would be read while scrolling. But nobody knows on which page a
payment is, and an account's page has to open in the middle.

**Leave out what isn't counted.** The list would agree with the balances. But that payment is what somebody whose balance is
wrong is looking for.
