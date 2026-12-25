# Entities: accounts, people and assets

Status: **for review**. Part of the [database design](README.md).

Accounts, people and assets are different things, but the app has to know the same about each: what it is called, what
identifies it, who says so, and what ever changed. So they share one set of tables. Each is an **entity**, and an entity has a
**kind**.

This page is what they share. What only one kind has is on its own page: [accounts and people](accounts.md), and
[assets](assets.md).

## The model

Entities use the same [sources](records.md) as transactions, and in the same way. What one source says about one entity is an
**entity record**: an account record, a person record or an asset record. One says "called JO SAVINGS, number 20-00-00
12345678, owned by Jo Bloggs". Each thing it says is a **fact**.

```mermaid
flowchart LR
    CSV["<b>bank.csv</b>, row 2"] --> D1["<b>Account record</b><br/>JO SAVINGS <i>(column 3)</i><br/>20-00-00 12345678 <i>(column 4)</i>"]
    API["<b>API download</b>"] --> D2["<b>Account record</b><br/>20-00-00 12345678 <i>($.accounts[0].number)</i><br/>owned by Jo Bloggs <i>($.accounts[0].holder)</i>"]
    P["<b>A person</b>, typing"] --> D3["<b>Account record</b><br/>Holiday fund"]
    D1 --> A["<b>Account</b>"]
    D2 --> A
    D3 --> A
    A -- "every fact added or removed" --> H["<b>History</b>"]
```

