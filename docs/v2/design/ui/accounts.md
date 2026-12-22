# Accounts

Status: **for review**. Part of the [UI design](README.md).

## What it answers

**What do I have, and where?** Opened most often, and mostly for one number. Three pages answer it:

| Page | The answer | The details |
|---|---|---|
| **All accounts** | What each holds, in each asset | The accounts that are [ours](#which-accounts-are-ours) |
| **An account of ours** | Its balance, and until when a statement confirms it | Its transactions, with the balance after each |
| **Any other account**, such as a shop or a friend | What was paid there, and what came back | The payments, and how much in each year |

There is one page for an account. Which of the last two it looks like depends only on whether the account is ours.

## What it shows

### All accounts

In a window, the list and the chosen account are side by side:

```
┌─ Accounts ─────────────────────────────────┬─ Everyday account ─────────────────────────────────┐
│ Find an account                            │ 1,240.50 GBP                                       │
│                                            │ After 5 February 2026                              │
│ Together          4,877.75 GBP           › │                                                    │
│ 0.25 BTC, 1.5 ETH and 9 more               │ ✓ Agrees with the statement of 31 January.         │
│                                            │ ▸ Jo · account ends 5678 · fees in Everyday Fees   │
│ Jo                            4,065.50 GBP │                                                    │
│ ○ Cash                           45.00 GBP │ ● Transactions   ○ About                           │
│ ○ Credit card                  −640.00 GBP │                                                    │
│   ! 50.00 out since 3 January              │   2,040.90 ┤              ╭──╮                     │
│ ● Everyday account            1,240.50 GBP │            │ ╭──────╮     │  │                     │
│   ✓ 31 January                             │            │ │      ╰─╮   │  ╰──●                  │
│ ○ Exchange                      320.00 GBP │     190.90 ┤─╯        ╰───╯                        │
│   ! 1 of 12 doesn't agree         0.25 BTC │              Nov    Dec    Jan    Feb              │
│                                    1.5 ETH │                                                    │
│                                 and 9 more │ Find in these   Dates   Asset   Didn't happen      │
│ ○ Holiday fund                3,100.00 GBP │                                                    │
│   No statement yet                         │  5 Feb  Corner shop      −12.30     1,240.50 ›     │
│                                            │  3 Feb  Credit card     −640.00     1,252.80 ›     │
│ Jo and Sam                      812.25 GBP │  1 Feb  Hotel Bristol    −48.10     1,892.80 ›     │
│ ○ Joint account                 812.25 GBP │         fee 0.80                                   │
│   ✓ 31 January                             │ 31 Jan  Holiday fund    −100.00     1,940.90 ›     │
│                                            │       ✓ statement                  1,940.90        │
│ ▸ 3 of ours that are empty and unused      │ 30 Jan  Acme Ltd      +1,850.00     2,040.90 ›     │
│ ▸ Unidentified          15 to explain      │       ▸ Salary, overtime                           │
└────────────────────────────────────────────┴────────────────────────────────────────────────────┘
```

On a phone, one comes after the other:

```
┌─ Accounts ───────────────────────┐      ┌─ ‹  Everyday account ────────────┐
│ Find an account                  │      │ 1,240.50 GBP                     │
│ Together      4,877.75 GBP     › │      │ After 5 February 2026            │
│ 0.25 BTC, 1.5 ETH and 9 more     │      │ ✓ Agrees with 31 January         │
│                                  │      │ ▸ Jo · ends 5678                 │
│ Jo                  4,065.50 GBP │      │                                  │
│ Cash                   45.00 GBP │      │ ● Transactions  ○ About  ▸ Chart │
│ Credit card          −640.00 GBP │      │                                  │
│ ! 50.00 out since 3 January      │      │ 5 February                       │
│ Everyday account    1,240.50 GBP │      │ Corner shop               −12.30 │
│ ✓ 31 January                     │      │                         1,240.50 │
│ Exchange              320.00 GBP │      │ 3 February                       │
│ ! 1 of 12 doesn't    and 11 more │      │ Credit card              −640.00 │
│ Holiday fund        3,100.00 GBP │      │                         1,252.80 │
│ No statement yet                 │      │ 1 February                       │
│                                  │      │ Hotel Bristol             −48.10 │
│ Jo and Sam            812.25 GBP │      │ fee 0.80                1,892.80 │
│ Joint account         812.25 GBP │      │ 31 January                       │
│ ✓ 31 January                     │      │ Holiday fund             −100.00 │
└──────────────────────────────────┘      └──────────────────────────────────┘
```

- **Accounts are grouped by who owns them,** and sorted by name. One that Jo and Sam share is under "Jo and Sam", and nowhere
  else, so every account is listed once. Those that nobody is said to own come last, with "Whose are these?".
- **A group, and "Together", add up each asset by itself.** Together opens as a list of assets, and choosing one leaves the
  accounts that hold it, each with that balance alone. There is no total over several assets, as the app has [no
  prices](../database/assets.md#what-something-is-worth).
- **The [default currency](setup.md) comes first, then other currencies, then the rest by name.** Without prices, nothing says
  which matters most. A row shows three assets, and counts the others.
- **Under the name is its verdict:** `✓` and the date until when it agrees, `!` and what is wrong, or that no statement says.
- **An account that holds nothing and had no payment for a year** is folded at the end of its group: "4 that are empty".
- **Shops and friends aren't in the list.** "Find an account" finds them too, by any name or number they have. They are shown
  under "Others", with what was paid there.
- **What is left out is said:** "3 accounts have no owner", if the [filter by person](README.md#finding-things) hides them.

#### Which accounts are ours

An account is ours if one of these holds:

1. **A statement of its own was added,** or a download that lists its payments.
2. **A person said who owns it.** That is how cash and a house get into the list.
3. **It is owned by a favourite,** or by someone who also owns an account of the first kind.

**A payment that names a friend doesn't make the friend's account ours,** although it says [who owns
it](../database/accounts.md#owners). [Spending](spending.md) uses the same rule: paying a friend isn't moving our own money.
(This is [question Q-U9-1](../../decisions.md#undecided).)

### An account of ours

The drawing above has its parts:

- **The answer** is what it holds now. The date is that of its last payment, so a file that wasn't added yet can be noticed.
- **The verdict** is a line for each thing that is known, the worst first:

| | Says | And offers |
|---|---|---|
| Payments that [aren't counted yet](transactions.md) | "2 payments aren't counted yet, together −97.30 GBP" | The [question](todo.md) |
| A break in the [statement balances](../database/reconciliation.md#checking-balances) | "It agreed until 3 January. By 31 January, 50.00 GBP more has gone out than the payments here say" | "The 4 payments between", and its page in [Checks](checks.md) |
| It [held something before](#what-it-held-before) the first payment | "It held 1,000.00 GBP before 3 January 2024, the first payment here" | "Add it" |
| Nobody is said to own it | "Whose is it? It is left out when you filter by person" | Choosing a person |
| Another account [could be the same](../import-engine/accounts.md#order) | "Savers could be this account too: their payments keep matching" | "Merge", "They are two" |
| All is well | "Agrees with the statement of 31 January" | That statement |
| Nothing says | "No statement says what it holds" | |

- **With several assets, "agrees" counts them:** "11 of 12 agree". The one that doesn't has a line of its own.
- **A break is said as money that is missing or too much,** never as a difference with a sign.

#### Its transactions

- **A row is one amount of one transaction,** with the balance after it. If the transaction has one other side, that is named.
  Otherwise it says "3 accounts".
- **A trade inside the account stays together:** one row, with what was given and what was received under each other. Each has
  the balance of its own asset.
- **A fee is shown under the amount that includes it.** What the amount was [made
  of](../database/transactions.md#leg-or-sub-leg) is there too, folded.
- **What didn't happen is listed and struck through,** and doesn't move the balance. It can be filtered away.
- **The newest statement balance that agrees is a line of its own,** in its place between the payments, and so is one that
  doesn't. The others are only a `✓` beside our balance, as some statements give one with every payment.
- **The filters are those of [Transactions](transactions.md),** without the account. If one asset is chosen, the balances are
  of that asset. If dates are chosen, they are still what the account held on each day, and not the sum of what is listed.
- **Choosing a row opens the transaction** beside this list, which takes the place of the accounts. Going back returns to the
  row. A link that comes from a transaction opens the account with that row in the middle.

#### The chart

**What it held, over time.** A line, with a dot for each statement. A dot is on the line if they agree, and a break is a gap
between the two that can be chosen like the verdict.

- **It is of one asset:** the one chosen in the filter, else the first that is listed. It never draws two on one scale.
- **It covers what the list covers.** Choosing dates in one changes the other. Pointing at a day says the balance, and
  choosing it goes there in the list.
- **It holds a level between payments,** as an account does. It isn't smoothed.
- **On a phone it is folded.** With fewer than two payments there is none.

#### An account with many coins

An exchange account may have had a hundred. What it holds now comes first, and what it no longer holds is only a count:

```
┌─ Exchange ─────────────────────────────────────────────────────────────────────┐
│ 320.00 GBP                                                                     │
│ After 2 February 2026                                                          │
│ ✓ 11 of 12 agree with what Exchange listed on 2 February.                      │
│ ! SOL: 0.4 is here, and Exchange lists none.                      What to do › │
│                                                                                │
│ BTC                                                          0.25          ✓ › │
│ ETH                                                           1.5          ✓ › │
│ SOL                                                           0.4          ! › │
│ ▸ 8 more that it holds                                                         │
│ ▸ 41 that it no longer holds                                                   │
└────────────────────────────────────────────────────────────────────────────────┘
```

An asset opens as the filter would: its balance, its transactions and its chart. Tiny remains are held like anything else. The
app has no price that says they are worthless.

#### What it is worth

**If a source says what it is [worth](../database/reconciliation.md#what-an-account-is-worth),** that is beside what was paid
in, with its date. It is an opinion of one day, so it is never in a total, and has its own dots in the chart:

```
┌─ Pension ──────────────────────────────────────────────────────┐
│ Paid in                 40,000.00 GBP    After 5 January 2026  │
│ Worth                   52,300.00 GBP    on 5 April 2025       │
│ According to pension-2025.pdf ›           ▸ 3 older values     │
└────────────────────────────────────────────────────────────────┘
```

#### What it held before

If an account was opened before its first file begins, its statements are always the same amount away from our balance. That
isn't a mistake, but the answer at the top is then not what the bank says.

- **The balance stays the sum of the payments** that are listed under it. The verdict says what is missing, above everything
  that is fine.
- **"Add it" opens the [form](transactions.md)** with a payment from "Before the first file" to this account, the amount
  filled in, on the day before the first payment. It is a payment that a person typed: it can be corrected, and removed.
- **If an older file arrives later,** the typed payment is too much. The balances then no longer agree from their first day,
  and the verdict offers to remove it.

(This is [question Q-U9-2](../../decisions.md#undecided).)

#### About the account

Everything that isn't money. Each fact [says where it comes from](evidence.md#accounts-people-and-assets), so this is also the
page's Why:

```
┌─ Everyday account ─────────────────────────────────────────────────────────────┐
│ ○ Transactions   ● About                                                       │
│                                                                                │
│ Shown as       Everyday account                   Chosen by you           Edit │
│ ▾ Also called  MR J BLOGGS CURRENT                bank.csv, 11 more   Remove › │
│                JO EVERYDAY                        Added by you          Remove │
│                SAVINGS, in Santander's files      Decided by you        Remove │
│                Any name like  EVERYDAY AC .*      Decided by you        Remove │
│ Numbers        Bank account GB 200000 12345678    bank.csv, 11 more   Remove › │
│                Card ending 0412                   Added by you          Remove │
│ Owner          Jo ›                               bank.pdf            Remove › │
│ Fees go to     Everyday Fees ›                    Made by the app       Change │
│ Location       London                             As everywhere         Change │
│ Merged into it Current account                    You, 1 March            Undo │
│ In Koinly      Santander GBP                      Same name           Checks › │
│                                                                                │
│ + Add a name, a number, an owner or a detail                                   │
│                                                                                │
│ Payments       1,904                              3 Jan 2024 to 5 Feb 2026     │
│ ▸ History                                                                   14 │
└────────────────────────────────────────────────────────────────────────────────┘
```

- **Folded, it is the line under the verdict** that tells the account from others: whose it is, the end of its number, and
  where its fees go.
- **`›` after a file leads to the place in it.** What was typed or decided has none, and says when on being opened.
- **What is wrong is removed here,** whoever said it. A name that a file gives doesn't come back when the file is read again.
- **A pattern shows what it does as it is typed:** the names that the app has met which it fits, and whose they are now.
- **There are two kinds of pattern,** and they are asked for in words:

| "When a statement says …" | Means | In the design |
|---|---|---|
| "… it means this account" | `AMZN MKTP .*` is Amazon | A [pattern for a name](../database/entities.md#names) |
| "… the money goes through this account, to …" | `PAYPAL \*(.+)` is on its way to someone | [Going through](../database/accounts.md#accounts-that-money-passes-through) |

- **For an account that money goes through,** it also says "212 payments of others went through it", which leads to them. They
  aren't in its own list, as they don't change what it holds.
- **An account of a [comparison](checks.md) isn't an account of ours.** It is only named here, if it is compared with this
  one, and leads to Checks.

### A shop, a friend, an employer

What such an account "holds" means nothing. What was paid there does:

```
┌─ Corner shop ──────────────────────────────────────────────────┐
│ Paid there                                        1,204.10 GBP │
│ 96 payments, from 2 March 2023 to 5 February 2026              │
│                                                                │
│ 2026     ██                              84.10   7 payments ›  │
│ 2025     ██████████████                 512.60  41 payments ›  │
│ 2024     ███████████                    401.30  32 payments ›  │
│ 2023     ██████                         206.10  16 payments ›  │
│                                                                │
│ ● Payments   ○ About                                           │
│                                                                │
│ 5 Feb    Everyday account                12.30 ›               │
│ 2 Feb    Joint account                    9.80 ›               │
│ 28 Jan   Everyday account                −4.00   a refund ›    │
└────────────────────────────────────────────────────────────────┘
```

- **"Paid there" is what it received, less what it gave back.** If it gave more than it received, as an employer or a tax
  office does, it says "Paid to you". If both are large, as with a friend, it says both: "You paid 300.00, they paid 120.00".
- **Each currency has its own line and its own bars.** The bars are for each year, and a year opens as its months.
- **There is no balance after each row,** and no verdict on balances. The other verdicts can apply.
- **What didn't happen isn't counted.**
- **"This is mine" makes it one of ours,** by saying who owns it.

### Unidentified

What is still unexplained is on an account called [Unidentified](../database/records.md#2-work-out-the-legs). It is last in the
list, and only if something is on it:

```
┌─ Unidentified ─────────────────────────────────────────────────────────────┐
│ 15 payments to explain                                                     │
│ Money that came, from nobody knows where           640.00 GBP              │
│ Money that went, nobody knows where              2,115.40 GBP              │
│                                                                            │
│ Card ending 7721: whose is it?                    11 payments      To do › │
│ Pay of 28 February, not seen at a bank              1 payment      To do › │
│ Half of an exchange                                 1 payment      To do › │
│ Nothing more is known                              2 payments       show › │
└────────────────────────────────────────────────────────────────────────────┘
```

- **What came and what went are never set off against each other.** 500.00 that came from somewhere and 500.00 that went
  somewhere are two things to explain, not none.
- **It is grouped by what is missing,** and each group leads to its question in [To do](todo.md), which settles many at once.
- **It has a list of transactions like any account.** It has no owner, no number and nothing to edit, and can't be merged.

### Orders

An exchange's [orders](../database/orders.md) are apart from its transactions, as they move nothing. The account has a third
part if there are any:

```
┌─ Exchange ─────────────────────────────────────────────────────────────────────┐
│ ○ Transactions   ● Orders 14   ○ About                   ● All  ○ Open  ○ Done │
│                                                                                │
│ Placed    Order                               Limit  Filled                Now │
│ 5 May     Sell 0.1 BTC for GBP            60,000.00  none               Open › │
│ 3 May     Buy 3 ETH with GBP               2,000.00  all of it        Filled › │
│ 28 April  Buy ETH with 500.00 GBP         any price  none          Cancelled › │
└────────────────────────────────────────────────────────────────────────────────┘
```

An order has a page of its own:

```
┌─ Buy 3 ETH with GBP ───────────────────────────────────────────────────────────┐
│ Order 8841 at Exchange, placed 3 May 2026, 10:15                               │
│                                                                                │
│ Filled, all of it                                       3 ETH for 5,990.00 GBP │
│ 1,996.67 GBP each on average, and the limit was 2,000.00                       │
│                                                                                │
│ Trades that filled it                                                          │
│   3 May, 10:15   1 ETH for 1,990.00 GBP               fee 1.99 GBP           › │
│   5 May, 08:40   2 ETH for 4,000.00 GBP               fee 4.00 GBP           › │
│                                                                                │
│ Good until       Cancelled                                                     │
│                                                                                │
│ According to Exchange                                                          │
│   5 May          Filled                          download of 5 May           › │
│   3 May          Open                            download of 3 May           › │
└────────────────────────────────────────────────────────────────────────────────┘
```

- **What was asked for is its name.** The limit is for one unit. A sale has a lowest price, and a purchase a highest.
- **How much was filled, and at what price, is worked out** from the trades. If the exchange says it too, that is among its
  details.
- **What the exchange said each time is both Why and History,** as [nothing else is known](../database/orders.md#how-it-works)
  about an order. Nobody decides anything about one, so there is nothing to change here.
- **An order that only its trades mention** says "Only its trades are known", with its number and the trades.

### Accounts with the same name

Two people called Jo Bloggs each have an account. Wherever one of them is named, in a list, a row or a picker, **the first of
these that differs is added** in a lighter tone:

1. The end of a number that only one account can have: `Jo Bloggs ··5678`
2. The owner: `Savings, Sam`
3. The institution whose files name it: `Savings, at Santander`
4. The day of its first payment: `Savings, since 3 May 2024`

**All its parts are added if one isn't enough.** The page of each says "There is another Jo Bloggs", which leads to it, and to
[merging](#merging-two-accounts).

## What can be done

Each is part of one [`ImportRequest`](../import-engine/README.md#ways-in). **Everything under About is one form.** Choosing
"Remove", "Change" or "Add" starts it, more can be changed, and it is saved as one change, which is undone as one.

| A person | It becomes | Undone by |
|---|---|---|
| Adds an account, with its owner, numbers and location | `Edit.Create`, with [its facts](#what-has-to-be-added) | `Edit.Delete`, while nothing uses it |
| Renames it | `Edit.Rename`. The old name still finds it | `Edit.Rename` to what it was |
| Adds a name, a number, an owner, or how money goes through it | `Edit.AddFacts`, with `TypedFact.Name`, `AccountId`, `Owner` or `Through` | `Edit.RemoveFact` |
| Removes one | `Edit.RemoveFact`. What a file says is refused | `Edit.AddFacts`, which withdraws the refusal |
| Says "any name like this" | `Edit.Pattern` | `RequestDecision.Withdraw` |
| Says what a name means in one institution's files | `Edit.InstitutionName` | `RequestDecision.Withdraw` |
| Moves a name or a number to another account | `Edit.RemoveFact` here and `Edit.AddFacts` there, in one request | The change is undone as a whole |
| Chooses another fee account, or a location | [Has to be added](#what-has-to-be-added) | Changing it back |
| Adds a detail, such as the branch | Has to be added | Removing it |
| Says what it is worth | `RequestDecision.TypeWorth` | Has to be added |
| Merges two | `Edit.Merge` | `RequestDecision.Withdraw`: "Undo", beside "Merged into it" |
| Says that two aren't one | `Edit.NotSame` | `RequestDecision.Withdraw`, or merging them |
| Deletes it, or all that are unused | `Edit.Delete`, for each | Nothing. It says so, and it can be added again |

- **"This payment was for another account" has two meanings, and both are offered.** If it was this payment only, the account is
  changed in the [form of the transaction](transactions.md). If it is every payment that says so, the name moves to the other
  account: "Always, when it says JO SAVINGS".
- **The preview comes first** whenever transactions, or other accounts, change: "14 payments move here from AMZN MKTP A1 and 6
  others. Those 7 accounts are then gone". Adding an owner or a name that nothing uses is just saved.
- **A number that another account already has** can't be added to a second. The form offers what is probably meant: "Savings has
  this number. Move it here, or merge the two?"
- **A name that another account has can be used.** The form says so, and what will [tell them
  apart](#accounts-with-the-same-name).
- **Only what nothing needs can be deleted.** Otherwise "Delete" isn't there, and "Merge" is. The list gathers those that can
  be, as "3 of ours that are empty and unused". An account that only files name goes by itself, with its last file.

### Merging two accounts

```mermaid
flowchart TD
    A(["Merge … from an account,<br/>or a suggestion"]) --> B["<b>Choose the other one</b><br/>Those that could be the same come first"]
    B --> C{"Did they ever<br/>pay each other?"}
    C -- yes --> D["<b>They can't be merged</b><br/>The payments between them are listed"]
    D -- "one of these is wrong" --> T["That payment"]
    D -- "choose another" --> B
    C -- no --> E["<b>What it will do</b>"]
    E -- "Merge" --> F["<b>The page of the one that stays</b><br/>with “Undo” in About"]
    E -- "They are two" --> G["It isn't suggested again"]
```

```
┌─ Merge two accounts ───────────────────────────────────────────────────────┐
│ Current account                                                 890.00 GBP │
│ Everyday account                                                350.50 GBP │
│                       ▼                                                    │
│ Everyday account                                              1,240.50 GBP │
│                                                                            │
│ Which name is shown?   ● Everyday account   ○ Current account              │
│                                                                            │
│ ▸ Transactions, now all in one list                                  2,216 │
│ ▸ Payments that both had, and that become one                         none │
│ ▸ Numbers, names and owners, of both                                     6 │
│   Location: London. Dublin, of Current account, isn't used.                │
│                                                                            │
│ This can be undone, and then both are as they were.                        │
│                                                           Cancel     Merge │
└────────────────────────────────────────────────────────────────────────────┘
```

- **The direction is chosen by the name that is shown.** Nothing else depends on it, except what an account has only one of:
  its fee account, its location and its details. Those are of the one that stays, or of the other if it has none. The preview
  says what isn't used.
- **The one with a statement of its own is proposed to stay,** else the one with more payments.
- **The balance isn't always the sum of both.** If both had the same payment, it becomes one, and the preview says how many.
- **Future files follow the merge** without being told, as each name and number still leads there.
- **A link to the merged one** opens the one that stays, which says "Current account is part of this".
- **"Undo" shows a preview too:** what each of them will hold again. If one that was merged was the target of an earlier
  merge, the earlier one stays, as [merges follow one another](../database/entities.md#merging).

## Where it leads

| From here | To |
|---|---|
| A row, or a trade of an order | [The transaction](transactions.md), and from there [its reasons](evidence.md#why) |
| The other side of a payment | That account, at the same payment |
| An owner | [The person](setup.md#a-persons-page) |
| An asset | The account with only that asset. Its own page is in [Set-up](setup.md) |
| A fact's source | [The source](evidence.md#what-the-source-looks-like), at the place |
| A verdict | [Checks](checks.md), [To do](todo.md), or the form that settles it |
| "Together" | The accounts that hold an asset |

It is reached from wherever an account is named, from [search](README.md#finding-things), and from an order's trade, which
names its order. It is what the [wizard](setup.md#the-wizard) ends in.

## When things aren't normal

| | Is shown |
|---|---|
| No accounts yet | "Add a file, and its account is here", with "Add a file" and "Add an account" |
| Nothing fits the filter | What the filter is, and "Show all" |
| Still loading | The names first, then the balances, then the verdicts. A number is never shown before it is right |
| A hundred thousand transactions | The newest 100, and more as it is scrolled. The date is shown while scrolling fast, and can be typed |
| All its payments didn't happen | "Nothing counts yet: 3 payments didn't happen", rather than 0.00 |
| It is only named, by a balance or a worth | That figure, "according to" its source, and "No payments" |
| The account is gone | When and why, with its history, and the one it was merged into |
| Something was saved meanwhile | The page is as it is now, and an open preview is worked out again (`RequestStatus.STALE`) |
| The request is refused | The form stays open as it was, with the reason (`ImportReport.problems`) |
| The database is locked | Everything can be opened. What can be done is shown, and can't be chosen |

## Queries

| For | There is | How fast |
|---|---|---|
| All accounts, and their balances | `AccountQueries.snapshot`, and `AccountSnapshot.filter` as the filters change | 10 seconds. The filters don't read again |
| Its transactions, with the balance after each | `TransactionQueries.page`, with `TransactionFilter.account`, and `PageAnchor.At` to open at one | 3 seconds a part |
| Whether it agrees | `CheckQueries.statementBalances`, for all or for one | 10 seconds for all, 3 for one. It comes after the balances |
| What it is worth | `CheckQueries.worth` | 1 second |
| About | `DetailQueries.entity`, which [U6 adds](evidence.md#what-has-to-be-added) | 1 second |
| Could it be another? | `accountSuggestions` in the engine. It matches everything, so it has to be kept, as [the other suggestions](../../plan/README.md#u-pages) are by U13a | 1 second, once kept |
| Orders | `SetupQueries.orders`, of all accounts at once for now | 1 second a part |
| History | `HistoryQueries`, for an entity, which U6 adds | 1 second |
| A preview, or saving | `previewRequest`, `ImportPreview.confirm` | As for [Why](evidence.md#queries) |

### What has to be added

**The engine, before the page can be built** (U9a):

- **An account is created with all that the form has.** `Edit.Create` takes only a kind and a name, and nothing else in the
  request can name what it makes. It takes `facts` too, and an `Owner` can be a new person.
- **What an account has only one of is an edit:** its fee account and its location, set or cleared, and its details
  (`entity_attribute`). `setAccountHolidayCalendar` writes a location outside any request, without history, although it moves
  business days and so what matches. Nothing writes details at all. Each becomes a row of the
  [history](../database/entities.md#history).
- **After a merge, the location and the details of the other one are used where the one that stays has none,** as the [design
  says](../database/entities.md#merging). `calendarForAccount` and `everyAccountLocation` only look at the one that stays.
  E18 does this for fee accounts.
- **A `Through` can be removed.** `removeEntityFact` refuses to, and adding one twice stores it twice.
- **Statement balances and worth by account, not by name.** `checkBalances` and `accountWorth` take a text, so two accounts
  called Savings are checked as one. They take the account's id.
- **A typed worth can be removed.** `SourceChange` finds only files and downloads, by their `SourceKey`.
- **A refused merge says which transactions they met in,** as ids. `MergeOutcome.Refused` has them, and the report only a text.
- **The report says which balances change:** for each account and asset, before and after, and which accounts go. A
  merge, a pattern and an added file all need it.

**The queries, with the page** (U10), each with a limit in `QuerySpeedTest`:

- **`AccountEntry`:** `own` by the [rule above](#which-accounts-are-ours). Now any owner is enough, so a friend who was paid by
  name is ours, and the payment isn't in Spending. `SpendingQueries` shares the function. Also the dates of the first and last
  payment, how many there are, and whether it can be deleted.
- **`AccountName`:** what [tells it apart](#accounts-with-the-same-name), if another has the same name. It is worked out in one
  place, so that rows, pickers and commands say the same.
- **`AssetName`:** its kind and its decimals, for the order of assets and for how an amount is written.
- **`AccountQueries.account`:** one account, with its balances, without reading all the others. 3 seconds.
- **`AccountQueries.periods`:** for one account, and one asset if wanted, by day, month or year: what came in, what went out,
  and how many payments. The chart adds them up, and a shop's page shows them as they are. 3 seconds.
- **`TransactionQueries.page`:** the fee and the parts of each amount, which now only `DetailQueries.transaction` has. For an
  account that money goes through, a filter for the payments that did.
- **`DetailQueries.entity`,** for an account: also its patterns, names at an institution and merges, each with the decision
  that `Withdraw` needs, how money goes through it, its fee account and location, and the accounts of comparisons that are
  linked to it.
- **`OrderQueries`,** in place of `SetupQueries.orders`: the orders of one account, by id, in parts and by state. One order,
  with its records and their places, its attributes, and its trades with their amounts and fees. Orders that only their trades
  mention, which `orderList` leaves out.
- **Unidentified:** what is on it, by what is missing. It is the same query as [To do](todo.md) has.

## What smaller front ends leave out

| | Leaves out |
|---|---|
| **Phone** | Nothing. The chart is folded, and a row takes two lines |
| **Browser** | Nothing |
| **Terminal** | The chart, and a pattern's examples while it is typed. An account has the same three parts, side by side with the list if there is room |
| **Commands** | Everything that is done here. `mm accounts` and `mm balances` list them, and `mm transactions --account` has the balance after each. They say `own` by the same rule |

## Alternatives rejected

**Group the accounts by kind,** such as cards, savings and pensions. It is what banks do. But no source says what kind an
account is, so somebody would have to, for each.

**Group them by bank.** An account can be known from files of several institutions, or from none, as cash is. The institution
is only used to tell two of one name apart.

**A shared account under each of its owners.** Each person's list would be complete. But one account would be there twice, and
the totals of the groups wouldn't add up to "Together". The filter by person gives the complete list.

**All accounts in one list, with ours marked.** There would be nothing to decide about whose is whose. But there are hundreds
of shops for each account of ours.

**Add what it held before to every balance.** The answer would be what the bank says, with nothing to do. But the top number
would no longer be the sum of what is under it, and it couldn't be opened.
