# Import folders and devices

Status: **for review**. Part of the [database design](README.md).

An **import folder** is a place where a person keeps statements: a folder on a laptop, or one on Google Drive. The app looks
through it and adds what is new.

The database travels between devices, and folders mostly don't:

| Folder | The database knows | Who can look in it |
|---|---|---|
| On Google Drive | Drive's id for it | Any device signed in to a Google account that can see it |
| On a disk | The device, and the path there | Only that device. Others list it as "on the laptop" |

```mermaid
flowchart LR
    G["<b>Drive folder</b><br/>Statements"] --> F1["2026/bank.csv"]
    L["<b>Local folder</b><br/>on the laptop,<br/>/home/jo/Downloads"] --> F2["bank.csv"]
    F1 -- "the same bytes" --> S["<b>Source</b><br/>added once"]
    F2 -- "the same bytes" --> S
```

## Schema

```mermaid
erDiagram
    device ||--o{ change : "made"
    device ||--o{ import_folder_local : "has on its disk"
    import_folder ||--o| import_folder_local : "is"
    import_folder ||--o| import_folder_drive : "is"
    import_folder ||--o| import_folder_unasked : "is added without asking"
    import_folder ||--o{ import_folder_skipped : "leaves out"
    import_folder ||--o{ import_folder_not_added : "could not add"
    import_folder ||--o{ import_folder_account : "is for"
    import_folder ||--o{ import_folder_file : "holds"
    import_folder_file ||--o| import_folder_file_source : "was added as"
    import_folder_file_source }o--|| source_file : ""
```

```sql
-- One installation of the app. A change and a local folder point at it.
CREATE TABLE device (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    -- A random value that the installation made for itself and keeps in its own settings.
    installation TEXT NOT NULL UNIQUE CHECK (length(installation) >= 32),
    -- What people see: "Jo's laptop". Two devices can have the same one.
    name TEXT NOT NULL CHECK (length(trim(name)) > 0)
);

-- Each has a row in one of the next two tables.
CREATE TABLE import_folder (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL CHECK (length(trim(name)) > 0)
);

-- path is whatever the device opens it by. On Android that isn't a path, but an address that the system gave.
CREATE TABLE import_folder_local (
    folder_id INTEGER PRIMARY KEY NOT NULL,
    device_id INTEGER NOT NULL,
    path TEXT NOT NULL CHECK (length(path) > 0),
    UNIQUE (device_id, path),
    FOREIGN KEY (folder_id) REFERENCES import_folder(id) ON DELETE CASCADE,
    FOREIGN KEY (device_id) REFERENCES device(id) ON DELETE RESTRICT
);

CREATE TABLE import_folder_drive (
    folder_id INTEGER PRIMARY KEY NOT NULL,
    drive_id TEXT NOT NULL UNIQUE CHECK (length(drive_id) > 0),
    FOREIGN KEY (folder_id) REFERENCES import_folder(id) ON DELETE CASCADE
);

-- A person wants its files added without being asked each time.
CREATE TABLE import_folder_unasked (
    folder_id INTEGER PRIMARY KEY NOT NULL,
    FOREIGN KEY (folder_id) REFERENCES import_folder(id) ON DELETE CASCADE
);

-- A folder inside it that isn't looked through. path starts at the import folder: '2019/old'.
CREATE TABLE import_folder_skipped (
    folder_id INTEGER NOT NULL,
    path TEXT NOT NULL CHECK (length(path) > 0),
    PRIMARY KEY (folder_id, path),
    FOREIGN KEY (folder_id) REFERENCES import_folder(id) ON DELETE CASCADE
) WITHOUT ROWID;

-- A file that was fetched and couldn't be read, so that it isn't fetched and read at every look. It is looked at again
-- when its version, or what reads it, is another. One that a person left out is in import_folder_skipped.
CREATE TABLE import_folder_not_added (
    folder_id INTEGER NOT NULL,
    file_key TEXT NOT NULL CHECK (length(file_key) > 0),
    path TEXT NOT NULL CHECK (length(path) > 0 AND instr(path, char(92)) = 0),
    version TEXT NOT NULL CHECK (length(version) > 0),
    -- A checksum of the strategies and the account that it was read with.
    readers TEXT NOT NULL CHECK (length(readers) = 64),
    reason TEXT NOT NULL CHECK (length(reason) > 0),
    PRIMARY KEY (folder_id, file_key),
    FOREIGN KEY (folder_id) REFERENCES import_folder(id) ON DELETE CASCADE
) WITHOUT ROWID;

-- The account that files here are for, when they don't say. path is '' for the whole import folder.
CREATE TABLE import_folder_account (
    folder_id INTEGER NOT NULL,
    path TEXT NOT NULL,
    account_id INTEGER NOT NULL,
    PRIMARY KEY (folder_id, path),
    FOREIGN KEY (folder_id) REFERENCES import_folder(id) ON DELETE CASCADE,
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE RESTRICT
) WITHOUT ROWID;

CREATE INDEX idx_import_folder_account ON import_folder_account(account_id);

-- A file as it was when the app last fetched it.
CREATE TABLE import_folder_file (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    folder_id INTEGER NOT NULL,
    -- What stays the same when its content changes: its path in a local folder, or Drive's id for the file.
    file_key TEXT NOT NULL CHECK (length(file_key) > 0),
    -- Where it is inside the folder: '2026/bank.csv'.
    path TEXT NOT NULL CHECK (length(path) > 0),
    -- What tells whether it changed, without fetching it: its size and time, or Drive's own checksum.
    version TEXT NOT NULL CHECK (length(version) > 0),
    UNIQUE (folder_id, file_key),
    FOREIGN KEY (folder_id) REFERENCES import_folder(id) ON DELETE CASCADE
);

-- The source that it became. A file whose source was erased has none, and isn't fetched again unless it changes. Nor is
-- the same version found under another name added.
CREATE TABLE import_folder_file_source (
    file_id INTEGER PRIMARY KEY NOT NULL,
    source_id INTEGER NOT NULL,
    FOREIGN KEY (file_id) REFERENCES import_folder_file(id) ON DELETE CASCADE,
    FOREIGN KEY (source_id) REFERENCES source_file(source_id) ON DELETE CASCADE
);

CREATE INDEX idx_import_folder_file_source ON import_folder_file_source(source_id);
```

