# Set-up

Status: **for review**. Part of the [UI design](README.md).

## What it answers

**How is it all arranged?** It is visited now and then, mostly to add something or to mend what stopped working. It is in
three files:

| File | Its pages |
|---|---|
| This one | The place itself, people, a person, assets, an asset, categories |
| [What comes in](setup-imports.md) | Strategies, the catalogue, sharing them, connections, folders, locations, defaults |
| [The database and the device](setup-database.md) | The database and its copy in the cloud, databases, credentials, the app |

## What it shows

### The place

A list of pages in two halves, what belongs to this database and what belongs to this device. Each row says how many there
are, and if something there needs a person, that instead:

```
┌─ Set-up ─────────────────┬─ Connections ──────────────────────────────────────────────┐
│ This database            │                                                            │
│   People              5  │ ! Exchange            Refused the key on 3 February      › │
│   Assets             14  │   Monzo               Downloaded 5 February              › │
│   Categories         23  │   Wise                Downloaded 5 February              › │
│   Strategies          9  │                                                            │
│ ● Connections     ! 1    │ Add a connection                                           │
│   Folders             2  │                                                            │
│   Locations           3  │                                                            │
│   Defaults  GBP, London  │                                                            │
│   The database   34 MB   │                                                            │
│                          │                                                            │
│ This device              │                                                            │
│   Databases           2  │                                                            │
│   Credentials    Locked  │                                                            │
│   The app                │                                                            │
│                          │                                                            │
│ Run the wizard again     │                                                            │
└──────────────────────────┴────────────────────────────────────────────────────────────┘
```

On a phone the list is a page, and each row opens the next:

```
┌─ Set-up ─────────────────────────┐
│ This database                    │
│ People                        5 ›│
│ Assets                       14 ›│
│ Categories                   23 ›│
│ Strategies                    9 ›│
│ Connections                 ! 1 ›│
│ Folders                       2 ›│
│ Locations                     3 ›│
│ Defaults            GBP, London ›│
│ The database      34 MB, in Drive│
│ This device                      │
│ Databases                     2 ›│
│ Credentials              Locked ›│
│ The app                         ›│
└──────────────────────────────────┘
```

| Row | Says | Instead, when something needs a person |
|---|---|---|
| Strategies | How many can be used | "2 differ from the shared ones", "1 can't be read" |
| Connections | How many | "1 refused", with `!` |
| Folders | How many | "1 is not on this device" |
| The database | Its size, and where its copy is | "Not saved to the cloud", "A newer copy is in the cloud", "The check found a problem" |
| Credentials | Locked or unlocked | "No file yet", if a connection needs one |
| The rest | A count, or the choice | |

**Nobody should have to come here to finish something else.** A file that nothing recognises leads to the strategies, a
login that expired to its connection, and an owner's name to the person.

## What a device remembers

It is kept in the app's settings, outside every database. What names a thing of one database means nothing in another, so it
is kept for that database on this device.

