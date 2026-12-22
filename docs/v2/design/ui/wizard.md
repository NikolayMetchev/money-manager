# The wizard, the overview and locking

Status: **for review**. Part of the [UI design](README.md).

Three things that belong to no single place: how a database begins, what the app shows when there is nowhere to return to, and
what happens when the database has a [copy in the cloud](../database/history.md#the-copy-in-the-cloud).

## What it answers

| | Asks | Who asks |
|---|---|---|
| **The wizard** | What does the app need before it is useful? | Someone with a new database |
| **The overview** | How do things stand, and is anything waiting? | Someone who has just opened the app |
| **Locking and closing** | Why can't I change anything, and is my work safe? | Someone who uses more than one device |

## What it shows

### Choosing a database

This comes before there is a database, and so before anything else.

```
┌─ Money Manager ──────────────────────────────────────────────────────────┐
│                                                                          │
│   Start a new database                                                   │
│     [ Start ]      Kept in your documents for the app.  Somewhere else … │
│                                                                          │
│   Use one that you have                                                  │
│     [ Open from the cloud … ]     One that another device uploaded       │
│     [ Open a file … ]             One that is on this device             │
│                                                                          │
└──────────────────────────────────────────────────────────────────────────┘
```

- **Starting asks nothing.** There is one obvious place for a first database, and a file dialog is a poor first thing to meet.
- **From the cloud:** sign in, choose the database by name, and give its password. It is downloaded and opened. If two devices
  uploaded it without seeing each other, [one is chosen](#two-copies-that-differ).
- **The sign-in is kept in the [credentials file](setup.md),** so on a new device a password for that file is asked first.
- **A database that was opened or downloaded is already set up,** so the wizard doesn't run.
- **If the database opened last is gone,** the screen says which, above the same choices.
- **The same choices are on [Set-up](setup.md)'s page of databases.**

### The wizard

In a window:

```
┌─ Set up Money Manager ─────────────────────────────────────────────── Skip setup ┐
│ ✓ Database   ● Strategies   ○ Defaults   ○ Folders   ○ Copy in the cloud         │
│                                                                                  │
│ Strategies                                                                       │
│ A strategy says how to read the files of one bank, card or exchange.             │
│                                                                                  │
│ Already use the app on another device?                                           │
│   [ Bring my strategies from Google Drive ]                                      │
│                                                                                  │
│ Published                                          Find …            Add all     │
│   Currencies and coins                                                Added      │
│   Holidays in England and Wales                                        Add       │
│   Monzo                                                               Added      │
│   American Express (PDF)                                               Add       │
│                                                                                  │
│ Back                                                              Skip   [ Next ]│
└──────────────────────────────────────────────────────────────────────────────────┘
```

On a phone:

```
┌─ Set up ─────────── Skip setup ──┐
│ Step 3 of 5: Defaults            │
│                                  │
│ Used when nothing else says.     │
│                                  │
│ Currency                         │
│ [ GBP, pound sterling        ▾ ] │
│                                  │
│ Holidays, for business days      │
│ [ England and Wales          ▾ ] │
│                                  │
│ Back             Skip    [ Next ]│
└──────────────────────────────────┘
```

| Step | Arranges | Is left out |
|---|---|---|
| 1. Database | [Where it is kept](#choosing-a-database). It is already done | |
| 2. Strategies | Those the person [shares between devices](../database/strategies.md#the-library-in-the-cloud), then published ones, with currencies and locations | |
| 3. Defaults | The currency and the location | |
| 4. Folders | Where statements are found | |
| 5. Connections | Logins | If no installed strategy downloads, or this device can't |
| 6. Copy in the cloud | A name and a password, so that other devices can have the database | Where there is no cloud, or the database has a copy |

- **Each step is the page that [Set-up](setup.md) has for it,** with a sentence about why it matters. The wizard has no pages or
  forms of its own, and what a step does is saved at once.
- **Shared strategies come first.** Someone who already has them gets their own, with their changes. The published ones that
  they replace then show as added, rather than clashing with them afterwards.
- **Defaults are filled in from the device's country,** if what that names has been added. Without currencies, the step says so
  and leads back to step 2.
- **The copy comes last,** when there is something to copy. A name that is taken offers to open that database instead, to use
  another name, or to write over it.
- **Any step can be skipped,** and so can all that are left. Either way the database is set up, and the wizard doesn't come
  back by itself. "Run the wizard again" is in Set-up.
- **What was started goes on,** such as a first download. Finishing doesn't stop it.
- **It ends on the overview,** whatever was open before.

### The overview

In a window:

```
┌─ Overview ───────────────────────────────────────────────────────────────────────────────┐
│ Waiting for you                              What you have                               │
│   7 questions in To do                     ›     4,877.75 GBP                            │
│     statement.csv: two strategies fit it         210.00 EUR                              │
│     Monzo: log in again                          0.25 BTC                              › │
│     Whose card ends in 7721?                     and 9 more                              │
│   2 accounts don't agree with statements   ›                                             │
│                                              Newest payment 30 June                      │
│                                              [ Add files ] [ Look for new ] [ Download ] │
│                                                                                          │
│ What the money went on                                                                   │
│                                  June                 May                                │
│   GBP   Came in              2,480.00            2,480.00                                │
│         Went out             1,842.30            1,790.00                            ›   │
│           Home                 950.00  ████████    950.00  ████████                      │
│           Food                 412.30  ███         398.00  ███                           │
│           Travel               220.00  ██           96.00  █                             │
│           No category yet      260.00  ██          346.00  ███                           │
│   EUR   Went out               115.00                0.00                            ›   │
│           Travel               115.00  ████████                                          │
└──────────────────────────────────────────────────────────────────────────────────────────┘
```

On a phone, the same parts in the same order:

```
┌─ Overview ───────────────────────┐
│ 7 questions in To do           › │
│ 2 accounts don't agree         › │
│                                  │
│ What you have                    │
│ 4,877.75 GBP                     │
│ 210.00 EUR                       │
│ 0.25 BTC and 9 more            › │
│                                  │
│ Newest payment 30 June           │
│ [ Add files ]       [ Download ] │
│                                  │
│ Went out in June                 │
│ 1,842.30 GBP     May 1,790.00  › │
│ Home             950.00 ████████ │
│ Food             412.30 ███      │
│ No category yet  260.00 ██       │
│ Travel           220.00 ██       │
│ 115.00 EUR       May 0.00      › │
└──────────────────────────────────┘
```

**It is a place, called "Overview",** first in the list, and remembered like any other. (This is
[question Q-U27-1](../../decisions.md#undecided).) It has no figures of its own. Each part is a short form of another place, and
leads there:

| Part | Shows | From |
|---|---|---|
| **Waiting for you** | The number on [To do](todo.md), its first three questions, and how much doesn't agree in [Checks](checks.md) | Nothing to do is one line: "Everything has been understood" |
| **What you have** | Our own accounts together, asset by asset, as "Together" on [Accounts](accounts.md) | Three assets, and a count of the rest |
| **How up to date** | The date of the newest payment, and the buttons of [Sources](sources.md) that bring more | |
| **What the money went on** | The month of the newest payment beside the one before, the largest categories of each currency | [Spending](spending.md), which also says what counts as spent |

- **There is never one total over currencies,** and no bar compares one currency with another, as there are [no
  prices](../database/assets.md#what-something-is-worth). The [default currency](setup.md) comes first.
- **The month is named,** and is the newest there is something about, not the one that today is in. Statements arrive weeks
  late, so "this month" would mostly be empty.
- **Four categories are shown,** and the rest are one line. What has no category is always shown.
- **The [filter by person](README.md#finding-things) applies,** and says what it leaves out.
- **Nothing on it can be arranged.** There is one overview.

### A copy in the cloud

Only a database with a copy in the cloud has this. The copy is connected, and removed, on [Set-up](setup.md)'s page of the
database, which also says how large it is.

**Beside the database's name, on every page,** a word says how it stands:

| The word | Means | Offers |
|---|---|---|
| "Uploaded" | The cloud has it as it is | |
| "Not uploaded" | There are changes here that it hasn't | **Upload** |
| "Not checked" | The cloud hasn't been asked since it was opened | **Look** |

**It looks when the database is opened,** and when the app comes back to the front after an hour. It doesn't look every few
minutes. Looking needs the sign-in, which on a computer is in the credentials file. So opening such a database asks for that
file's password, and "Not now" leaves it "Not checked". (This is [question Q-U27-2](../../decisions.md#undecided).)

**Looking never opens a browser or a password box by itself,** other than that one. A sign-in that has run out says so.

### Locking

A newer copy in the cloud **locks** the database: everything can be read and nothing changed. The frame says so, above every
page, in the same way:

```
┌─ Money Manager · Home ───────────────────────────────────────────────────────────────┐
│ ! A newer copy is in the cloud, so nothing can be changed here.         [ Download ] │
├─ Everyday account ───────────────────────────────────────────────────────────────────┤
│ 1,240.50 GBP                                                                         │
│ ✓ Agrees with the statement of 31 January.                                           │
```

```
┌─ ‹  Everyday account ────────────┐
│ ! A newer copy is in the cloud.  │
│   Nothing can be changed here.   │
│   [ Download ]                   │
├──────────────────────────────────┤
│ 1,240.50 GBP                     │
```

| How it stands | The line says | The button |
|---|---|---|
| Only the cloud changed | "A newer copy is in the cloud, so nothing can be changed here" | **Download** |
| Both changed | "This database was changed here and on another device. Choose which to keep" | **Choose** |
| Two devices uploaded at once | "Two devices uploaded this database without seeing each other. Choose which to keep" | **Choose** |
| It was seen before, and hasn't been looked at since | "A newer copy was in the cloud, so nothing can be changed here" | **Look again** |
| It is being downloaded | "Being replaced by the copy in the cloud" | |

- **The line can't be closed.** It goes when the lock does.
- **Whatever writes is shown and can't be chosen,** on every page: forms, answers, adding, downloading from a bank, putting a
  question off, settings, the wizard. Pressing one says why, in the line's words.
- **All else works:** reading, filtering, searching, exporting, opening another database, and what is kept on the device.
- **The lock holds after a restart and without a network,** until the cloud says otherwise.
- **The way out without the cloud** is to stop keeping a copy there, on Set-up's page. The two then go their own ways.
- **A form that is open when the lock arrives keeps what was typed,** and can't be saved. Downloading says that it will be
  closed. A run that is adding files saves nothing, and its report says that the database was locked.

### Two copies that differ

**"Choose" opens this.** It is also what "Download" opens when something here would be lost.

```
┌─ Two copies that differ ───────────────────────────────────────────────────────┐
│ This device and the cloud have both changed since 2 July. They can't be put    │
│ together. One is kept, and the other is set aside as a file on this device.    │
│                                                                                │
│ ○ Keep the cloud's                                                             │
│     Uploaded from Jo's phone, 4 July at 18:20 · 4.1 MB                         │
│                                                                                │
│ ○ Keep this device's                                                           │
│     Changed here since 2 July:                                                 │
│       3 July   santander-2026-06.csv added                                   › │
│       3 July   2 changes by you                                              › │
│     Settings and strategies may differ too.                                    │
│                                                                                │
│ Password  [                    ]                                               │
│                                                                                │
│ Stop keeping a copy …                                Decide later   [ Keep it ]│
└────────────────────────────────────────────────────────────────────────────────┘
```

- **Nothing is chosen beforehand.** "Decide later" leaves it locked.
- **What is said of each is what tells them apart:** when and from which device the cloud's was uploaded, and what was done here
  since the two last agreed. What is in the cloud's copy can't be listed without downloading it.
- **The one that loses is kept as a file** beside the database, named for it and the day: "Home, set aside 4 July". It has no
  copy in the cloud, and can be opened like any database, to see what was in it and do it again. (This is
  [question Q-U27-3](../../decisions.md#undecided).)
- **When two devices uploaded,** there is a line for each upload, and one for this device if it is neither. After the choice
  there is one copy in the cloud again.
- **When only the cloud changed,** "Download" loses nothing and asks nothing but the password. Writing over the newer copy
  with the older one on this device is on Set-up's page, and sets the newer one aside in the same way.

### Closing

Closing means quitting the app, or opening another database. **A question is asked only if the cloud doesn't have the changes
made here.** (This is [question Q-U27-4](../../decisions.md#undecided).)

```
┌─ Close Home ───────────────────────────────────┐
│ There are changes here that the cloud hasn't.  │
│                                                │
│ ● Upload, then close                           │
│ ○ Close, and upload later                      │
│                                                │
│ Password  [                    ]               │
│ ☐ Remove it from this device after uploading   │
│                                                │
│                        Cancel        [ Close ] │
└────────────────────────────────────────────────┘
```

- **The password is asked only if it isn't known,** and tried before anything is closed, so a mistyped one is noticed here.
- **"Remove it from this device"** is remembered for this database on this device. When it is on, a database with no new
  changes is removed without a question. The app first makes sure that the cloud has it as it is.
- **Changes that aren't in the cloud are never removed.**
- **If the cloud changed too,** it says so, and offers to close and keep it, or to [choose](#two-copies-that-differ) first.
- **While it uploads,** the dialog says how far it is. The database is closed whatever happens, and what didn't happen is said
  before the dialog goes:

| What went wrong (`CloseProblem`) | Is said |
|---|---|
| `WRONG_PASSWORD`, `PASSWORD_NEEDED` | In the dialog, before closing |
| `CLOUD_UNAVAILABLE` | "The cloud couldn't be reached. The database is kept here, and can be uploaded next time" |
| `CHANGED_IN_CLOUD` | "Another device uploaded meanwhile. Nothing was written over. You choose when it is opened next" |
| `NOT_IN_CLOUD` | "It was kept on this device, as the cloud doesn't have it as it is" |

## What can be done

| A person | It becomes | Undone by |
|---|---|---|
| Starts, opens or switches a database | `Databases.create`, `open` | Opening another |
| Opens one from the cloud | `CloudDatabases.browse`, `openFromCloud`, then `Databases.open` | Deleting it from this device |
| Brings shared strategies | `StrategyLibrary.sync`, with `keep` for each conflict | Removing a strategy |
| Adds a published strategy, location or list of assets | `CatalogueInstaller.installStrategy`, `installLocation`, `previewEntities` | Removing it on Set-up |
| Chooses the defaults | `setLedgerDefaultCurrency`, `setLedgerDefaultLocation` | Choosing others |
| Sets up folders and connections | What Set-up's pages do | The same pages |
| Keeps a copy in the cloud | `CloudDatabases.connect`, which refuses a taken name with `CloudNameTaken` | `disconnect` |
| Finishes or skips the wizard | `completeSetup`, and `afterWizard` for the device | Running it again |
| Uploads | `CloudDatabases.unlock`, `upload` | |
| Downloads | `CloudDatabases.download` | Opening the file that was set aside |
| Keeps the cloud's copy, of the two | `download` with `discardChanges`, and `upload` if the cloud had several | The same |
| Keeps this device's | `upload`, with the marks that were shown as `replacing` | The same |
| Stops keeping a copy | `disconnect`. The copy stays in the cloud | Connecting again |
| Closes | `closeQuestion`, `close` with a `CloseChoice` | |

## Where it leads

| From | To |
|---|---|
| The overview | To do, Checks, Accounts, Sources and Spending, each at what was pressed |
| The line above a page | Downloading, or the choice between the copies |
| The word beside the database's name | [Set-up](setup.md)'s page of the database |
| A change in the choice between copies | [History](history.md), at that change |

The overview is a place. The wizard comes by itself on a database that isn't set up and isn't locked, and from Set-up. Closing
a page that was reached from the overview goes back to it.

## When things aren't normal

| | Is shown |
|---|---|
| The overview, with nothing added | Three ways to begin, as on [Sources](sources.md): drop a file, choose a folder, connect a bank |
| Parts of the overview still loading | Each on its own, as it arrives. The number on To do is left out until it is complete |
| Nothing has a category | All of "Went out" is "No category yet", which leads to giving them one |
| A month with no payments | It has its column, with 0.00 |
| The catalogue or Drive can't be reached in the wizard | The step says so, with "Try again". It can be skipped |
| The wrong password for the cloud | It is asked again. Nothing was changed (`ArchiveDecryptionException`) |
| The sign-in isn't accepted any more | "Sign in again" (`signInAgain`) |
| There is no copy in the cloud any more (`NoCloudCopy`) | "Not uploaded", and no lock. Uploading puts it back |
| Downloading fails half way | The database is as it was, and locked as it was |
| Another program saved to it during a download (`ChangesNotInCloud`) | The choice between the copies, with what is new |
| Another device uploaded at the same moment | The line says that two devices uploaded, and offers to choose |
| The database that opens is only in the cloud | The password is asked, and it is downloaded first (`CloudPasswordNeeded`, `restore`) |

## Queries

| For | There is | How fast |
|---|---|---|
| Whether it is set up | `StatusQueries.status` | 10 seconds. It comes before anything else |
| The defaults, strategies, folders and connections of the wizard | `SetupQueries` | 1 second |
| What you have | `AccountQueries.snapshot`, its own accounts added up for each asset | 10 seconds |
| What the money went on | `SpendingQueries.period` for each of two months, and `categories` to add up the smaller ones | 10 seconds |
| The newest payment | `TransactionQueries.page`, of one row | 1 second |
| To do | The counts of `ToDoQueries.questions`, which [U14 adds](todo.md#what-has-to-be-added) | 10 seconds |
| What doesn't agree | What [Checks](checks.md) counts, from `CheckQueries.statementBalances` | 10 seconds |
| What changed here since the copies agreed | `HistoryQueries.changes` | 1 second |
| How it stands with the cloud | `CloudDatabases.status`, `check` | As fast as the cloud |

### What has to be added

**Around the database, before the page can be built** (U27a):

- **The state of the cloud copy, complete and watched.** `CloudDatabases.status` is empty after opening, when the database may
  already be locked because it was `behind`, and doesn't say that there are changes to upload. It has to say both, and change
  when a save is made. Pages also have to hear when `Ledger.writeLock` changes, which is a plain value now. They say it in the
  words above, from the `Standing`, not from the lock's message.
- **A check that asks nothing.** `check` signs in if it isn't signed in, which opens a browser, and reading the sign-in can ask
  for the credentials file's password. Looking has to fail quietly instead.
- **What tells two copies apart.** `CloudCopy` needs the name of the device that uploaded it and when. A binding needs the last
  change that there was when the two agreed, to list what was done here since.
- **Setting one copy aside.** `download` and `upload` have to write the copy that loses to a file of its own, before it is
  replaced or deleted.

**With the page** (U28):

- **A place for the overview,** which becomes `Place.FIRST`.
- **`SpendingQueries.period` for some accounts only,** for the filter by person.
- **The countries that a published location is for,** to fill in the location in the wizard.

## What smaller front ends leave out

| | Leaves out |
|---|---|
| **Phone** | Nothing. It is never "closed", so it uploads with the button beside the name. The bar at the bottom stays, and the overview is under "More" |
| **Browser** | Folders on a disk, and connections. The browser itself warns when the tab is closed with changes that aren't uploaded |
| **Terminal** | The bars. It has the overview's figures, the line, the choice and the closing question as dialogs |
| **Commands** | No wizard and no overview. `mm status` says how it stands, `download` and `upload` do the rest, as in [the commands](../../cli.md) |

## Alternatives rejected

**Put the two copies together.** It is what people would hope for. But each has decisions that were made without the other's,
and no rule says which holds. Setting one aside loses nothing, and says so.

**Upload by itself after every change.** There would be no question at closing. But every upload is the whole database, and a
second device that uploads by itself turns a moment's overlap into two copies that differ.

**Lock the app until the copy is downloaded.** There would be nothing to explain on the pages. But someone without a password
or a network still wants to look something up.

**Hide what can't be done.** The page would be cleaner. But a button that is gone looks like a fault.

**One figure for what you have, in one currency.** It needs prices, which there are none of.

**An overview that a person arranges.** It would be a second set of pages to learn and to build. A part that someone misses is
better added for everyone.
