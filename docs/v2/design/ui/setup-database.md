# Set-up: the database and the device

Status: **for review**. Part of [Set-up](setup.md).

## What it answers

**Where is my money kept, and is it safe?** The database, its copy in the cloud, the other databases, the file of passwords,
and how the app looks on this device.

## What it shows

### The database

```
┌─ money_manager_2.db ──────────────────────────────────────────────────────────┐
│ 34 MB   ·   /home/jo/money_manager_2.db                                       │
│ 5 accounts of ours · 1,240 transactions · 86 sources                          │
│                                                                               │
│ Copy in the cloud                                                             │
│   Google Drive, as "Home"                                                     │
│   Uploaded                                             Check   Stop           │
│                                                                               │
│ ✓ The app's own check found nothing, 5 February       Check again             │
│ ▸ What takes up space                                          Tidy up        │
│ Save a copy…                                                                  │
└───────────────────────────────────────────────────────────────────────────────┘
```

- **The check** is the [app's own](checks.md#the-apps-own-check). It runs when a database is opened, and by hand here.
- **"What takes up space"** is a list: the original files, the transactions, the history, the rest, each with its size.
  **"Tidy up"** compacts the database and says how much smaller it is.
- **"Save a copy…"** writes a copy of the whole database to a file.

#### Its copy in the cloud

Without one, the card says "Keep a copy in the cloud", with a sentence: it is compacted, compressed and encrypted with a
password, and can be opened on another device. Setting it up asks for the account, a name and a password, twice. A person
who wants to can use their own Google client for the account.

| It says | When | And offers |
|---|---|---|
| Uploaded | Both are the same | |
| Not uploaded | Only here changed | "Save now" |
| Not checked | No network, or no password yet | |
| A newer copy is in the cloud, so nothing can be changed here | Only the cloud changed | "Download" |
| This database was changed here and on another device. Choose which to keep | They differ, and each has something the other hasn't | "Choose" |
| (the sign-in is no longer accepted) | The provider wants a new sign-in | "Sign in again" |

These are the words of the line above every page ([locking](README.md#still-to-design)). "Check" and "Stop" are always
there.

- **The password is never kept,** and is asked once while the app is open.
- **"Stop"** leaves the copy in the cloud, and this database stays as it is.
- **A newer copy locks the database** until it is taken, also after a restart and without a network. How every page says so is
  designed with [locking](README.md#still-to-design).

#### Two copies that differ

It happens when two devices changed the database without seeing each other. The app can't join them, so it says what each
is, and a person chooses:

```
┌─ Two copies differ ────────────────────────────────────────────────────────┐
│ Both changed since they were last the same, on 1 February.                 │
│                                                                            │
│                       This device              In the cloud                │
│ Saved                 not yet                  4 February, 18:02           │
│ From                  Jo's desktop             Jo's laptop                 │
│ Size                  34 MB                    12 MB, compressed           │
│                                                                            │
│ The one you don't choose is kept here as "Home, set aside 2026-02-05".     │
│                                                                            │
│        Keep this one      Take the cloud's      Decide later               │
└────────────────────────────────────────────────────────────────────────────┘
```

- **Nothing is mixed.** One takes the place of the other, whole.
- **The one that isn't chosen is saved as a database on this device,** listed under Databases, where it can be opened and
  looked at, and deleted. This is [question 50](../../decisions.md#undecided).
- **"Keep this one"** saves this database over the cloud's. **"Take the cloud's"** downloads it over this one.
- **More than two** happens if two devices saved at the same moment. Each is a column.
- **"Decide later"** keeps this database locked.

### Databases

```
┌─ Databases ───────────────────────────────────────────────────────────┐
│ ● Home          /home/jo/money_manager_2.db          in the cloud     │
│ ○ Home, set aside 2026-02-05   /home/jo/Home, set aside 2026-02-05.db │
│ ○ Try things    /home/jo/try.db                                       │
│                                                                       │
│ New…   Open a file…   Open from the cloud…   New, with sample data    │
└───────────────────────────────────────────────────────────────────────┘
```

- **Choosing one opens it,** and closes this one first. If that has changes that aren't in its copy in the cloud, the app
  asks first whether to upload them now or later. It doesn't offer to remove this one from the device, as closing does.
  What is being saved is waited for, and nothing is left while something is running.
- **One that was removed once the cloud had it** says "only in the cloud", and asks for the password to be taken again.
- **"Take off the list"** forgets it here, and leaves the file.
- **"Delete"** says whether a copy is in the cloud and whether it has everything, and asks for the name to be typed. It is one
  of the few things that can't be undone.
- **"Open from the cloud"** lists those in the account, asks for the password of one, and saves it here.
- **"New, with sample data"** makes a new database with made-up money, to try things. It is never added to one in use.

### Credentials

The keys and tokens are in one file of their own, encrypted with a password, so that a new database doesn't lose them.

```
┌─ Credentials ─────────────────────────────────────────────────────────┐
│ Locked                                                      Unlock    │
│ /home/jo/money-manager.credentials          Move…    Open another file…│
│                                                                       │
│ 3 connections, 1 Google account                                       │
│ Change the password…                                   Lock now       │
│                                                                       │
│ Backup in the cloud     off                                Turn on    │
└───────────────────────────────────────────────────────────────────────┘
```

- **With no file yet** it says what it is for, and offers to make one, or to use one that is there.
- **What is in it is named,** never shown.
- **A forgotten password can't be got back.** The page says it when the file is made. A new file can then be made, and each
  connection added again.
- **The backup** is the encrypted file as it is, kept in the cloud ([A8](../../plan/README.md#a-around-the-app)). If both
  changed, they are joined, and it says so.

### The app

```
┌─ The app ─────────────────────────────────────────────────┐
│ This device is called   Jo's desktop               Change │
│ Looks                   ● As the system  ○ Light  ○ Dark  │
│ Version 2.0.0                                             │
└───────────────────────────────────────────────────────────┘
```

The name is how other devices see this one, such as beside a [folder](setup-imports.md#folders). Left empty, it is the
computer's. What the app [remembers](setup.md#what-a-device-remembers) needs no setting.

## What can be done

| A person | It becomes | Undone by |
|---|---|---|
| Keeps a copy in the cloud | `CloudDatabases.connect` | "Stop" |
| Saves to it, checks it, takes it | `upload`, `check`, `download` | For a taken copy, the file kept here |
| Chooses between two copies | `upload` replacing the cloud's, or `download` with `discardChanges` | Opening the one kept, and saving it |
| Opens, makes or closes a database | `Databases.open`, `create`, `replaceOpen`, `close` | Opening the other |
| Opens one from the cloud | `browse`, `openFromCloud` | "Delete" |
| Takes one off the list, deletes it | **New** | Opening the file again. Delete can't be |
| Makes, unlocks, moves, locks the file | `CredentialVault` | The same, back |
| Changes the app | `DeviceMemory`: `APPEARANCE`, `DEVICE_NAME` | Changing back |

## Where it leads

| From here | To |
|---|---|
| What the check found | [Checks](checks.md) |
| A connection in the credentials file | [Its page](setup-imports.md#connections) |

It is reached from Set-up, from the message that the database is locked, and from any place that needs a password.

## When things aren't normal

| | Is shown |
|---|---|
| The database was moved or deleted | It is in the list as not found, with "Find it" |
| The file isn't a database of this app | "This file is not a Money Manager database." Nothing is changed |
| The wrong password | "That password doesn't open it" |
| Two databases have the name in the cloud | Both are offered, with when each was saved |
| The name is taken | "There is one called Home already", and "Replace it" or another name. What is replaced is set aside, if the password opens it |
| The network goes while saving | The copy in the cloud is as it was, and it says "Not uploaded" |
| The database is locked | It can be read, copied and switched away from |

## Queries

| For | There is | How fast |
|---|---|---|
| The counts and size | `StatusQueries.status`, the file's size | 10 seconds |
| The cloud | `CloudDatabases.status`, which is watched and asks nothing, and `look`, `check`, `browse` | `status` at once, the others as the network |
| Databases | `Databases.known` | At once |
| Credentials | `CredentialVault.state` | At once |

### What has to be added

**With the page** (U22b):

- **`Databases` can forget and delete one,** and say where each is in the cloud.
- **The check can be run by hand,** as `integrityProblems` and `foreignKeyProblems` on the open database, and the time of the
  last one is remembered on this device.
- **What takes up space,** by the parts above, and compacting the open database in place.
- **The vault's state says what is in it,** by name: connections and Google accounts.

## What smaller front ends leave out

| | Leaves out |
|---|---|
| **Phone** | A path for the database and the credentials file: the app has its own folder. A file is taken and saved with the phone's own dialog |
| **Browser** | Paths too. Databases are listed from the browser's store, and "Open a file" copies one into it. Google signs in in a window of its own |
| **Terminal** | Nothing but the look |
| **Commands** | All of it but `mm status`, `--hydrate`, `--push` and the [passwords](../../../cli-json.md#passwords) |

## Alternatives rejected

**Join two copies that differ.** Each change would have to be replayed on the other, and a merge or a correction can
contradict one. It could be done, but a wrong join is worse than a choice.