| Kept for | What |
|---|---|
| The device, whichever database is open | The place that was [open last](README.md#what-the-app-opens-with), how the app looks (light, dark, or as the system does), what the device is called, and the value that [tells it from other devices](../database/folders.md#devices) |
| One database on this device | Filters and other choices that name accounts, people, assets or anything else in it |

- **A value that can't be read is forgotten,** and the default is used.
- **What no longer exists is left out** of a remembered choice, without a word.
- **The new app's values are its own,** though the file of settings is the one that version 1 uses.

## The wizard

It leads a new database through some of these pages in order: strategies, defaults, folders, connections and a copy in the
cloud. It has no pages or forms of its own, any step can be skipped, and it can be run again from here. The steps, and
choosing a database before them, are in [the wizard's design](wizard.md#the-wizard).

## A person's page

**What does this person have, and what have we paid each other?** The same page is for oneself and for a friend. It is
reached from People, and from any mention of them.

```
┌─ ‹ People   Sam ───────────────────────────────────────────────────────────────────┐
│ Paid to Sam      340.00 GBP          Since 4 March 2024                            │
│ Received         120.00 GBP          ☆ Make a favourite                            │
│                                                                                    │
│ ▸ Also called "S. Bloggs", "BLOGGS S"                  Add a name                  │
│                                                                                    │
│ Accounts                                                                           │
│   Sam, savings     ends 9012        no statement says what it holds              › │
│   Sam Bloggs       ends 4321        no statement says what it holds              › │
│                                                              Add one of theirs     │
│ Payments between Sam and us                                                        │
│   2026   paid 60.00     received 0.00                                            ▸ │
│   2025   paid 280.00    received 120.00                                          ▾ │
│          14 Dec  Everyday account → Sam Bloggs      Holiday        280.00        › │
│           2 Nov  Sam Bloggs → Everyday account      Tickets       +120.00        › │
│                                                                                    │
│ Show only Sam's in the app        Why        History        Merge with…            │
└────────────────────────────────────────────────────────────────────────────────────┘
```

For oneself the top is what the accounts hold, in each asset, as in [All accounts](accounts.md#all-accounts):

```
┌─ ‹  Jo ──────────────────────────┐
│ 4,065.50 GBP                     │
│ 0.25 BTC, 1.5 ETH and 9 more     │
│ ★ A favourite                    │
│ ▸ Also called "J BLOGGS"         │
│                                  │
│ Accounts                         │
│ Cash                45.00 GBP  › │
│ Credit card       −640.00 GBP  › │
│ Everyday account 1,240.50 GBP  › │
│ ▸ 3 more                         │
│                                  │
│ Show only Jo's in the app        │
└──────────────────────────────────┘
```

| Part | For a person |
|---|---|
| What it is | Their one name, and whether they are a favourite. A favourite is where the [filter by person](README.md#finding-things) starts, and whose accounts are [ours](accounts.md#which-accounts-are-ours) |
| The answer | What their own accounts hold, if any of theirs are ours. Otherwise what was paid to them and received from them |
| The verdict | Only if it is so: "No account is theirs yet" |
| The details | The accounts they own, and the payments between those and ours, by year |
| Why | Which source named them, and said what they own: [why](evidence.md#why) for a person |
| History | Names added and removed, owners added and refused, merges |

- **Their accounts are listed, ours and others.** A shared one names the others, and counts in full for each, as nothing says
  what is whose.
- **Payments are those between an account of theirs that isn't ours and an account that is.** Without an account of theirs, a
  person has none. The page then says "No payments name them".
- **A name that a source used is kept when they are renamed,** and is listed under "Also called", so the next file finds them.

### People

```
┌─ People ──────────────────────────────────────┐
│ Find a person                    Add a person │
│ ★ Jo                  6 accounts            › │
│ ★ Sam                 2 accounts            › │
│   Alex Bloggs         1 account             › │
│   Landlord            1 account             › │
│ Take names to another database   Add names    │
└───────────────────────────────────────────────┘
```

Favourites come first, then the rest by name. **"Take names to another database"** saves a file of the people and the account
numbers ([how](../database/entities.md#taking-names-to-another-database)). Before it is saved, the app says that it has names
and account numbers in it. "Add names" reads such a file, with the [report](sources.md#the-report).

## The strategy editor

One editor, for [files and APIs](../import-engine/strategies.md). It works on a real file, with three things in view: the row,
the rules, and the record that they make of it. Changing a rule shows at once which records become different, over the whole
file. Every part of a record says which rule gave it.

It has a page of its own: [the strategy editor](strategy-editor.md).

## Assets

```
┌─ Assets ────────────────────────────────────────────────────────┐
│ Find an asset, by any name or code         Add    From catalogue│
│ Currencies                                                      │
│   GBP   Pound sterling            we hold 4,877.75            › │
│   EUR   Euro                      we hold 0                   › │
│ Crypto                                                          │
│   BTC   Bitcoin                   we hold 0.25                › │
│   ETH   Ethereum                  we hold 1.5                 › │
│ Other                                                           │
│   Home  Our house                 we hold 1                   › │
└─────────────────────────────────────────────────────────────────┘
```

Only assets that exist in this database are listed, grouped by [kind](../database/assets.md#kinds), the default currency
first. The catalogue makes [no assets](../database/assets.md#the-catalogue), so "From catalogue" only fills in what is known
of those that sources mention.

### An asset's page

**How much of it do we hold, where, and what do the sources call it?**

```
┌─ ‹ Assets   BTC · Bitcoin ─────────────────────────────────────────────────────────┐
│ 0.25 BTC                               There are no prices yet                     │
│                                                                                    │
│ Where                                                                              │
│   Exchange            Jo                              0.25                       › │
│ ▸ 2 accounts that held it and now have none                                        │
│                                                                                    │
│ Also known as                                                                      │
│   XBT            Kraken's code             According to ledgers.csv       Remove   │
│   BTC            Ticker                    According to the catalogue     Remove   │
│                                                              Add a name or code    │
│ Shown as BTC ▾     Kind: Crypto ▾     Decimals: 8 ▾                                │
│                                                                                    │
│ Its transactions        Why        History        Merge with…        Delete        │
└────────────────────────────────────────────────────────────────────────────────────┘
```

```
┌─ ‹  BTC · Bitcoin ───────────────┐
│ 0.25 BTC                         │
│ There are no prices yet          │
│ Exchange               0.25    › │
│ ▸ Also known as XBT, BTC         │
│ ▸ Shown as BTC · Crypto          │
│ Its transactions               › │
└──────────────────────────────────┘
```

| Part | For an asset |
|---|---|
| The answer | What our accounts hold of it, together |
| The verdict | "Nothing says what kind it is", if nothing does. Else nothing |
| The details | The accounts that hold it, and every name and code with the source that uses it |
| What it can't say | What it is [worth](../database/assets.md#what-something-is-worth). There are no prices, and the page says so once |

- **Removing a name or code a source gave is remembered,** so the next import doesn't bring it back.
- **"Shown as", kind and decimals are choices** that start as what the sources say. Decimals only change how amounts are
  written, never what is stored.

## Categories

```
┌─ Categories ───────────────────────────────────────────┐
│ Add a category                                         │
│ ▾ Spending                                             │
│   ▾ Food                                  41 payments  │
│       Groceries                           33 payments  │
│       Coffee                               8 payments  │
│   ▸ Home                                  12 payments  │
│ ▸ Income                                   9 payments  │
└────────────────────────────────────────────────────────┘
```

```
┌─ ‹  Coffee ──────────────────────┐
│ In Spending › Food             › │
│ 8 payments                     › │
│ Rename                           │
│ Move to…                         │
│ Add one inside                   │
│ Remove                           │
└──────────────────────────────────┘
```

It is the [tree](../database/categories.md#changing-the-tree) of categories, with what each and those inside it were given
to. A count leads to those payments, and to [Spending](spending.md) for their sums.

- **A category is moved by dragging it onto another,** or onto the space below to make it top-level. "Move to…" does the same
  without dragging, and offers no place inside itself.
- **Removing one asks first what its payments become:** another category, or none. Those inside it move up to its parent. It
  is one change, so one undo brings all of it back.
- **Two inside the same one can't share a name,** and the app says so as it is typed.

## What can be done

| A person | It becomes | Undone by |
|---|---|---|
| Adds a person, or an asset | `Edit.Create`, with `Edit.AddFacts` | Delete |
| Renames one | `Edit.Rename`. The old name is kept | Renaming back |
| Adds a name, or a code | `Edit.AddFacts` | Removing it |
| Says an account is theirs, or isn't | `Edit.AddFacts` or `Edit.RemoveFact` with `Owner`, on the account | The other |
| Makes a person a favourite, or not | `Edit.Set`, with `Setting.Favourite` | The other |
| Chooses what an asset is shown as, its kind or decimals | `Edit.ShowAs`, and `Edit.AddFacts` with `TypedFact.Kind` or `Decimals` | Choosing back, or Undo in History |
| Merges two people or two assets | `Edit.Merge`, after a preview that names what moves | Undo in [History](history.md): `Withdraw` |
| Says two are two | `Edit.NotSame` | `Withdraw` |
| Deletes one | `Edit.Delete`, only if no source describes it and nothing uses it. Otherwise it can only be merged | Undo in History |
| Adds, renames or moves a category | `Edit.CreateCategory`, `Edit.ChangeCategory` | Undo in History |
| Removes a category | `Edit.RemoveCategory`, with what its payments become. Those inside it move up | Undo in History, which also moves them back |

- **A merge is previewed,** like a merge of [accounts](accounts.md): what the person or asset that goes owns or holds, and
  which payments change. **Two assets that were exchanged for each other can't be merged,** and the app lists those
  transactions.

## Where it leads

| From here | To |
|---|---|
| An account, a balance | The [account](accounts.md), filtered to the asset |
| A payment, a count of payments | The [transaction](transactions.md) |
| What a name or code rests on | [Why](evidence.md#why) |
| A person | Accounts, Transactions, Pay, Spending, Checks and To do, filtered to them |

People, assets and categories are reached from Set-up, from any mention of them, and from [search](README.md#finding-things).

## When things aren't normal

| | Is shown |
|---|---|
| No people yet | "Nothing names an owner yet", and "Add a person" |
| Merged while the page was open | The one that stayed, with "was merged into" |
| Deleted or gone while open | When it went and why, with "Show in History" |
| Saved meanwhile (`RequestStatus.STALE`) | The preview again, saying what differs |
| A request is refused | What was refused and why (`ImportReport.problems`). Nothing changed |
| The database is locked | Everything can be opened. What can be done is shown and can't be chosen |
| Still loading | The page, with the rows that are not yet there as blanks |

## Queries

| For | There is | How fast |
|---|---|---|
| The place, and the rows' counts | `StatusQueries.status`, `SetupQueries.defaults` | 10 seconds |
| People | `SetupQueries.people` | 10 seconds |
| A person | `SetupQueries.people`, `AccountQueries.snapshot` filtered by owner, `DetailQueries.entity` (which [U6 adds](evidence.md#what-has-to-be-added)) | 10 seconds |
| Assets | `SetupQueries.assets`, with the balances of `AccountQueries.snapshot` | 10 seconds |
| An asset | The same, and `DetailQueries.entity` | 10 seconds |
| Categories | `SpendingQueries.categories` | 10 seconds |
| History | `HistoryQueries`, for an entity, which U6 adds | 1 second |

### What has to be added

**There is,** in the engine:

- **A favourite** is set and cleared by `Edit.Set` with `Setting.Favourite`, is in the person's history, and `undoRequest` takes
  it back.
- **An asset's kind and decimals** are typed facts, as a source's are (`TypedFact.Kind`, `TypedFact.Decimals`), and the one
  typed last holds. **Its symbol** is a decision, made by `Edit.ShowAs` from one of its codes.
- **Details of a person and an asset** are written by `Edit.Set`, with `Setting.Detail`, as an account's are.
- **A category is removed with those inside it moved up, as one change** (`Edit.RemoveCategory`), and `undoRequest` brings it
  back and moves them into it again. It is refused if one of them would meet a category of the same name, the removed one's
  included.

**The queries, with the page** (U22), each with a limit in `QuerySpeedTest`:

- **`SetupQueries.people`:** only those not merged, with the number of their accounts.
- **`SetupQueries.person`:** the names with where each came from, accounts with their balances, and the payments between
  theirs and ours by year, as `AccountQueries.periods` ([U10](accounts.md#queries)) does for one account.
- **`SetupQueries.assets`:** only those not merged, and what our accounts hold of each. `SetupQueries.asset`: the accounts
  holding it, and each name and code with its source.
- **`SetupQueries.categories`:** the tree with the number of payments of each, counting those inside.

## What smaller front ends leave out

| | Leaves out |
|---|---|
| **Phone** | Dragging categories: "Move to…" does it |
| **Browser** | Nothing on these pages |
| **Terminal** | Dragging. Categories are a list that is moved with keys |
| **Commands** | Arranging. They list and ask ([commands](../../cli.md#commands)) |

## Alternatives rejected

**A place each for people, assets and categories.** They are looked at seldom, and are reached from where they are
mentioned. A place costs a tab for all the other times.

**First, middle and last name.** A name is one name. A file says it one way or another, and splitting it guesses.
