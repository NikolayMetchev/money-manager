# Changes, decisions and history

Status: **for review**. Part of the [database design](README.md).

Two questions have to be answerable about any transaction: *why does it look like this?* and *what did it look like before?*

The first needs no history. Its records and decisions are still there, and they are the reason. Only the second needs
something kept.

## The model

- A **change** is one thing that happened to the database: a source was added, removed or read again, or a person edited
  something. It says when, and on which device.
- A **decision** is something a person decided, which overrules what the sources say.
- An **earlier version** is how a transaction looked before a change altered it.

```mermaid
flowchart TD
    C1["<b>5 January</b><br/>bank.csv added"] --> V1["Created.<br/>Card and Bank: 5 January"]
    C2["<b>19 January</b><br/>card.pdf added"] --> V2["Card: 2 January"]
    C3["<b>3 February</b><br/>Edited by hand"] --> V3["Description: January card bill"]
    V1 -- "earlier version kept" --> V2
    V2 -- "earlier version kept" --> V3
```

## Schema

```sql
CREATE TABLE change (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    timestamp INTEGER NOT NULL,
    device_id INTEGER NOT NULL,
    FOREIGN KEY (device_id) REFERENCES device(id) ON DELETE RESTRICT
);

-- What a change did to a source. The latest row says whether the source is in use: it is unless that row is REMOVED.
CREATE TABLE change_source (
    change_id INTEGER NOT NULL,
    source_id INTEGER NOT NULL,
    action TEXT NOT NULL CHECK (action IN ('ADDED', 'READ_AGAIN', 'REMOVED', 'RESTORED')),
    PRIMARY KEY (change_id, source_id),
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE RESTRICT,
    FOREIGN KEY (source_id) REFERENCES source(id) ON DELETE CASCADE
);

CREATE INDEX idx_change_source_source ON change_source(source_id, change_id);

-- Something a person decided about a record. Rows are only ever added. What was decided is in one of the tables below.
CREATE TABLE decision (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    record_id INTEGER NOT NULL,
    change_id INTEGER NOT NULL,
    FOREIGN KEY (record_id) REFERENCES source_record(id) ON DELETE RESTRICT,
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_record ON decision(record_id);

CREATE TABLE decision_description (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    description TEXT NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE
);

CREATE TABLE decision_timestamp (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    timestamp INTEGER NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE
);

-- The line is really about this account.
CREATE TABLE decision_account (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    record_line_id INTEGER NOT NULL,
    account_id INTEGER NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE RESTRICT,
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE RESTRICT
);

-- The line's amount is really this.
CREATE TABLE decision_amount (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    record_line_id INTEGER NOT NULL,
    amount TEXT NOT NULL
        CHECK ((amount GLOB '[0-9]*' OR amount GLOB '-[1-9]*') AND substr(amount, 2) NOT GLOB '*[^0-9]*'),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE RESTRICT
);

-- The record and another one are the same event (1), or are not (0).
CREATE TABLE decision_same_event (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    other_record_id INTEGER NOT NULL,
    same INTEGER NOT NULL CHECK (same IN (0, 1)),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (other_record_id) REFERENCES source_record(id) ON DELETE RESTRICT
);

-- The event did not happen, or should not count.
CREATE TABLE decision_void (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    reason TEXT NOT NULL CHECK (length(trim(reason)) > 0),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE
);

-- The decision was undone. The sources are believed again.
CREATE TABLE decision_withdrawal (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    change_id INTEGER NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE RESTRICT
);

-- How a transaction looked before a change altered or deleted it: its legs, sub-legs and records, as JSON. No foreign key to
-- the transaction, which may be gone. Ids are never reused.
CREATE TABLE transaction_version (
    transaction_id INTEGER NOT NULL,
    change_id INTEGER NOT NULL,
    content TEXT NOT NULL,
    PRIMARY KEY (transaction_id, change_id),
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE RESTRICT
);
```

## Decisions

- **A decision is about a record, not a transaction.** Transactions are rebuilt and records are not, so a decision can't lose
  what it is about.
- **The latest decision wins** where two say different things about the same record. Undoing one adds a withdrawal. Nothing is
  overwritten.
- **Removing a source keeps its decisions where it can.** If another record still supports the same leg, the decision is
  made again for that record, in the same change. If none does, it stays with the removed record, and applies again if the
  source is restored.

## Earlier versions

- **Only a real difference is kept.** Creating a transaction keeps nothing, and neither does reading a source again with the
  same result.
- **They are a log, and nothing is ever calculated from them.** If one were wrong, no balance would be.
- **The account of who and why is the change's.** "19 January, card.pdf added" comes from the change and its source.

## What happens to ids

Rebuilding keeps a transaction's id wherever it can, so links and open screens stay valid:

| When | The id |
|---|---|
| It still has at least one of its records | Stays |
| Two transactions turn out to be one | The older stays. The other is gone, with an earlier version |
| One turns out to be two | Stays with its oldest record. The other gets a new one |
| It has no records left | Gone, with an earlier version |

## Removing and erasing

**Removing** a source takes its records out of use. Its transactions are rebuilt without them, and history still says that it
existed and when it went. Adding the same file again restores it.

**Erasing** also deletes its [content](content.md), for privacy. It is a separate action, and can't be undone. The source's name, its
records and the earlier versions they appear in have to go too, or the private details would still be there.

## The rest of the database

Accounts, people, categories and strategies need history too. They will point at the same `change`, so "what did this import
do?" has one answer for everything. How they keep their earlier versions is part of their own designs.

## Alternatives rejected

**Audit every table with triggers.** It needs no thought, but it records every recalculation as if it were news. What a person
did is then buried among what the app did to itself.

**Keep no earlier versions, and replay the changes instead.** Nothing extra would be stored. But replaying gives what *today's*
app makes of the old sources, not what the person saw at the time.

**Treat an edit as one more record, which outranks the rest.** It is one concept fewer. But a record says what happened, and
"these two are not the same event" doesn't. An edit also has to overrule one fact without repeating all the others.