- **Each fact has its own place.** It says which cell of a file, or which path in a response, it was read from. A PDF's cell
  leads on to [the line of text](content.md#pdf-text) it was found on.
- **A person typing is a source too,** of kind `PERSON`. So "entered by hand" needs nothing special.
- **An entity's names and identifiers are those of its records.** They are stored once, where they were said. So "where does
  this number come from?" always has an answer, and can have several.

Which entity a record is about is worked out again whenever sources change, from all records together. So it never matters
which file came first. What a person typed says outright which entity it is for, and an import never alters it.

## Schema

### What was said

```mermaid
erDiagram
    source ||--o{ entity_record : "says"
    entity_record ||--o{ entity_record_fact : "states"
    entity_record_fact ||--o{ entity_record_fact_cell : "was read from"
    entity_record_fact ||--o{ entity_record_fact_json_path : "was read from"
    entity_record_fact ||--o| entity_record_name : "is a name"
    entity_record_fact ||--o| entity_record_identifier : "is an identifier"
    entity_record_identifier }o--|| entity_identifier_type : "is a"
    entity_record_fact ||--o| account_record_owner : "is an owner"
    entity_record_fact ||--o| asset_record_kind : "is a kind of asset"
    entity_record_fact ||--o| asset_record_decimals : "is a number of decimals"
```

The last three are on the pages of [accounts](accounts.md#owners-in-the-database) and [assets](assets.md#schema).

```sql
-- What a source says about one account, person or asset. If it says the same thing many times, it is here once.
CREATE TABLE entity_record (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    source_id INTEGER NOT NULL,
    kind TEXT NOT NULL CHECK (kind IN ('ACCOUNT', 'PERSON', 'ASSET')),
    FOREIGN KEY (source_id) REFERENCES source(id) ON DELETE CASCADE
);

CREATE INDEX idx_entity_record_source ON entity_record(source_id);

-- One thing the record says. What it is, is in exactly one of the tables keyed by fact_id.
CREATE TABLE entity_record_fact (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    entity_record_id INTEGER NOT NULL,
    FOREIGN KEY (entity_record_id) REFERENCES entity_record(id) ON DELETE CASCADE
);

CREATE INDEX idx_entity_record_fact_record ON entity_record_fact(entity_record_id);

-- The cells it was read from. Two, if a sort code and an account number are in two columns.
CREATE TABLE entity_record_fact_cell (
    fact_id INTEGER NOT NULL,
    sheet_id INTEGER NOT NULL,
    row_index INTEGER NOT NULL,
    column_index INTEGER NOT NULL,
    PRIMARY KEY (fact_id, sheet_id, row_index, column_index),
    FOREIGN KEY (fact_id) REFERENCES entity_record_fact(id) ON DELETE CASCADE,
    FOREIGN KEY (sheet_id, row_index, column_index)
        REFERENCES sheet_cell(sheet_id, row_index, column_index) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_entity_record_fact_cell_cell ON entity_record_fact_cell(sheet_id, row_index, column_index);

-- The same for a response: "$.transactions[3].counterparty.name".
CREATE TABLE entity_record_fact_json_path (
    fact_id INTEGER NOT NULL,
    request_id INTEGER NOT NULL,
    json_path TEXT NOT NULL,
    PRIMARY KEY (fact_id, request_id, json_path),
    FOREIGN KEY (fact_id) REFERENCES entity_record_fact(id) ON DELETE CASCADE,
    FOREIGN KEY (request_id) REFERENCES api_response(request_id) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_entity_record_fact_json_path_item ON entity_record_fact_json_path(request_id, json_path);

-- What it calls the entity, in its own words. name_key is the name without differences of case and spacing.
CREATE TABLE entity_record_name (
    fact_id INTEGER PRIMARY KEY NOT NULL,
    name_key TEXT NOT NULL CHECK (length(trim(name_key)) > 0),
    name TEXT NOT NULL CHECK (length(trim(name)) > 0),
    FOREIGN KEY (fact_id) REFERENCES entity_record_fact(id) ON DELETE CASCADE
);

CREATE INDEX idx_entity_record_name_key ON entity_record_name(name_key);

-- What an identifier is: an account's 'IBAN', a person's 'Monzo user id', an asset's 'ISIN'.
CREATE TABLE entity_identifier_type (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    kind TEXT NOT NULL CHECK (kind IN ('ACCOUNT', 'PERSON', 'ASSET')),
    name TEXT NOT NULL COLLATE NOCASE CHECK (length(trim(name)) > 0),
    -- Whether two entities can have the same one (1), as with a card's last four digits or a ticker, or not (0).
    shareable INTEGER NOT NULL CHECK (shareable IN (0, 1)),
    UNIQUE (kind, name)
);

-- What identifies the entity, in the one form of its type.
CREATE TABLE entity_record_identifier (
    fact_id INTEGER PRIMARY KEY NOT NULL,
    type_id INTEGER NOT NULL,
    value TEXT NOT NULL CHECK (length(trim(value)) > 0),
    FOREIGN KEY (fact_id) REFERENCES entity_record_fact(id) ON DELETE CASCADE,
    FOREIGN KEY (type_id) REFERENCES entity_identifier_type(id) ON DELETE RESTRICT
);

CREATE INDEX idx_entity_record_identifier_value ON entity_record_identifier(type_id, value);
```

### The entities

```mermaid
erDiagram
    entity_record ||--o| entity_record_entity : "is taken to be about"
    entity_record_entity }o--|| entity : ""
    entity_record ||--o| typed_entity_record : "was typed for"
    typed_entity_record }o--|| entity : ""
    entity ||--o| account : "is"
    entity ||--o| person : "is"
    entity ||--o| asset : "is"
    decision ||--o| decision_entity_name : "shows it as"
    decision ||--o| decision_entity_not_name : "refuses a name"
    decision ||--o| decision_entity_not_identifier : "refuses an identifier"
    decision ||--o| decision_entity_pattern : "knows it by a pattern"
    decision ||--o| decision_entity_institution_name : "knows it by a name, at one institution"
    decision ||--o| decision_entity_merge : "merges it"
    decision ||--o| decision_entity_not_same : "says two are not one"
    decision_entity_name }o--|| entity : ""
    decision_entity_not_name }o--|| entity : ""
    decision_entity_not_identifier }o--|| entity : ""
    decision_entity_pattern }o--|| entity : ""
    decision_entity_institution_name }o--|| entity : ""
    decision_entity_merge }o--|| entity : ""
    decision_entity_not_same }o--|| entity : ""
```

```sql
CREATE TABLE entity (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    kind TEXT NOT NULL CHECK (kind IN ('ACCOUNT', 'PERSON', 'ASSET')),
    -- The name it is shown by, worked out as described in "Names". Two entities can have the same one.
    name TEXT NOT NULL CHECK (length(trim(name)) > 0)
);

-- The entity we take a record to be about. This is a conclusion. Until a person settles an unclear one, it has no row.
CREATE TABLE entity_record_entity (
    entity_record_id INTEGER PRIMARY KEY NOT NULL,
    entity_id INTEGER NOT NULL,
    FOREIGN KEY (entity_record_id) REFERENCES entity_record(id) ON DELETE CASCADE,
    FOREIGN KEY (entity_id) REFERENCES entity(id) ON DELETE RESTRICT
);

CREATE INDEX idx_entity_record_entity ON entity_record_entity(entity_id);

-- A person typed the record, for this entity. Nothing has to be worked out.
CREATE TABLE typed_entity_record (
    entity_record_id INTEGER PRIMARY KEY NOT NULL,
    entity_id INTEGER NOT NULL,
    FOREIGN KEY (entity_record_id) REFERENCES entity_record(id) ON DELETE CASCADE,
    FOREIGN KEY (entity_id) REFERENCES entity(id) ON DELETE CASCADE
);

CREATE INDEX idx_typed_entity_record ON typed_entity_record(entity_id);
```

Each kind then has a table of its own, `account`, `person` and `asset`, with the same id. A leg points at an `account` and an
`asset`, so the database itself refuses a leg on a person.

### What a person decided

Anything that overrules how the app reads the sources is a [decision](history.md#decisions), as it is for a transaction. So it
says when it was decided and on which device, it is undone by withdrawing it, and the latest wins.

```sql
-- Of the entity's names, the one to show.
CREATE TABLE decision_entity_name (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    entity_id INTEGER NOT NULL,
    name_key TEXT NOT NULL CHECK (length(trim(name_key)) > 0),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (entity_id) REFERENCES entity(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_entity_name ON decision_entity_name(entity_id);

-- A source says this about the entity, and it is wrong.
CREATE TABLE decision_entity_not_name (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    entity_id INTEGER NOT NULL,
    name_key TEXT NOT NULL CHECK (length(trim(name_key)) > 0),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (entity_id) REFERENCES entity(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_entity_not_name ON decision_entity_not_name(entity_id, name_key);

CREATE TABLE decision_entity_not_identifier (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    entity_id INTEGER NOT NULL,
    type_id INTEGER NOT NULL,
    value TEXT NOT NULL CHECK (length(trim(value)) > 0),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (entity_id) REFERENCES entity(id) ON DELETE RESTRICT,
    FOREIGN KEY (type_id) REFERENCES entity_identifier_type(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_entity_not_identifier ON decision_entity_not_identifier(entity_id, type_id, value);

-- Any name like this means this entity: 'AMZN MKTP .*'.
CREATE TABLE decision_entity_pattern (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    entity_id INTEGER NOT NULL,
    pattern TEXT NOT NULL CHECK (length(trim(pattern)) > 0),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (entity_id) REFERENCES entity(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_entity_pattern ON decision_entity_pattern(pattern);
CREATE INDEX idx_decision_entity_pattern_entity ON decision_entity_pattern(entity_id);

-- In the files of this institution, this name means this entity.
CREATE TABLE decision_entity_institution_name (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    entity_id INTEGER NOT NULL,
    institution TEXT NOT NULL COLLATE NOCASE CHECK (length(trim(institution)) > 0),
    name_key TEXT NOT NULL CHECK (length(trim(name_key)) > 0),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (entity_id) REFERENCES entity(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_entity_institution_name ON decision_entity_institution_name(institution, name_key);
CREATE INDEX idx_decision_entity_institution_name_entity ON decision_entity_institution_name(entity_id);

-- This entity is really the other one, which has the same kind.
CREATE TABLE decision_entity_merge (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    entity_id INTEGER NOT NULL,
    into_entity_id INTEGER NOT NULL,
    CHECK (entity_id <> into_entity_id),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (entity_id) REFERENCES entity(id) ON DELETE RESTRICT,
    FOREIGN KEY (into_entity_id) REFERENCES entity(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_entity_merge ON decision_entity_merge(entity_id);
CREATE INDEX idx_decision_entity_merge_into ON decision_entity_merge(into_entity_id);

-- A person answered "no" to the suggestion that the two could be one. The lower id comes first, so a pair is stored one way.
CREATE TABLE decision_entity_not_same (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    entity_id INTEGER NOT NULL,
    other_entity_id INTEGER NOT NULL,
    CHECK (entity_id < other_entity_id),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (entity_id) REFERENCES entity(id) ON DELETE RESTRICT,
    FOREIGN KEY (other_entity_id) REFERENCES entity(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_entity_not_same ON decision_entity_not_same(entity_id, other_entity_id);
CREATE INDEX idx_decision_entity_not_same_other ON decision_entity_not_same(other_entity_id);
```

A merge, or a pattern, that is in force is then:

```sql
-- SQLite takes the other columns from the row with the highest decision_id, which is the latest.
CREATE VIEW entity_merge AS
SELECT entity_id, into_entity_id, MAX(decision_id) AS decision_id
FROM decision_entity_merge
JOIN decision_in_force USING (decision_id)
GROUP BY entity_id;

-- The same pattern can be used once for each kind.
CREATE VIEW entity_name_pattern AS
SELECT entity.kind, decision_entity_pattern.pattern, decision_entity_pattern.entity_id, MAX(decision_id) AS decision_id
FROM decision_entity_pattern
JOIN decision_in_force USING (decision_id)
JOIN entity ON entity.id = decision_entity_pattern.entity_id
GROUP BY entity.kind, decision_entity_pattern.pattern;
```

### Names and identifiers

These are views of what was said, without what a person refused. So there is no second copy to keep in step. Each row says
which fact it comes from, so the same identifier from three sources is three rows.

```sql
CREATE VIEW entity_name AS
SELECT entity_record_entity.entity_id, said.name_key, said.name, said.fact_id
FROM entity_record_name AS said
JOIN entity_record_fact ON entity_record_fact.id = said.fact_id
JOIN entity_record_entity USING (entity_record_id)
WHERE NOT EXISTS (
    SELECT 1 FROM decision_entity_not_name AS refused
    JOIN decision_in_force USING (decision_id)
    WHERE refused.entity_id = entity_record_entity.entity_id AND refused.name_key = said.name_key
);

CREATE VIEW entity_identifier AS
SELECT entity_record_entity.entity_id, said.type_id, said.value, said.fact_id
FROM entity_record_identifier AS said
JOIN entity_record_fact ON entity_record_fact.id = said.fact_id
JOIN entity_record_entity USING (entity_record_id)
WHERE NOT EXISTS (
    SELECT 1 FROM decision_entity_not_identifier AS refused
    JOIN decision_in_force USING (decision_id)
    WHERE refused.entity_id = entity_record_entity.entity_id
        AND refused.type_id = said.type_id AND refused.value = said.value
);
```

So this is where each of an entity's identifiers comes from:

```sql
SELECT entity_identifier_type.name, entity_identifier.value, source.kind, source_file.name,
       cell.row_index, sheet_column.name, path.json_path
FROM entity_identifier
JOIN entity_identifier_type ON entity_identifier_type.id = entity_identifier.type_id
JOIN entity_record_fact ON entity_record_fact.id = entity_identifier.fact_id
JOIN entity_record ON entity_record.id = entity_record_fact.entity_record_id
JOIN source ON source.id = entity_record.source_id
LEFT JOIN source_file ON source_file.source_id = source.id
LEFT JOIN entity_record_fact_cell AS cell USING (fact_id)
LEFT JOIN sheet_column ON sheet_column.sheet_id = cell.sheet_id AND sheet_column.column_index = cell.column_index
LEFT JOIN entity_record_fact_json_path AS path USING (fact_id)
WHERE entity_identifier.entity_id = ?;
```

| Entity | Identifier | Source | Place |
|---|---|---|---|
| Holiday fund | Bank account `GB 200000 12345678` | `bank.csv` | Row 2, column "Payee account" |
| Holiday fund | Bank account `GB 200000 12345678` | API download of 3 March | `$.accounts[0].number` |
| Holiday fund | Card last four `7721` | Entered by hand, 9 January | |
| Bitcoin | Kraken asset code `XBT` | `ledgers.csv` | Row 14, column "asset" |

Details that a person types for an entity are [attributes](attributes.md#entities). How a record's entity is worked out is in
[recognising accounts, people and assets](../import-engine/accounts.md).

## Records

- **They are to an entity what a [transaction record](records.md) is to a transaction.** The difference is that a
  transaction's places are on its lines, as each amount can come from other rows. An entity has no amounts, only facts, so
  each fact has its own.
- **Every record line points at the record of its asset, and at that of its account** if its source gave one. A year of one
  bank's statements repeats the same number on every row. It is stored once for each file, with the first place that gave it.
- **An entity record can stand alone.** An API that lists accounts gives each one, even without any payments yet.
- **A fact without a place comes from the file as a whole,** such as from its name, or was supplied by the strategy. It still
  has its source.
- **Reading a source again replaces its entity records.** Nothing that a person decided points at one, so they need no lasting
  id.

### What a person types

Each edit that adds a fact is a `PERSON` source with an entity record, like a cash purchase typed by hand. It says which
entity it is for, in `typed_entity_record`. Taking it away again deletes it from there.

### Sources, decisions and settings

**If a source says it, taking it away is a decision,** such as `decision_entity_not_name`. The source still says it, so
deleting it would only bring it back at the next import. Adding the same name again later withdraws the refusal.

| A person | Is kept as | Because |
|---|---|---|
| Adds a name, an identifier, an owner or a way to write [going through it](accounts.md#accounts-that-money-passes-through) | A source | A file could have said it |
| Refuses one, merges two entities, chooses the name to show, adds a pattern, says what a name means at one institution | A decision | It overrules how sources are read |
| Sets a favourite, a location, a fee account or an attribute | Its own row | No source says otherwise, so there is nothing to overrule |

The [history](#history) says when each of them happened.

## Names

- **An entity has one name that is shown, and any number that mean it.** The shown name is the one a person chose, if it
  still has it, else what its own statement calls it, else what others call it, else one that the app made up. Of several, the
  one from the newest source.
- **Renaming keeps the old names,** so the next file that uses one still finds it.
- **Two entities can have one name.** Two people called Jo Bloggs each have an account. Where both are listed, the app adds
  something that tells them apart, such as the end of the account number.
- **A pattern is for names that keep changing,** such as `AMZN MKTP` followed by a code. If two patterns fit one name and mean
  different entities, a person is asked.

## Merging

**A merge is one decision, and nothing moves.** The merged entity keeps its own names, identifiers and everything else.
Records of it are still recognised as it. Their lines then follow the merge to the other one. Transactions are then rebuilt.

| | After a merge |
|---|---|
| Names, patterns and identifiers | Both lead to the one that stays |
| An account's owners | Those of both |
| Accounts of a merged person | Are owned by the one who stays |
| Everything that an entity has one of, such as a location, and attributes | Those of the one that stays. Where it has none, the other's |
| In lists | Only the one that stays, with the other's names shown as also its own |

- **Undoing it withdraws the decision.** Both are as they were, because neither was changed.
- **Merges can follow one another.** If A is merged into B, and B into C, A leads to C. Undoing the second leaves A in B. They
  never form a circle.
- **Only two of one kind can be merged.**
- **Two that met in one transaction can't be merged.** A payment between two accounts would be from an account to itself, and
  a trade would be of an asset for itself. The app refuses, and lists those transactions, as they may not be one after all.

## Coming and going

- **An entity is created** when a source names one that isn't known, or by a person.
- **It goes by itself** when no record is about it any more and nothing about it came from a person. Removing a file
  therefore leaves nothing stray.
- **Editing one confirms it.** The names and identifiers that the person left in place are saved as typed, beside what the
  files say. If its file is later removed, it stays, and adding the file again finds it.
- **A person can delete one** only if no other source describes it and no transaction needs it. What they typed and decided
  about it goes too, and stays in its history. Otherwise it can be merged.
- **Its id stays** for as long as any record that led to it still does, so links and open screens stay valid.

## History

**Every fact that is added or removed is a row**, whatever caused it. Editing is removing one value and adding another, in the
same [change](history.md#the-model).

```sql
-- One fact about an entity, added or removed. No foreign key to the entity, which may be gone. Ids are never reused.
CREATE TABLE entity_history (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    change_id INTEGER NOT NULL,
    entity_id INTEGER NOT NULL,
    action TEXT NOT NULL CHECK (action IN ('ADDED', 'REMOVED')),
    -- What kind of fact. The ones starting with NOT_ are a person's refusals. The first line is for every entity, and the
    -- others are for accounts, people and assets.
    fact TEXT NOT NULL CHECK (fact IN (
        'SHOWN_NAME', 'NAME', 'NOT_NAME', 'PATTERN', 'INSTITUTION_NAME', 'IDENTIFIER', 'NOT_IDENTIFIER',
        'ATTRIBUTE', 'MERGED_INTO',
        'OWNER', 'NOT_OWNER', 'THROUGH', 'NOT_THROUGH', 'FEE_ACCOUNT', 'LOCATION',
        'FAVOURITE',
        'SHOWN_SYMBOL', 'ASSET_KIND', 'DECIMALS'
    )),
    -- What it is called on the screen: 'Name', 'IBAN', or the attribute's own name.
    label TEXT NOT NULL,
    -- As text. For another entity or a location, its id.
    value TEXT NOT NULL,
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE RESTRICT
);

CREATE INDEX idx_entity_history_entity ON entity_history(entity_id, id);
CREATE INDEX idx_entity_history_value ON entity_history(fact, value);

-- The sources that said it, at that moment. What a person decided or set has none.
CREATE TABLE entity_history_source (
    entity_history_id INTEGER NOT NULL,
    source_id INTEGER NOT NULL,
    PRIMARY KEY (entity_history_id, source_id),
    FOREIGN KEY (entity_history_id) REFERENCES entity_history(id) ON DELETE CASCADE,
    FOREIGN KEY (source_id) REFERENCES source(id) ON DELETE CASCADE
);

CREATE INDEX idx_entity_history_source ON entity_history_source(source_id);
```

### An example

| When | By | What the audit trail shows | Rows |
|---|---|---|---|
| 5 January | `bank.csv` | Created as "JO SAVINGS", with bank account `GB 200000 12345678` | Shown name, name and identifier added |
| 9 January | A person | Renamed from "JO SAVINGS" to "Holiday fund" | Shown name removed and added, name added |
| 9 January | A person | Owner Jo added | Owner added |
| 2 February | `savings.pdf` | Also called "Easy Saver" | Name added |
| 10 February | A person | Branch changed from "Leeds" to "York" | Attribute removed and added |
| 1 March | A person | Merged into "Savings" | Merged into added |
| 2 March | A person | Merge undone | Merged into removed |

### What it covers

- **Everything, whoever did it.** A person's edit, a file added, read again or removed, and an entity that went by itself.
- **Who did it is said by the change.** It lists the sources that it added, read again, removed or restored. What a person
  typed is one of them, with neither a file nor a download. If there are none, a person decided or set something.
- **Both ends.** An owner is stored once, with the account, and shown in the history of the account and of the person. A merge
  is shown for both.
- **From the first row to the last.** An entity always has one shown name, so its history begins when that is added and ends
  when it is removed and not replaced.
- **Facts, not how many say them.** When a second source gives the same name, the name hasn't changed, so there is no new row.
  Both are listed as where it comes from.
- **Only what changed.** Importing a file again adds nothing. Nor does saving an account as it was.
- **Names as they were.** Another entity is stored by its id, and its own history says what it was called that day, even if it
  is gone since.

Transactions of an account are not in its history. They have [their own](history.md).

### Knowing that nothing is missed

**Replaying the history of an entity gives exactly the entity as it is now.** So there is one test for every way of changing
one: change it, replay, and compare. The app's integrity check does the same. A write that forgets the history can't go
unnoticed, which is more than a list of things to remember could promise.

**Names, identifiers and owners are written by comparing,** not by each way of changing them. Every change ends by
comparing what the history says with what the entity has, for each source, and writes the difference: a file that is
removed or restored, a record that is read again, a name that is refused. So a row names the source that says it, or said
it. The integrity check makes the same comparison, so only a write that goes round the engine can be found by it.

The history is still only a log. The app never reads it to decide anything.

### Erasing

[Erasing](history.md#removing-and-erasing) a source also deletes the values that only it gave, along with the history rows
that mention them. If another source gave the same value, its history row stays, with that source in place of the erased one.
Refusals of an erased value go too.

## Taking names to another database

A new database knows nobody. What was typed in an old one can be saved to a file, and added to the new one **like any other
source**:

- **It holds names, identifiers, owners,** and how [money goes through](accounts.md#accounts-that-money-passes-through) an
  account, for accounts, people and assets. Entities that were merged are one entry, with the names of both.
- **It is a list of what exists, like a [catalogue](assets.md#the-catalogue).** By itself it makes no accounts. When a bank's
  file mentions one of its names or numbers, the rest of the entry is known at once.
- **Every fact from it says so,** "from names.json, row 12", and goes if the file is removed.
- **It holds no payments, decisions, categories or secrets.** But it has account numbers and the names of people, and says so
  before it is saved.
- **It is kept like a catalogue.** The file is stored whole, as `catalogue_document`, and an entry becomes records only once
  something mentions it, linked to its position by `catalogue_entry`. The two tables serve [the asset
  catalogue](assets.md#the-catalogue) and a names file alike, as one list of assets, people and accounts. An owner it names
  is known as soon as the account is.
- **What it holds is what sources and people said,** never the name an entity is shown by, which is worked out from those.

## Another kind later

A bank or an employer could be one, if the app ever has something to do with it. It needs a value in `kind`, a table for what
only it has, and its place in [recognising](../import-engine/accounts.md). Names, identifiers, places, merging and history are
then there already.

A thing that no source names, such as a setting or a strategy, isn't an entity.

## Rules

| # | Rule | Enforced by |
|---|---|---|
| 1 | An identifier that can't be shared is on one entity only. | Writer |
| 2 | Which entity a record is about is worked out from all of them, and doesn't depend on their order. | Tests |
| 3 | An import never alters what a person typed, decided or set. | Writer |
| 4 | A typed record is taken to be about the entity it was typed for, and has a `PERSON` source. | Writer |
| 5 | Merges never form a circle. | Writer |
| 6 | Two entities in one transaction are never merged. | Writer |
| 7 | Every change to an entity is in its history, and replaying it gives the present. | Tests, and the integrity check |
| 8 | A line is recognised as an entity at the end of its merges, never as a merged one. | Writer |
| 9 | A record, its entity, its identifiers' types and anything it is merged into have one kind, and the entity has a row in that kind's table. | Writer |
| 10 | A fact is in exactly one of the tables keyed by it, and a record says each thing once. | Writer |

## Alternatives rejected

**A set of tables for each kind.** Each name would say exactly what it holds, and the database itself would enforce rule 9.
But the sets are copies of one another. Every fix, screen and test would be needed three times, and they would drift apart.

**One table of facts, each with a type and a text value.** It is fewer tables still. But names need a key, an identifier a
type and an owner another record, so it would have columns that are empty for most rows, and the database could check none of
them.

**Places for each type of fact.** The fact would need no id of its own. But each type would need a table for cells and another
for JSON paths, and a new type of fact two more.

**Saying only whether a source or a person gave a name.** It is one column. But it can't say which source, and "where does
this number come from?" is the first thing to ask when it is wrong.

**Tables of names and identifiers for each entity, with links to where each was said.** The same text would be stored twice.

**Refusals and merges as rows that are deleted to undo them.** It is simpler to read. But it would be a second mechanism for
what decisions already do, with its own way to undo and no date of its own.

**One place for a whole record.** A row also holds a date, an amount and a reference, and the app could only point at all of
it. If the number were at the top of the file and the name further down, it couldn't say which gave which.

**Merging by rewriting every reference.** Reading is simpler, as there is nothing to follow. But each table that ever names an
entity must join in, and so must undoing it.

**A copy of the whole entity before each change,** as [transactions](history.md#earlier-versions) have. It is less to design.
But to see how one value changed, the app would have to compare every copy, and no query could find an old value. Transactions
manage with copies because a person's edits of them are already rows.

**An audit table for each table, filled by triggers.** Nothing could be forgotten. But a trigger doesn't know why a row
changed, and the history of one entity would be spread over a dozen tables.
