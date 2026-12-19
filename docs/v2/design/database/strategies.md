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
```

The credentials file knows a connection by its name and its strategy's. If the database is lost, or made again from its files,
a connection with the same names finds its secrets.

## Alternatives rejected

**A table for each part of a strategy,** such as its rules and their conditions. The database could check them. But a
strategy is only ever read and written whole, and saving it to a file would mean translating it.

**Keeping the old versions.** It would show how a rule came to be. But nobody asks that of a strategy, and a saved file
answers it. For transactions, where it matters, the history is there.

**A random id in each file,** so that it can be renamed and still be recognised. The same strategy from a catalogue and from a
friend would then be two, or the id would have to be looked after by hand. A name can be seen.