## Devices

**A device is an installation, and not a name.** It makes a random value when it first starts, and keeps it in its own
settings. So:

- **The app and the `mm` command on one computer are one device,** as they share their settings. What one adds, the other can
  use.
- **Renaming the computer changes nothing.** The name is only for people, and follows the computer's, unless a person
  [gave the device another](../ui/setup.md#what-a-device-remembers).
- **Two laptops with the same name are two devices.**
- **A new computer that was set up from a copy of the old one is the same device.** Its folders are where they were, so that
  is what a person expects.

## Looking through a folder

```mermaid
flowchart TD
    A["A file in the folder"] --> V{"Seen before, with<br/>the same version?"}
    V -- yes --> N["Nothing to do"]
    V -- no --> F["Fetch and find or keep the source by checksum"]
    F --> K{"Did this file point to<br/>a different source?"}
    K -- no --> L["Link the file to the source"]
    K -- yes --> R["Check whether to keep the old source too"]
    R --> L
```

- **A person starts it,** as with a [download](../import-engine/downloads.md#when-it-happens).
- **Folders inside it are included,** except those that are left out.
- **Only files that the app can read are fetched:** by their ending, such as `.csv` or `.pdf`.
- **A file is known by its bytes.** If two folders have it, or two devices have a copy each, it is one source. It can be
  found in all of those places.
- **The account of the nearest folder is used,** when a file doesn't say whose it is. `joint/2026/may.csv` takes that of
  `joint` before that of the whole. The account that was used is [kept with the reading](content.md#what-became-of-each-row),
  so changing the folder's doesn't alter what was read before.
- **A source that a person removed stays removed.** Its file still points at it, so it isn't new.

## When a file is replaced

The same file now has other bytes: the bank's export was saved again, under the same name.

**Find the new content and check the old link independently.** If a laptop file changes from A to B and Drive
already holds B, reuse B and still check whether A should go. Do this over the final set of links for the scan,
so that swapping two filenames removes neither source. Reuse an existing reading.
A source kept but never read still needs its first reading, including after a failed attempt.

Save the links, versions, new readings and removals as [one request](../import-engine/README.md#ways-in).
If it fails, the next scan sees the old versions and can retry. [Decisions](history.md#decisions) follow
the evidence that remains. Remove the older source unless one of these applies.

- **If the older content is still in another place,** it isn't removed.
- **If a transaction would disappear, a person is asked,** even for a folder that is added without asking. Some banks call
  every export `statement.csv`, so June's replaces May's, and then both are needed. The person can keep both.

## When a file or a folder goes

- **A file that is no longer there changes nothing.** Its source stays. Tidying up a folder never deletes a transaction.
- **If it was moved or renamed,** Drive still has the same id for it. On a disk it looks like a new file, which has the bytes
  of one that is known. Once every place has the new name, the source takes it, for strategies that [read the
  name](../import-engine/strategies.md#values).
- **If a person takes a folder off the list,** its sources stay too. Only the folder and what was known about its files go.
- **If a computer is replaced, or a folder is moved,** a person says where it is now. Only its device and its path change. Its
  accounts, what it leaves out and what is known about its files stay.

## Rules

| # | Rule | Enforced by |
|---|---|---|
| 1 | A folder is either on a disk or on Drive. | Writer |
| 2 | A local folder is only opened by its own device. | Writer |
| 3 | No file is added twice, wherever it is found. | Schema: a source's checksum |
| 4 | Nothing is removed because a file is missing. | Writer |
| 5 | Paths inside a folder are written with `/`, on every device. | Writer |

**A folder has no history of its own,** like a [strategy](strategies.md#no-history). What matters is what it brought, and each
source says when it was added, and on which device.

## Alternatives rejected

**One folder with a path for each device.** A folder that is copied between two computers would be listed once. But nobody can
tell whether the two really have the same files, and each device would first have to be told where its copy is. Listed twice,
they do no harm, as each file is added once.

**Folders as a setting of each device, unknown to the database.** Nothing about a disk would travel. But a Drive folder would
have to be added on every device, and a replaced file could only be noticed by the device that added it.

**A device known by its computer's name.** It needs nothing to be stored. But renaming the computer would cut off its folders,
and two computers with one name would open each other's paths.

**Every folder inside it as a folder of its own.** Each could then have its own settings. But a person who added one folder
would find dozens, and only the two settings above are ever needed for a part of it.
