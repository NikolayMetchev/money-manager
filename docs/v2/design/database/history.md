# Changes, decisions and history

Status: **for review**. Part of the [database design](README.md).

Two questions have to be answerable about any transaction: *why does it look like this?* and *what did it look like before?*

The first needs no history. Its records and decisions are still there, and they are the reason. Only the second needs
something kept.

## The model

- A **change** is one thing that happened to the database: a source was added, removed or read again, a person edited
  something, or a newer version of the app [came to other conclusions](#when-the-app-improves). It says when, and on which
  [device](folders.md#devices).
- A **decision** is something a person decided, which overrules what the sources say.
- An **earlier version** is how a transaction looked before a change altered it.

**A save that alters nothing and adds no source is no change,** as when a form is saved as it was.

**One save is one change**, however much it does. A form with a new date, a new amount and another name for the account is
one change, with one earlier version of each transaction that it altered.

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

-- What a change did to a source: a file, a download, or what a person typed. The latest row says whether the source is in use: it is unless that row is REMOVED.
CREATE TABLE change_source (
    change_id INTEGER NOT NULL,
    source_id INTEGER NOT NULL,
    action TEXT NOT NULL CHECK (action IN ('ADDED', 'READ_AGAIN', 'REMOVED', 'RESTORED')),
    PRIMARY KEY (change_id, source_id),
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE RESTRICT,
    FOREIGN KEY (source_id) REFERENCES source(id) ON DELETE CASCADE
);

CREATE INDEX idx_change_source_source ON change_source(source_id, change_id);

-- The change was a newer version of the app working everything out again: '2.3.0'. See "When the app improves".
CREATE TABLE change_app_version (
    change_id INTEGER PRIMARY KEY NOT NULL,
    version TEXT NOT NULL CHECK (length(trim(version)) > 0),
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE RESTRICT
);

-- The revision of the matching rules that the database was worked out with, from the first change on. The latest row
-- counts: a version with newer rules works everything out again once, and one with older rules only reads.
CREATE TABLE change_rules (
    change_id INTEGER PRIMARY KEY NOT NULL,
    rules INTEGER NOT NULL CHECK (rules >= 0),
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE RESTRICT
);

-- Something a person decided. Rows are only ever added. What was decided is in one of the tables below, or on the pages
-- about accounts, attributes and reconciliation.
CREATE TABLE decision (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    change_id INTEGER NOT NULL,
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE RESTRICT
);

-- The decision was undone. The sources are believed again.
CREATE TABLE decision_withdrawal (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    change_id INTEGER NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE RESTRICT
);

-- A new reading lost the target. Keep the old decision and its context for review, like a transaction_version.
CREATE TABLE decision_unpaired (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    change_id INTEGER NOT NULL,
    content TEXT NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE RESTRICT
);

-- Decisions still applicable. Of two that settle the same fact, the one with the greater age has the last word.
CREATE VIEW decision_in_force AS
SELECT decision.id AS decision_id, decision.change_id,
       coalesce(decision_carried.origin_decision_id, decision.id) AS age
FROM decision
LEFT JOIN decision_carried ON decision_carried.decision_id = decision.id
WHERE NOT EXISTS (SELECT 1 FROM decision_withdrawal WHERE decision_withdrawal.decision_id = decision.id)
  AND NOT EXISTS (SELECT 1 FROM decision_unpaired WHERE decision_unpaired.decision_id = decision.id);

-- The record that a decision is about. One about something else, such as an entity, has no row here.
CREATE TABLE decision_transaction_record (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    record_id INTEGER NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (record_id) REFERENCES transaction_record(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_transaction_record_record ON decision_transaction_record(record_id);

CREATE TABLE decision_description (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    description TEXT NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE
);

CREATE TABLE decision_timestamp (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    timestamp INTEGER NOT NULL,
    date_only INTEGER NOT NULL CHECK (date_only IN (0, 1)),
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

-- For this one fact, believe this line, even if a newer record says otherwise. VOID means believe its record about whether
-- the event happened. The line belongs to the decision's record.
CREATE TABLE decision_use_line (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    record_line_id INTEGER NOT NULL,
    fact TEXT NOT NULL CHECK (fact IN ('AMOUNT', 'DATE', 'DESCRIPTION', 'VOID')),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE RESTRICT
);

-- The record and another one are the same event (1), or are not (0). For a comparison source, the same means corresponding.
CREATE TABLE decision_same_event (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    other_record_id INTEGER NOT NULL,
    same INTEGER NOT NULL CHECK (same IN (0, 1)),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (other_record_id) REFERENCES transaction_record(id) ON DELETE RESTRICT
);

-- The event did not happen, or should not count.
CREATE TABLE decision_void (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    reason TEXT NOT NULL CHECK (length(trim(reason)) > 0),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE
);

-- Nobody knows what the difference between the amounts of the event was. It stays on Unidentified.
CREATE TABLE decision_difference_unknown (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE
);

-- The event did happen, though every record of it says otherwise.
CREATE TABLE decision_happened (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE
);

-- The line is one side of an exchange, as a person says. It takes both sides to be said.
CREATE TABLE decision_exchanged (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    record_line_id INTEGER NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE RESTRICT
);

-- The lines that are one side of a trade: as their source says, or as a person did.
CREATE VIEW exchanged_line AS
SELECT record_line_id FROM record_line_exchanged
UNION
SELECT decision_exchanged.record_line_id FROM decision_exchanged
JOIN decision_in_force ON decision_in_force.decision_id = decision_exchanged.decision_id;

-- What a typed record said after each change of it, as it was asked for, so that a change can be undone.
CREATE TABLE typed_record_content (
    source_id INTEGER NOT NULL,
    change_id INTEGER NOT NULL,
    content TEXT NOT NULL,
    PRIMARY KEY (source_id, change_id),
    FOREIGN KEY (source_id) REFERENCES source(id) ON DELETE CASCADE,
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE CASCADE
);

-- The change that made a transaction. No foreign key to the transaction, which may be gone. Ids are never reused.
CREATE TABLE transaction_made (
    transaction_id INTEGER PRIMARY KEY NOT NULL,
    change_id INTEGER NOT NULL,
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE RESTRICT
);

CREATE INDEX idx_transaction_made_change ON transaction_made(change_id);

-- The change that a change undid.
CREATE TABLE change_undo (
    change_id INTEGER PRIMARY KEY NOT NULL,
    undone_change_id INTEGER NOT NULL,
    CHECK (change_id > undone_change_id),
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE CASCADE,
    FOREIGN KEY (undone_change_id) REFERENCES change(id) ON DELETE RESTRICT
);

CREATE INDEX idx_change_undo_undone ON change_undo(undone_change_id);

-- How many of a change's sources have been erased since, by what it did to them. ERASED counts those it erased itself.
CREATE TABLE change_erased (
    change_id INTEGER NOT NULL,
    action TEXT NOT NULL CHECK (action IN ('ADDED', 'READ_AGAIN', 'REMOVED', 'RESTORED', 'ERASED')),
    sources INTEGER NOT NULL CHECK (sources > 0),
    PRIMARY KEY (change_id, action),
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE CASCADE
);

-- The accounts of the payments that a change altered, before and after it. An account may be gone.
CREATE TABLE change_account (
    account_id INTEGER NOT NULL,
    change_id INTEGER NOT NULL,
    PRIMARY KEY (account_id, change_id),
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_change_account_change ON change_account(change_id);

-- A decision that says again what a withdrawn one said. Writing the row copies all that it said (a trigger).
CREATE TABLE decision_again (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    of_decision_id INTEGER NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (of_decision_id) REFERENCES decision(id) ON DELETE CASCADE
);

CREATE INDEX idx_decision_again_of ON decision_again(of_decision_id);

-- A decision made again for another record when the source of its own was removed. The origin is the one that was
-- decided, never a copy.
CREATE TABLE decision_carried (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    origin_decision_id INTEGER NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (origin_decision_id) REFERENCES decision(id) ON DELETE CASCADE
);

CREATE INDEX idx_decision_carried_origin ON decision_carried(origin_decision_id);

-- How a transaction looked before a change altered or deleted it: its legs, sub-legs, attributes, category, refunds and
-- records, as JSON. No foreign key to the transaction, which may be gone. Ids are never reused.
CREATE TABLE transaction_version (
    transaction_id INTEGER NOT NULL,
    change_id INTEGER NOT NULL,
    content TEXT NOT NULL,
    PRIMARY KEY (transaction_id, change_id),
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE RESTRICT
);
```

## Decisions

The decisions about [attributes](attributes.md#schema), [categories](categories.md#schema) and
[refunds](transactions.md#refunds), about [accounts, people and
assets](entities.md#what-a-person-decided), and those that [reconciliation](reconciliation.md) needs, are on their own pages.

- **A decision is about a record, an entity or an account of a comparison, never a transaction.** Transactions are
  rebuilt. A [new reading](../import-engine/batch.md#importing-the-same-file-again) keeps ids where it can.
- **The latest decision wins** where two settle the same fact differently, even if they are about different records of one
  transaction. Undoing one adds a withdrawal. Nothing is overwritten.
- **Removing a source keeps its decisions where it can.** If another record still supports the same leg, the decision is
  made again for that record, in the same change. If none does, it stays with the removed record, and applies again if the
  source is restored. The new decision remembers which one it says again, and **is as old as that one,** so it
  replaces nothing that was said since. [Undoing](#undoing-a-change) the change that made that one takes both back.

### When a reading loses a target

A corrected strategy can drop just one line. Deleting it would violate the foreign key from an amount
correction. Reusing its id for the next line would silently correct the wrong amount.

Before deleting an unpaired record or line, move each affected decision's details, including **both** ends
of a link, to `decision_unpaired` in the same transaction. Store the original values, target ids, source ids
and places as JSON. Remove the old detail and target rows that refer to live data. Keep the decision id,
original change and any withdrawal. Only one representation may exist for a decision.

Show unwithdrawn cases in the report and To do. A person can withdraw one or apply it to a chosen target
as a new decision and withdraw the old one together. The targets offered are records of the same source: with the same
amounts first, then the nearest in date, then in the same words. Ordinary source removal needs none of this because it
keeps the records.

When [erasing](#removing-and-erasing) a source, withdraw every still-unwithdrawn decision whose snapshot
mentions it, then delete those snapshots in the same transaction. Keep existing withdrawals. Otherwise,
deleting a snapshot alone would put a decision with no details back into `decision_in_force`.

### Correcting a value

**A correction changes no record.** It holds the right value by itself, and the transaction is worked out from the records and
the decisions together:

```mermaid
flowchart LR
    R1["<b>Record</b><br/>Bank.csv: −649"] --> T["<b>Transaction</b><br/>Bank −640"]
    R2["<b>Record</b><br/>Bank.pdf: −649"] --> T
    D["<b>Decision</b><br/>this is really −640"] -. "is about" .-> R1
    D -- "has the last word" --> T
```

It still has to be about something that lasts, and that is a record:

- **It is about the one whose value was shown,** as that is what the person corrected. It holds for the whole leg, whichever
  of its records it is about.
- **If that record turns out to be another event,** the correction goes with it.
- **A leg that is a sum** of [several fills](../import-engine/matching.md#one-trade-or-several-fills), with no line for the
  sum, has nothing to correct by itself. The fills are corrected.

**Both sides of a payment are corrected together.** If £50.00 from the bank to Savings was really £47.30, that is true of
both. So it is one edit, stored as a decision for each of the two legs, in one change. With more than two legs a person
changes each, and can only save when the transaction [adds up](transactions.md#rules). A side that is
[worked out](records.md#2-work-out-the-legs), such as one on Unidentified, follows by itself.

**An account and a currency are corrected the same way.** What a person says about one amount holds for every record's
amount of the event that said the same account, currency and direction. So one decision is enough however many records
report it. An account can't be corrected to "nobody knows".

**Matching knows about it.** A corrected amount or date can show that two records are one event. How it is used is in
[matching](../import-engine/matching.md#corrected-values).

### Choosing which record to believe

When records disagree, [the newest wins](records.md#when-records-disagree). A person can choose an older one instead, one fact
at a time: the older description, say, with the newer amount.

- **The decision points at the record, and copies nothing.** The app can then say "amount from January.csv, chosen by you". If
  that source is read again and corrected, the corrected value is used.
- **Typing a value is for when every record is wrong.** That is `decision_amount`, `decision_timestamp` or
  `decision_description`.
- **If the chosen record is removed,** the decision moves only to a record that gives the same value. If there is none, the
  newest record wins until the source is restored.

**Newer evidence doesn't overturn a decision, but it is shown.** Suppose a person kept £50.00, and a record added afterwards
says £47.30. The leg stays at £50.00, and the transaction is flagged: "a newer record says £47.30". Deciding again, either
way, clears the flag. Nothing is stored for it: a transaction is flagged when a record added or read again since the decision
gives a different value for the same fact, and its source is newer than the one the decision relied on. This applies to typed
values too, where any source added since counts.

## Earlier versions

- **Only a real difference is kept.** Creating a transaction keeps only which change made it. Reading a source again with the
  same result keeps nothing. Versions are compared at the end of a change, so what it altered and put back leaves none.
- **They are complete.** Each has the date, description, legs with their parts and how a leg was worked out, the attributes,
  category, refunds and records.
- **They are a log, and nothing is ever calculated from them.** If one were wrong, no balance would be.
- **The account of who and why is the change's.** "19 January, card.pdf added" comes from the change and its source.

## Undoing a change

**A whole change is undone by one request**, which is a change itself. Nothing is taken out of the history, and `change_undo`
says what it undid.

- Its decisions that are still in force are withdrawn, and those that it withdrew are decided again, as new decisions.
- A decision of it that the removal of a source made again for another record goes with it. Such a copy is as old as the
  original: it isn't a later change of the fact.
- A source it added or restored is removed, and one it removed is restored. This holds for what a person typed too, as that
  is a source.
- A typed record that it changed is changed back to what it said before.
- A name, identifier or owner that a person took away is typed again.
- An account or person that it created goes, unless something needs it by now.
- A category it made, renamed, moved, removed or restored is as before, unless something needs a new one by now.

**It reverses only what is still as that change left it.** A later change of the same fact wins: a source that was removed
or restored since, another description, a setting that was changed again. Each is listed with the change that replaced it.

**It is refused where there is nothing to go back to:** nothing is left of it, reading a file again replaced what was read
before, a newer version of the app replaced its rules, a source was erased, or something was deleted that nothing used. An
account that a file tidied up as it was added wasn't deleted by anyone, so it doesn't stop the file being removed.
A decision that [lost its target](#when-a-reading-loses-a-target) is kept: undoing what made it again withdraws the new one,
and the old one waits as it did.

## When the app improves

A newer version may match better. No file was added and nobody decided anything, and still some transactions come out
differently. The cause is then the version, and history says "Money Manager 2.3.0 worked these out again".

- **It happens once,** when a database is first opened for writing with a version whose rules differ. Accounts are
  [recognised](../import-engine/accounts.md) again, then all records are [matched](../import-engine/matching.md) again, as
  one change.
- **A person sees the [report](../import-engine/README.md#the-report) first,** as for a file. Until they accept it, the
  database can be read and not changed. Otherwise the next file would bring both at once, and nobody could tell them apart.
- **If nothing comes out differently,** nobody is asked.
- **Never backwards.** An older version that opens the database later doesn't undo it. It can read the database, and has to be
  updated before it can change anything.
- **Decisions still hold,** so whatever a person settled stays.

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
existed and when it went. Explicitly adding the same file restores it.
A [folder scan](folders.md#looking-through-a-folder) leaves it removed.

**Erasing** also deletes its [content](content.md), for privacy. It is a separate action, and can't be undone. The source's
name, its records and the earlier versions they appear in have to go too, or the private details would still be there. The
changes that did something to it keep how many sources there were, in `change_erased`.

## The rest of the database

[Accounts, people and assets](entities.md#history) have a history of each fact that was added or removed.
[Categories](categories.md#changing-the-tree) keep what each change did to them, and an [order's](orders.md#how-it-works) older records
are its history. [Strategies](strategies.md#no-history) have none. Everything points at the same `change`, so "what did this
import do?" has one answer for all of it.

## Knowing that something changed

A copy of the database in the cloud has to be compared with the one here. The latest `change` isn't enough for that, as
[strategies](strategies.md#no-history) and some settings are edited without one.

```sql
-- A random value that the app replaces once per transaction that changes rows. Always one row.
CREATE TABLE database_mark (
    id INTEGER PRIMARY KEY NOT NULL CHECK (id = 1),
    mark TEXT NOT NULL CHECK (length(mark) >= 32)
);
```

A second mark changes only with what sources said about records: it is what tells whether [what was read of
them](../import-engine/README.md#matching-everything-or-only-what-changed) and is still in memory holds. Triggers change it,
so that no way of writing can forget to, another program's included. Edits and decisions leave it as it is.

```sql
-- A random value that every write of what sources said about records replaces. Always one row.
CREATE TABLE source_mark (
    id INTEGER PRIMARY KEY NOT NULL CHECK (id = 1),
    mark TEXT NOT NULL CHECK (length(mark) >= 32)
);
```

Each device remembers the mark that it last uploaded or downloaded, outside the database:

| The mark here | The mark in the cloud | So |
|---|---|---|
| Is the remembered one | Is too | Nothing to do |
| Differs | Is the remembered one | Upload |
| Is the remembered one | Differs | Download |
| Differs | Differs | Both changed, and a person chooses |

**It is random, and not a counter.** Two copies that were each edited once would have the same count. The engine is the only
writer, so there is one place that renews it, together with whatever was written.

### The copy in the cloud

The database is compacted, compressed and encrypted, and kept as one file in a folder that version 1 doesn't use.
**The mark is in the file's name,** so comparing needs no download, and the name can't disagree with the content, as the
two are written together. So are the time and the name of the device that uploaded it, by which a person tells two apart.

**No file is written over.** A cloud such as Google Drive can't write a file on condition that nobody changed it, so a check
before an upload would leave a gap in which another device's upload is lost. An upload therefore adds a file, named for
its mark and for those it replaces, and then deletes those. Two devices that upload at once leave two files, which the next
look sees: a person chooses. A replaced file that couldn't be deleted is known by its name, and not counted.

- **Equal marks mean nothing to do,** whatever the device remembers.
- **A newer copy locks the database:** everything can be read and nothing changed. The device remembers that it saw one,
  so the lock also holds after a restart and without a network.
- **Downloading replaces the database as a whole,** or leaves it as it was.
- **The database is only deleted here when the cloud has it as it is,** or a person said to lose what only it has.
- **A copy that loses is set aside,** as a database of its own on this device, before it is replaced here or deleted in the
  cloud.

## Alternatives rejected

**Audit every table with triggers.** It needs no thought, but it records every recalculation as if it were news. What a person
did is then buried among what the app did to itself.

**Keep no earlier versions, and replay the changes instead.** Nothing extra would be stored. But replaying gives what
*today's* app makes of the old sources, not what the person saw at the time.

**Treat an edit as one more record, which outranks the rest.** It is one concept fewer. But a record says what happened, and
"these two are not the same event" doesn't. An edit also has to overrule one fact without repeating all the others.
