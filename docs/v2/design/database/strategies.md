# Strategies

Status: **for review**. Part of the [database design](README.md).

What a strategy contains is in [strategies](../import-engine/strategies.md). This page is about keeping them, and sharing
them.

```mermaid
erDiagram
    import_strategy ||--o| import_strategy_removed : "is no longer offered"
    import_strategy ||--o{ source_reading : "read a source"
    import_strategy ||--o{ api_connection : "downloads with"
    api_connection ||--o{ source_api_download : "made"
```

```sql
CREATE TABLE import_strategy (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK (length(trim(name)) > 0),
    -- The strategy as JSON, without its name.
    definition TEXT NOT NULL CHECK (length(trim(definition)) > 0)
);

-- A person deleted it, but sources were read with it. It isn't offered any more.
CREATE TABLE import_strategy_removed (
    strategy_id INTEGER PRIMARY KEY NOT NULL,
    FOREIGN KEY (strategy_id) REFERENCES import_strategy(id) ON DELETE CASCADE
);
```

- **The JSON is all there is.** Nothing in it is copied to other tables or looked up with SQL. The app reads the few dozen
  strategies at once.
- **There is one table for files and APIs,** because there is [one format](../import-engine/strategies.md).

## No history

A strategy has no earlier versions, and changing one isn't a [change](history.md). It still renews the
[mark](history.md#knowing-that-something-changed) by which a copy in the cloud is known to be older. What matters is what it
did to the records, and that has a history of its own: "read again with Example Bank CSV" is a change, and shows every
transaction that it altered.

Saving a strategy alters no records. The app says which sources were read with it, and offers to [read them
again](records.md#reading-a-source).

## Deleting one

- **If no source was read with it, and no connection uses it,** the row is deleted.
- **Otherwise it is marked as removed.** It isn't offered for new files, and its sources keep their records. History can
  still say what read them.
- **A strategy that came with the app is always marked,** even if nothing used it, so that it isn't offered again.
- **Adding one with the same name brings it back,** with the new definition.

## Sharing

**The file is the same JSON, with the name in front.** It can be given to someone, kept in the cloud, or published in a
catalogue, and adding it needs no questions answered:

- It holds [no ids](../import-engine/strategies.md#what-a-strategy-cant-do), only names and codes that a file uses too.
- What is about one person stays out of it: which account a file was for, and what a wording means. The first is [stored with
  the source](content.md#what-became-of-each-row), and the second [with the account](entities.md#what-a-person-decided).
- A strategy is known by its name. Adding one whose name exists replaces it, after showing what differs.

It is always written in the same way, with the same indents and order of fields. Two equal strategies are then equal files,
which is how the app sees that a catalogue has a newer one. The order of rules is never changed, because [it has a
meaning](../import-engine/strategies.md#rules).

**A strategy written for another version of the app is refused if it has a field that this one doesn't know.** The message
says which. One that is already stored, and can no longer be read, is listed as needing to be replaced, and its sources keep
their records.

**Adding a file shows what it would change first:** that the strategy is new, the same as the one stored, or where it differs
from it (`rules[2].then.lines.own.account.name`). A name that differs only in case is the same strategy, and keeps the name it
was first given.

### The library in the cloud

One person's databases keep the same strategies through a folder on Google Drive, `Money Manager/Strategies 2`, that holds each
as its file, named for it. Syncing compares each strategy here with its file there, and with what the two held when they last
agreed, which each database keeps:

```sql
-- What the library held when this database last agreed with it, by name.
CREATE TABLE strategy_library_baseline (
    name TEXT PRIMARY KEY NOT NULL COLLATE NOCASE CHECK (length(trim(name)) > 0),
    -- The checksum of the strategy's file, written as every file is.
    checksum TEXT NOT NULL CHECK (length(checksum) > 0)
);
```

- **The side that changed wins:** a strategy added, changed or deleted on one side is added, changed or deleted on the other.
  A deleted strategy that sources were read with is [only marked as removed](#deleting-one).
- **Equal strategies are equal files,** so a file that was written again, or a strategy added on both sides alike, is no
  change. Nothing depends on Drive's revisions.
- **A strategy that both sides changed since they agreed is a conflict.** It is shown with where the two differ, and stays as
  it is on both sides until a person keeps one of them.
- **A file this version can't read is left alone,** whether a newer version wrote it or it is broken, and the rest of the sync
  goes on. A person can replace it with this database's copy.
- **To give a strategy to somebody else,** they are given its file. The library is for one person's databases.

### What was added from the catalogue

```sql
-- What was added from the published catalogue, with the checksum of its file then, so that what changed since can be told
-- apart. An asset list is a source, whose own checksum says the same.
CREATE TABLE catalogue_added (
    kind TEXT NOT NULL CHECK (kind IN ('STRATEGY', 'LOCATION')),
    name TEXT NOT NULL COLLATE NOCASE CHECK (length(trim(name)) > 0),
    checksum TEXT NOT NULL CHECK (length(checksum) > 0),
    PRIMARY KEY (kind, name)
) WITHOUT ROWID;
```

With the published checksum and the one of what is here now, this says whether something is the same as published, has a newer
version, was changed here, or both. Something that has no row, such as a strategy added from a file, and differs, counts as
both.

## Connections

```sql
-- One login with a provider. What it needs to log in is in the credentials file, never here.
CREATE TABLE api_connection (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    strategy_id INTEGER NOT NULL,
    name TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK (length(trim(name)) > 0),
    FOREIGN KEY (strategy_id) REFERENCES import_strategy(id) ON DELETE RESTRICT
);

CREATE INDEX idx_api_connection_strategy ON api_connection(strategy_id);

-- A person wants its downloads added without being asked each time.
CREATE TABLE api_connection_unasked (
    connection_id INTEGER PRIMARY KEY NOT NULL REFERENCES api_connection(id) ON DELETE CASCADE
);

-- A person removed it, but it has downloads, which still say which connection they came from. It isn't offered any more.
CREATE TABLE api_connection_removed (
    connection_id INTEGER PRIMARY KEY NOT NULL REFERENCES api_connection(id) ON DELETE CASCADE
);
```

The credentials file knows a connection by its name and its strategy's. If the database is lost, or made again from its files,
a connection with the same names finds its secrets.

Renaming a connection moves its secrets to the new name. Removing one forgets them. One with downloads is marked instead of
deleted, keeps its name, and comes back when a connection of that name is added for the same strategy.

## Alternatives rejected

**A table for each part of a strategy,** such as its rules and their conditions. The database could check them. But a
strategy is only ever read and written whole, and saving it to a file would mean translating it.

**Keeping the old versions.** It would show how a rule came to be. But nobody asks that of a strategy, and a saved file
answers it. For transactions, where it matters, the history is there.

**A random id in each file,** so that it can be renamed and still be recognised. The same strategy from a catalogue and from a
friend would then be two, or the id would have to be looked after by hand. A name can be seen.
