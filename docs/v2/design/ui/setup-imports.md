# Set-up: what comes in

Status: **for review**. Part of [Set-up](setup.md).

## What it answers

**What does the app know how to read, and where does it look?** Strategies say how to read, connections and folders say
where from, and locations and defaults fill in what no source says.

## What it shows

### Strategies

```
┌─ Strategies ──────────────────────────────────────────────────────────────────────┐
│ Find a strategy                               Add from a file    From catalogue   │
│                                                                                   │
│ Sharing with other devices: on, through Google Drive         Sync    Turn off     │
│                                                                                   │
│ ! Differ from the shared ones                                                     │
│   Holiday bank          Changed here and on Drive                     Compare   › │
│                                                                                   │
│ In use                                                                            │
│   Monzo (CSV)           Monzo               Files and connection                › │
│   Exchange (API)        Exchange            Connection                          › │
│   Shop export           Shop                Files                     Update    › │
│                                                                                   │
│ ▸ Not used yet                                                                  6 │
└───────────────────────────────────────────────────────────────────────────────────┘
```

- **A strategy says its name, whose files or bank it reads, and how:** files, a connection, or both.
- **"In use" are those that read a source or have a connection.** The rest are folded, as most people need two or three of
  the many.
- **One that came with the app is listed with the others.** Changing or connecting it makes it this database's own.
- **The page of one** says what it reads, which files and connections use it, and has "Edit", which opens the
  [editor](setup.md#the-strategy-editor), "Save as a file" and "Remove".
- **Removing one keeps it for the files that it has read,** which then can't be [read again](sources.md) until it is added
  back. Adding one of the same name does that.

#### The catalogue

The catalogue is what the project publishes: strategies, locations and the list of assets.

```
┌─ Catalogue ───────────────────────────────────────────────────────────┐
│ Find                                                                  │
│ Shop export        a newer one is published               Update      │
│ Exchange (API)     you have it                                        │
│ Card statement     not added                              Add         │
│ Assets             a newer one is published               Update      │
│ London holidays    you have it                                        │
│                                          Add all (1)   Update all (2) │
└───────────────────────────────────────────────────────────────────────┘
```

| It says | Means | And offers |
|---|---|---|
| Not added | | "Add" |
| You have it | Yours is what is published | |
| A newer one is published | Yours is as it was added | "Update" |
| You changed it | Published is as before | "Put it back" |
| Both changed | Yours and the published one are different, and neither is as it was | "Compare" |

- **Before something is replaced, what differs is shown,** part by part, and "Update" replaces it. This is the same
  comparison as for a file and for the shared library.
- **"Add all" and "Update all"** take only what you didn't change. The others are listed and left as they are.
- **The list of assets is added like a source,** with a [report](sources.md#the-report).
- **Without a network,** what was last seen is shown, with when.

#### Sharing between devices

Strategies can be kept in a [folder in the cloud](../database/strategies.md#the-library-in-the-cloud), for one person's
databases. It is off until a person turns it on and chooses the account. "Sync" then goes both ways, and says what it did: "2
added here, 1 updated on Drive". What only one side changed goes across. What both changed is a row of its own:

```
┌─ Holiday bank ────────────────────────────────────────────────┐
│ Changed here and on Drive since they were last the same       │
│                              Here            On Drive         │
│ Date column                  Booked          Completed        │
│ Rules                        12              13               │
│                          Keep this one    Take that one       │
└───────────────────────────────────────────────────────────────┘
```

Nothing is replaced until it is chosen, and only the chosen one. A strategy that can't be read is named with its problem
and left alone.

### Connections

A connection is one login. Its secrets are in the [credentials file](setup-database.md#credentials), never in the database.

```
┌─ Exchange ────────────────────────────────────────────────────────────┐
│ ! Refused on 3 February: "the key has expired"              Replace   │
│ Exchange (API)                               Downloaded 30 January    │
│                                                                       │
│ 14 downloads ›                                         Download now   │
│ Add without asking    ○                                               │
│                                                                       │
│ Rename            Remove                                              │
└───────────────────────────────────────────────────────────────────────┘
```

- **Adding one is two steps.** Choose the bank or exchange, then follow what its strategy says, with a link to the page
  where the key is made. Each secret has its own field, and is never shown again.
- **The credentials file is unlocked or made on the way,** where it is needed.
- **A provider that signs its questions** (Wise) has a button that makes a key, and one that copies its public half.
- **It says how the last download went,** and why it failed, without secrets.
- **"Download now"** is the same as in [Sources](sources.md), with its report.
- **Removing one forgets its secrets.** What it downloaded stays, and says which connection it came from.
- **A database that is new on this device** finds its connections again when the credentials file is unlocked, adding the
  built-in strategy of one that isn't there yet.

### Folders

```
┌─ Folders ─────────────────────────────────────────────────────────────┐
│ Statements       Google Drive                  312 files          ›   │
│ Downloads        On Jo's laptop, not here        4 files          ›   │
│ Add a folder:    on this computer     on Google Drive                 │
└───────────────────────────────────────────────────────────────────────┘
```

A folder's page is [the one in Sources](sources.md#folders): what is new, in use and left out, which account its files are
for, and where it is now. "Remove" is here too. It stops the app looking there, and keeps the sources that came from it.

A folder chosen on a phone is called by its own name. The address that the phone gives for it means nothing to a person, and
isn't shown.

### Locations

A location is a place with its holidays, for counting [business days](../import-engine/matching.md).

```
┌─ Locations ───────────────────────────────────────────────┐
│ London      default      Europe/London     2 accounts   › │
│ Berlin                   Europe/Berlin     1 account    › │
│ Add one            From catalogue                         │
└───────────────────────────────────────────────────────────┘
```

Its page has its name, time zone, weekend days and the holidays, year by year, which can be added and removed. It says which
accounts use it. **One that is used, or is the default, can't be removed,** and says which.

### Defaults

```
┌─ Defaults ────────────────────────────────────────────────┐
│ Currency     GBP · Pound sterling                  Change │
│ Location     London                                Change │
│ Used where nothing else says.                             │
└───────────────────────────────────────────────────────────┘
```

The currency comes first in [lists of assets](accounts.md#all-accounts) and is offered in forms. An account with no
location of its own is at the default one.

## What can be done

| A person | It becomes | Undone by |
|---|---|---|
| Adds a strategy from a file | `StrategyFiles.preview`, then `add` | Adding the earlier file |
| Gives one to someone | `StrategyFiles.export` | |
| Removes a strategy | `removeImportStrategy` | Adding it again |
| Adds or updates from the catalogue | `CatalogueInstaller`, for assets `previewEntities` | As above. Assets: [History](history.md) |
| Turns sharing on, and syncs | `StrategyLibrary.status` and `sync` | Turning it off keeps both sides |
| Adds or replaces a connection | `Connections.register`, `saveSecrets` | Removing it |
| Renames or removes a connection | **New** | Adding it again |
| Adds or removes a folder | The functions of `FolderSettings.kt` (`app/importer`) | Adding it again |
| Adds or changes a location | `saveHolidayCalendar`. Removing is **new** | Changing it back |
| Chooses a default | `setLedgerDefaultCurrency`, `setLedgerDefaultLocation` | Choosing the other |

Strategies, connections, folders, locations and defaults arrange things, so they have no history. Changing them back is the
undo.

## Where it leads

| From here | To |
|---|---|
| A strategy | The [editor](setup.md#the-strategy-editor), and the [sources](sources.md) it read |
| A connection | Its downloads in [Sources](sources.md), and the [credentials](setup-database.md#credentials) |
| A folder | [Its page](sources.md#folders) |
| A location | The [accounts](accounts.md) there |

It is reached from Set-up, from a file that nothing recognises, from a connection that needs a login, and from the report of
an import that a strategy left rows out of.

## When things aren't normal

| | Is shown |
|---|---|
| No strategy has read anything | "Drop a file, or choose a bank", with the catalogue |
| The catalogue can't be reached | The last list, with when, and "Try again". Adding needs the network |
| A published file doesn't match its checksum | It isn't added, and says so |
| A strategy can't be read | It is named with its problem, and isn't used |
| Google needs a new sign-in | "Sign in again", where sharing or a folder says it |
| The credentials file is locked | Connections are listed. Adding, downloading and replacing ask to unlock |
| The database is locked | All can be opened and saved as files. Nothing can be changed |

## Queries

| For | There is | How fast |
|---|---|---|
| Strategies | `SetupQueries.strategies`, `StrategyFiles.stored` | 10 seconds |
| The catalogue | `Catalogue.index`, `artifact` | As the network, showing that it works |
| The shared ones | `StrategyLibrary.status` | As the network |
| Connections and folders | `SetupQueries.connections`, `folders` | 10 seconds |
| Locations and defaults | `SetupQueries.defaults` | 10 seconds |

### What has to be added

**There is,** in the engine and `app/csvimporter`:

- **What was added from the catalogue is remembered,** with its checksum, as the library's baseline is. `CatalogueInstaller.states`
  says for each entry of the catalogue which of the states above it is in. For assets, the source's checksum does.
- **A built-in strategy that was removed** (`StrategyFiles.remove`) stays removed until it is added.
- **A connection is renamed and removed** (`Connections.rename`, `Connections.remove`). A removed one with downloads is
  marked, not deleted, and adding one of the same name brings it back.
- **A location has weekend days,** which matching counts with and the catalogue publishes.
- **A location is removed** by `removeHolidayCalendar`, refused while an account or the default uses it.
- **A key for signing is made** and its public half read (`Connections.makeSigningKey`, `publicKey`).

**A location's holidays and weekend days, the default location and the default currency are changes of the engine**
(`Edit.SaveLocation`, `RemoveLocation`, `DefaultLocation`, `DefaultCurrency`), which matches everything again. The
does a location from the catalogue.

**The queries and functions, with the page** (U22a):

- **`SetupQueries.strategies`:** whose it reads, whether for files or a connection, whether it is in use and where it came from.
- **`SetupQueries.connections`:** how the last download went, and why it failed, which
  [U11b](sources.md#what-has-to-be-added) stores.
- **`SetupQueries.folders`:** also what is left out, and the device that has it. The functions for adding, removing and
  settings are in `FolderSettings.kt` (`app/importer`), and what is left out is in `FolderEntry` already.
- **`SetupQueries.locations`:** each with its holidays, weekend days and the accounts there.
- **Sharing is remembered for each database on this device:** that it is on, and which account.

## What smaller front ends leave out

| | Leaves out |
|---|---|
| **Phone** | Nothing. Comparing two strategies shows one part under the other |
| **Browser** | Folders on a disk. Many banks refuse a connection from a web page, which is said when it is added |
| **Terminal** | The editor's picture of a file. The rest is lists and forms |
| **Commands** | Arranging. `mm import` uses what is set up here |

## Alternatives rejected

**Install every built-in strategy into a new database.** The list would be long before anything is added, and an update of
the app would have to decide about each copy.

**Replace a changed strategy by itself.** It is a person's work, and a newer one can't know what they meant.
