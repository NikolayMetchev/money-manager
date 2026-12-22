# Checks

Status: **for review**. Part of the [UI design](README.md).

## What it answers

**Does it all agree with what others say?** Nothing here has to be done. It is for being sure, so most visits end at the
first line.

| Page | Compares | The answer |
|---|---|---|
| **Statement balances** | Our balance of each account with the [balances that its statements state](../database/reconciliation.md#checking-balances) | Until when it agrees, and the first place where it doesn't |
| **Comparisons** | Our transactions with those of a [comparison source](../database/reconciliation.md#comparison-sources), such as Koinly | What only they have, and what only we have |
| **Totals** | Payslips with their own running totals, and with P60s | Shown in [Pay](pay.md), and counted here |

## What it shows

**One line for each thing that was compared,** those that don't agree first. The rest is folded into a count. In a window,
what is chosen is beside the list:

```
┌─ Checks ────────────────────────────────┬─ Joint account, GBP ────────────────────────────────┐
│ 3 of 14 don't agree                     │ It agrees with its statements until 31 January.     │
│                                         │ Since 28 February we have 40.00 more than they say. │
│ Statement balances                      │                                                     │
│ ● Joint account, GBP        40.00 off › │ ▾ Between these two                      40.00 more │
│     Agrees until 31 January             │   Statement of 31 January       1,250.00          › │
│   ▸ 8 agree                             │     3 Feb   Grocer      −62.10  1,187.90          › │
│                                         │     14 Feb  Jo         +500.00  1,687.90          › │
│ Comparisons                             │     14 Feb  Cinema      −24.00  1,663.90          › │
│   Koinly                    15 differ › │     27 Feb  Water       −41.30  1,622.60          › │
│   ▸ 1 agrees                            │   Statement of 28 February      1,582.60          › │
│                                         │                                                     │
│ Pay                                     │   What it could be                                  │
│   Acme Ltd, 2025-26        Income tax › │     40.00 to Garden Centre, 20 February, isn't    › │
│   ▸ 2 tax years agree                   │     counted yet. That is exactly the difference.    │
│                                         │                                                     │
│ ▸ 5 accounts have nothing to check      │   Add a payment    Add a file                       │
│                                         │                                                     │
│                                         │ ▸ 24 statement balances agree                       │
└─────────────────────────────────────────┴─────────────────────────────────────────────────────┘
```

- **The number at the top counts things that were compared:** an account in one asset, a comparison, a tax year of one job.
- **What has nothing to check it is counted too,** so that silence isn't taken for agreement. It opens the list of those
  accounts of ours that no statement gives a balance for.
- **Each kind appears as soon as it has been worked out.** Comparing takes the longest, and the others don't wait for it.
- **The [filter by person](README.md#finding-things)** keeps the accounts of that person. A comparison then counts only what
  is on them. Accounts of theirs that aren't linked have no owner, and are always shown.

### Statement balances

The answer is one sentence: "agrees until 31 January". Below it is each break, newest first, and then the number of balances
that agree, which can be opened. An account's page says [the same sentence](accounts.md), and leads here.

**A break is shown between the last balance that was right and the first that wasn't,** with our transactions of those days
and our balance after each. The cause is nearly always among them, or is what isn't there.

| | Said as |
|---|---|
| Our balance is higher | "We have 40.00 more than they say" |
| It is lower | "We have 40.00 less than they say" |
| The difference changed again later | A second break, with its own amount. One mistake is never counted twice |
| There was already a difference at the first balance | "It held 120.00 before 3 January, the first day that we know of". That isn't a break. The way to be rid of it is an older statement |
| We have transactions after the last balance | "12 payments since then can't be checked yet" |

#### From a difference to its cause

**The app looks for one thing that explains the whole amount,** and names it. It is only ever a hint, and leads to the page
where it can be settled:

| It finds | Says | Settled on |
|---|---|---|
| Something on this account that isn't counted yet, for exactly the difference | "40.00 to Garden Centre, 20 February, isn't counted yet" | [Its page](transactions.md), or [To do](todo.md) |
| Exactly that amount of ours in those days | "Without Cinema, 24.00, it would agree". If there are two alike: "Cinema, 24.00, is there twice" | Its page: didn't happen, or the same payment |
| Half of the difference | "It would agree if Refund, 20.00, had gone the other way" | Its page |
| Exactly that amount among what [only a comparison has](#comparisons) | "Koinly has 40.00 on 20 February, and we don't" | Its event there |
| The next balance is right again | "It is right again on 3 March, so something was counted a few days early or late, or this balance was misread" | The payment's date, or the balance |
| Days for which there is no source | "Nothing covers 8 to 12 February" | [What is covered](sources.md) |

- **Several can be shown, in this order.** With none, it says "nothing explains it by itself", and the list is what there is.
- **It never adds up several transactions to reach the amount.** Among fifty payments, some always add up to anything.
- **It never corrects anything by itself.**

### Comparisons

The page with the most rows of all, and nearly all of them agree. So it starts with what doesn't, and everything else is a
number:

```
┌─ Koinly ──────────────────────────────────┬─ Reward, 4 March 2024 ────────────────────────────┐
│ 12 only they have, 3 only we have.        │ Only they have this.                              │
│ From 4 January 2019 to 30 November 2025.  │                                                   │
│                                           │ Ledger Nano                    +0.0020 BTC        │
│ ▾ Whose are these?                      2 │ External, none of ours         −0.0020 BTC        │
│     Old Ledger   214   Ledger Nano? Yes › │ According to Koinly, koinly-2025.csv            › │
│     Cold wallet   37             Choose › │                                                   │
│                                           │ Ours, up to 3 days from it ▾           Only BTC ▾ │
│ ▾ Only they have                       12 │   ☑ 3 March, 22:40  Deposit   +0.0015 BTC       › │
│   ▾ Binance                            11 │   ☑ 5 March, 09:02  Deposit   +0.0005 BTC       › │
│     ▸ August 2023, nothing of ours      9 │   ☐ 6 March, 18:30  Trade     +0.0100 BTC       › │
│     ▸ March 2024                        2 │       Is theirs of 6 March                        │
│   ▾ Ledger Nano                         1 │                                                   │
│     ▾ March 2024                        1 │ 0.0020 of 0.0020 BTC. It adds up.                 │
│       ● 4 March  Reward  +0.0020 BTC    › │                              These are the same   │
│ ▸ Only we have                          3 │                                                   │
│ ▸ Agree                            61,204 │ Count it        Ignore it                         │
│ ▸ Counted from theirs                   4 │                                                   │
│ ▸ Ignored                             310 │                                                   │
│ ▸ In coins that we never had          118 │                                                   │
│ ▸ Not compared                      1,902 │                                                   │
└───────────────────────────────────────────┴───────────────────────────────────────────────────┘
```

On a phone, an event takes the whole screen:

```
┌─ ‹  Koinly ──────────────────────┐       ┌─ ‹  Reward ──────────────────────┐
│ 12 only they have, 3 only we have│       │ Only they have this.             │
│                                  │       │                                  │
│ ▾ Whose are these?             2 │       │ 4 March 2024, 10:15              │
│     Old Ledger             214 › │       │ Ledger Nano          +0.0020 BTC │
│     Cold wallet             37 › │       │ According to Koinly            › │
│                                  │       │                                  │
│ ▾ Only they have              12 │       │ Ours, up to 3 days from it       │
│   ▸ Binance                   11 │       │ ☑ 3 March          +0.0015 BTC › │
│   ▾ Ledger Nano                1 │  ──▶  │ ☑ 5 March          +0.0005 BTC › │
│       4 March 2024               │       │ ☐ 6 March          +0.0100 BTC › │
│       Reward   +0.0020 BTC     › │       │     Is theirs of 6 March         │
│ ▸ Only we have                 3 │       │                                  │
│ ▸ Agree                   61,204 │       │ 0.0020 of 0.0020. It adds up.    │
│ ▸ Counted from theirs          4 │       │ These are the same               │
│ ▸ Ignored                    310 │       │                                  │
│ ▸ In coins we never had      118 │       │ Count it          Ignore it      │
│ ▸ Not compared             1,902 │       │                                  │
└──────────────────────────────────┘       └──────────────────────────────────┘
```

**A row is an event of theirs, not one of its amounts.** A trade with a fee is one row, and is ignored or counted as one.

| Part | Holds |
|---|---|
| **Whose are these?** | Accounts of theirs that nobody has linked, with how many events wait for each, and [which of ours it could be](#whose-account-is-it) |
| **Only they have** | We may lack these. If a part of the event agrees, only the rest is shown, and it says so |
| **Only we have** | They may lack these. There is nothing to do, but a payment that is there twice shows up here |
| **Agree** | [How sure it is](#how-sure-it-is), in three parts |
| **Counted from theirs** | What was counted because we lacked it. It agrees with itself, which proves nothing, so it isn't under "agree" |
| **Ignored** | By a person, or because their program says that it was deleted |
| **In coins that we never had** | Only theirs too, but nearly always worthless coins that were sent to everybody. They would bury the rest |
| **Not compared** | How many, and why: an account that is none of ours or not linked yet, an asset that wasn't recognised, or a move between two accounts that we keep as one |

- **By account of ours, and then by month,** because the usual cause is a file that was never added. A month in which they
  have something and we have nothing at all says so: "nothing of ours".
- **It can be filtered** by account, asset, date and amount, like any list. The numbers follow the filter.
- **It says what was compared:** the days that their files cover, and the newest file. Ours outside those days aren't
  counted as missing there.
- **Older files count only where no newer one does.** That is [worked
  out](../database/reconciliation.md#the-newest-source-wins), and "3 files" leads to them.

#### How sure it is

Everything that was paired counts as agreeing, whether anyone looked at it or not:

```
│ ▾ Agree                                                     61,204  │
│   ▸ To the second                                           58,911  │
│   ▾ Nearly                                                   2,281  │
│     Binance, 3 May 2024, 16:51   −0.1200 ETH                        │
│       Ours  16:40  To Ledger Nano  −0.1195 ETH                   ›  │
│             16:40  Fee             −0.0005 ETH                   ›  │
│       Our 2 amounts add up to it, 11 minutes apart                  │
│                     It's right                        Not the same  │
│   ▸ You said so                                                 12  │
```

| Paired by | Said as |
|---|---|
| The same amount at the same second | Nothing. It is only counted |
| The same amount, at another time | "2 hours apart" |
| Several of ours add up to theirs, or the amounts of one event of theirs to ours | "Our 2 amounts add up to it, 11 minutes apart" |
| Fees of one trade, added up | "Fees of the same trade" |
| Fewer decimal places | "The same to 6 decimal places" |
| A person | "You said that these are the same", with what differs |

**Nobody has to go through those that nearly agree.** A wrong pair changes no balance. A person can say "it's right" to one,
and it stays paired whatever is added later. (This is [question Q-U17-1](../../decisions.md#undecided).)

#### Finding ours

An event that only they have shows what we have on that account around that time. So it can be answered where it is:

- **It starts with three days on either side, and the assets of the event.** Both can be made wider.
- **What is already paired is listed too,** with its partner, as the wrong two may have been paired. Choosing it leaves the
  other one without a partner, and says so. If a person paired it, that has to be undone first.
- **Several can be chosen.** The page adds them up for each asset, and says what is still missing.
- **They needn't add up.** If only a payment out is short, it says "0.0005 is missing, perhaps a fee", and "Add the fee"
  opens the [form](transactions.md) with it filled in: from that account to its fee account, at the same time. Once that is
  saved, it is chosen here with the others.

#### Whose account is it?

**An account of theirs with exactly the name of one of ours is linked without asking.** For the others, one of ours is
suggested if its name is the last part of theirs ("Exchanges / Binance"), or if one name contains the other. The closest is
taken, and none if two are equally close.

- **Each says who linked it:** "by its name", or "by you, 9 January".
- **One of theirs can be several of ours, and several of theirs one of ours.** They are then compared together.
- **The answers are:** the suggested one, another, a new one with that name, or "none of ours". Several can be answered at
  once: "Yes to all 7", "Make an account for each of the 5 others".

These questions aren't in [To do](todo.md). Until they are answered, nothing of ours is wrong.

### The app's own check

The database can also check itself: that every transaction adds up, and that every amount rests on a record. No person can
make that right or wrong, so **it is only seen when it finds something:**

```
│ Something in this database isn't as it should be.                  │
│ 2 transactions don't add up. Your files are all still here.        │
│                                   Show them    Save a report     › │
```

- **It runs in the background** each time a database is opened, and after a copy was fetched from the cloud. A person can
  also run it in [Set-up](setup.md), on the page of the database itself, where it says when it last ran.
- **What it found is at the top of this place,** and nowhere else. Whatever names a transaction leads to it.
- **The report has kinds of problem and numbers of rows,** and no names, amounts or dates. So it can be sent to whoever can
  mend it.
- **It mends nothing,** and stops nobody from working. (This is [question Q-U17-2](../../decisions.md#undecided).)

## What can be done

Each is one [`ImportRequest`](../import-engine/README.md#ways-in):

| A person | It becomes | Undone by |
|---|---|---|
| Says "these are the same", or "it's right" | `RequestDecision.SameEvent` with `same = true`, between their record and one record of each of our transactions that were chosen | `Withdraw` of all of them: "Undo" on the pair |
| Says "not the same" | The same with `same = false`. Both are then looked at again, and may find other partners | `Withdraw`. The event says "you said that it isn't Trade, 6 March", with "Undo" |
| Ignores theirs | `RequestDecision.Void` on their record, with the reason "Ignored" | `Withdraw`. What their own program says was deleted can't be brought back here |
| Counts theirs | `RequestDecision.Adopt`, with a `ChooseAccount` for each amount whose account has no single link | `Withdraw` |
| Says which account it is | `RequestDecision.LinkComparisonAccount` | `Withdraw` of that link |
| Says that it is none of ours | `RequestDecision.NoComparisonAccount`. This also undoes a link by name | `Withdraw`, or linking it |
| Corrects a balance that was misread | `RequestDecision.CorrectAmounts` on its line | `Withdraw` |

- **"Count it" always shows first what it will do,** as it is the only one that changes a balance: "adds 1 transaction,
  +0.0020 BTC on Ledger Nano". Linking an account asks only if something that was counted from it would move. The rest just
  happens, and can be undone.
- **"Count it" isn't offered if a part of the event agrees.** Its records would join ours, where [ours say what
  happened](../database/records.md#own-lines-and-claims), and what is missing would still be missing. "Add the fee" is
  offered instead, or the form.
- **Before counting, it asks where the other side went,** if that account is none of ours. When many are counted, it asks
  once for each such account, and lists those that can't be counted and why.
- **Ignoring and counting can be done to many at once:** those that were ticked, or a whole month, account or part, with
  their number on the button. It is one request, and one undo.
- **A payment that they have and we lack is better added from our own source,** if there is one. "Count it" says so when
  nothing covers that day: "The exchange's own file would be better".

**A break is settled where its cause is,** and not here: there is nothing to press that makes a difference go away.

## Where it leads

| From here | To |
|---|---|
| One of our transactions | Its [page](transactions.md), with the amount on this account [unfolded](evidence.md#where-it-leads) |
| A statement balance, or an event of theirs | Its [source, at the place](evidence.md#what-the-source-looks-like) |
| An account | [Its page](accounts.md). An account of theirs has none |
| A tax year | [Pay](pay.md) |
| "Add a payment" | The [form](transactions.md), with the account, the date and the amount of the difference filled in |
| "Add a file", and the days that nothing covers | [Sources](sources.md) |
| A comparison's files | Sources, showing only these |

It is reached from the places, from the verdict on an account's page, from Pay, and from a row of a comparison's file: "only
they have this". A link to one event opens the parts that it is in, and marks it.

## When things aren't normal

| | Is shown |
|---|---|
| Nothing states a balance, and there is no comparison | What each needs: a strategy that reads balances, or an export of a program such as Koinly |
| Everything agrees | "All 14 agree", and the folded lines. Nothing else |
| Still loading | Each kind when it is ready. Rows have their amounts at once, and their descriptions when they are scrolled to |
| Thousands only they have, as before the first exchange file was added | By month, folded. A whole account that we have nothing on is one line: "Kraken, 4,112, nothing of ours" |
| A break with hundreds of transactions, as between two yearly balances | What it could be, the first and last ten, and the rest when asked for |
| Several balances at one second | [One of them](../database/reconciliation.md#checking-balances), and the others when it is opened |
| A comparison has no linked account | The question whose they are, and nothing else |
| Their newest file was removed | The older ones count again, and the page is worked out again |
| An event was counted, and a newer file doesn't have it | It is no longer counted. The report said so when the file was added, and so does [History](history.md) |
| Something was saved meanwhile | The page is worked out again, and stays at the same row. An open preview has to be confirmed again (`RequestStatus.STALE`) |
| The database is locked | Everything can be opened. What can be done is shown, and can't be chosen |

## Queries

| For | There is | How fast |
|---|---|---|
| Balances of all accounts, or of one | `CheckQueries.statementBalances` | 10 seconds |
| Which comparisons there are | `CheckQueries.comparisons` | 1 second |
| One comparison | `CheckQueries.comparison`. A trial with 60,000 events of theirs and 100,000 transactions of ours took under 2 seconds | 10 seconds |
| One total | `CheckQueries.totals` | 10 seconds for all of them |
| The app's own check | `integrityProblems` and `foreignKeyProblems` in `core/db`. A trial on 100,000 transactions took 1 second | 10 seconds, in the background |

**A comparison is worked out as a whole,** as one pair can depend on any other. The page keeps the result, which is only
numbers, until the database's [mark](../database/history.md#knowing-that-something-changed) changes. Names and descriptions
are read for the rows in view.

### What has to be added

**The engine, before the page can be built** (U17a):

- **One of theirs against several of ours.** Several `SameEvent` decisions on one record of theirs pair only the first of
  ours, and the others are left as "only we have". All of them have to be one pair, whatever they add up to, and whichever
  side has several. The same goes for the decisions of an [older copy](../database/reconciliation.md#the-newest-source-wins).
- **Many decisions are worked out once.** Every decision now matches all records again, so ignoring 300 events matches them
  300 times. A request has to do it once, after its last decision.
- **What only compares matches nothing again.** Ignoring, pairing and linking can't change a transaction, unless the event
  was adopted. Only then is there something to work out.
- **An account that is made by the answer:** `LinkComparisonAccount` and `ChooseAccount` take an `AnswerAccount`, as
  `AnswerGap` does, so that "a new one with that name" is one request.
- **`ComparisonReport` says what it did.** How each pair was found, which [the page](#how-sure-it-is) puts in words. Every
  decision with its id: those of a pair, "not the same", each link, "none of ours", ignored, and adopted. Links that were
  made by name. Who ignored an event, a person or its source. Which pairs are adopted events with themselves. What wasn't
  compared, for each of the reasons. The days that were covered.

**The queries, with the page** (U18), each with a limit in `QuerySpeedTest`:

- **`CheckQueries.statementBalances`:** `AccountKey` and `AssetKey` beside the names. The points only when they are asked
  for, as a file can state a balance in every row. The transactions of a break as rows, in the order in which the check
  counted them, with the balance after each, in parts.
- **`CheckQueries.explain`** for one break: the [six findings](#from-a-difference-to-its-cause), each with what it leads to.
  It asks for the records that aren't counted yet, the comparisons that are linked to the account, and what is covered.
- **The accounts of ours that have no stated balance.**
- **`CheckQueries.comparison`:** `comparedEvents`, which names their events by record and our amounts by leg, for the rows in
  view: date and time, description, account, asset and source. The ledger of `QuerySpeedTest` needs a comparison with 60,000
  events.
- **What of ours is near an event:** those on its linked accounts within some days, with the pair that each is in. It is
  found in the comparison that the page already holds.
- **Which of ours an account of theirs could be,** with the number of its events.
- **`DetailQueries.evidence` for a record,** as an event of theirs has no amount of ours to ask by.
- **`SourceQueries.rows`:** what became of a comparison's row: agrees, only theirs, ignored, counted, or not compared.
- **All totals at once,** for every subject and figure, as `checkAllBalances` does for balances. Pay needs it as well, and is
  built first (U16).
- **The integrity check:** its problems as a kind and what it is about, instead of a sentence. It compares only the shown
  name with the history, and [names, identifiers and owners](../database/entities.md#knowing-that-nothing-is-missed) have to
  be replayed too.
- **`mm checks`,** as below.

## What smaller front ends leave out

| | Leaves out |
|---|---|
| **Phone** | Nothing. The list and what is chosen are one after the other |
| **Browser** | Nothing |
| **Terminal** | Nothing. What is chosen takes the place of the list |
| **Commands** | Everything that is done here. `mm checks` prints the first page. With an account it prints that account's breaks, and with a comparison what only one side has. That something differs isn't an error, so the exit code is 0 |

## Alternatives rejected

**Accept every pair before it counts as agreeing.** It feels thorough. But with tens of thousands of pairs nobody looks at
them: they press "accept all", and thousands of decisions are stored that say nothing.

**Show their events and ours as two long lists, side by side.** It is how a person would do it on paper. With 60,000 rows
that agree, the twelve that don't would have to be found by scrolling.

**A button that accepts a difference.** The list would become clean. But the balance would still be wrong, and the next
mistake would be measured from a wrong start. A difference stays one line until its cause is found.

**A page for the integrity check.** A person can't answer its questions. A row of green ticks about tables would teach them
to ignore this place.
