# Accounts and people

Status: **for review**. Part of the [database design](README.md).

An **account** is anything that money moves in or out of: a bank account, a card, cash, a shop, a tax office. A **person** can
own accounts.

There are far more accounts of shops than of our own, and most are used once or twice. So an account has to cost nothing to
create, and the few that matter must be easy to find.

## The model

Accounts and people use the same [sources](records.md) as transactions, and in the same way. What one source says about one
account is an **account record**: "called JO SAVINGS, number 20-00-00 12345678, owned by Jo Bloggs". A person has person
records.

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

- **Each fact has its own place.** A name, an identifier and an owner each say which cell of a file, or which path in a
  response, they were read from. A PDF's cell leads on to [the line of text](content.md#pdf-text) it was found on.
- **A person typing is a source too,** of kind `PERSON`. So "entered by hand" needs nothing special.
- **An account's names, identifiers and owners are those of its records.** They are stored once, where they were said. So
  "where does this number come from?" always has an answer, and can have several.

Which account a record is about is worked out again whenever sources change, from all account records together. So it never
matters which file came first. What a person typed says outright which account it is for, and an import never alters it.

## Schema

### What was said

```mermaid
erDiagram
    source ||--o{ account_record : "says"
    record_line ||--o| record_line_account_record : "is about"
    record_line_account_record }o--|| account_record : ""
    account_record ||--o{ account_record_name : "calls it"
    account_record ||--o{ account_record_identifier : "identifies it by"
    account_record_identifier }o--|| account_identifier_type : "is a"
    account_record_identifier ||--o{ account_record_identifier_cell : "was read from"
    account_record_identifier ||--o{ account_record_identifier_json_path : "was read from"
    account_record ||--o{ account_record_owner : "says who owns it"
    account_record_owner }o--|| person_record : ""
    source ||--o{ person_record : "says"
```

Names and owners have a cell or a JSON path too, and so do the facts of a person record. They are left out of the picture.

```sql
-- What a source says about one account. If it says the same thing many times, it is here once.
CREATE TABLE account_record (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    source_id INTEGER NOT NULL,
    FOREIGN KEY (source_id) REFERENCES source(id) ON DELETE CASCADE
);

CREATE INDEX idx_account_record_source ON account_record(source_id);

-- What it calls the account, in its own words. name_key is the name without differences of case and spacing.
CREATE TABLE account_record_name (
    account_record_id INTEGER NOT NULL,
    name_key TEXT NOT NULL CHECK (length(trim(name_key)) > 0),
    name TEXT NOT NULL CHECK (length(trim(name)) > 0),
    PRIMARY KEY (account_record_id, name_key),
    FOREIGN KEY (account_record_id) REFERENCES account_record(id) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_account_record_name_key ON account_record_name(name_key);

-- The cells the name was read from. Two, if a first and a last name are in two columns.
CREATE TABLE account_record_name_cell (
    account_record_id INTEGER NOT NULL,
    name_key TEXT NOT NULL,
    sheet_id INTEGER NOT NULL,
    row_index INTEGER NOT NULL,
    column_index INTEGER NOT NULL,
    PRIMARY KEY (account_record_id, name_key, sheet_id, row_index, column_index),
    FOREIGN KEY (account_record_id, name_key) REFERENCES account_record_name(account_record_id, name_key) ON DELETE CASCADE,
    FOREIGN KEY (sheet_id, row_index, column_index)
        REFERENCES sheet_cell(sheet_id, row_index, column_index) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_account_record_name_cell_cell ON account_record_name_cell(sheet_id, row_index, column_index);

-- The same for a response: "$.transactions[3].counterparty.name".
CREATE TABLE account_record_name_json_path (
    account_record_id INTEGER NOT NULL,
    name_key TEXT NOT NULL,
    request_id INTEGER NOT NULL,
    json_path TEXT NOT NULL,
    PRIMARY KEY (account_record_id, name_key, request_id, json_path),
    FOREIGN KEY (account_record_id, name_key) REFERENCES account_record_name(account_record_id, name_key) ON DELETE CASCADE,
    FOREIGN KEY (request_id) REFERENCES api_response(request_id) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_account_record_name_json_path_item ON account_record_name_json_path(request_id, json_path);

-- What an account's identifier is: 'Bank account', 'IBAN', 'Card last four', 'Monzo account id'.
CREATE TABLE account_identifier_type (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK (length(trim(name)) > 0),
    -- Whether two accounts can have the same one (1), as with a card's last four digits, or not (0).
    shareable INTEGER NOT NULL CHECK (shareable IN (0, 1))
);

-- What identifies the account, in the one form of its type.
CREATE TABLE account_record_identifier (
    account_record_id INTEGER NOT NULL,
    type_id INTEGER NOT NULL,
    value TEXT NOT NULL CHECK (length(trim(value)) > 0),
    PRIMARY KEY (account_record_id, type_id, value),
    FOREIGN KEY (account_record_id) REFERENCES account_record(id) ON DELETE CASCADE,
    FOREIGN KEY (type_id) REFERENCES account_identifier_type(id) ON DELETE RESTRICT
) WITHOUT ROWID;

CREATE INDEX idx_account_record_identifier_value ON account_record_identifier(type_id, value);

-- The cells it was read from. Two, if a sort code and an account number are in two columns.
CREATE TABLE account_record_identifier_cell (
    account_record_id INTEGER NOT NULL,
    type_id INTEGER NOT NULL,
    value TEXT NOT NULL,
    sheet_id INTEGER NOT NULL,
    row_index INTEGER NOT NULL,
    column_index INTEGER NOT NULL,
    PRIMARY KEY (account_record_id, type_id, value, sheet_id, row_index, column_index),
    FOREIGN KEY (account_record_id, type_id, value)
        REFERENCES account_record_identifier(account_record_id, type_id, value) ON DELETE CASCADE,
    FOREIGN KEY (sheet_id, row_index, column_index)
        REFERENCES sheet_cell(sheet_id, row_index, column_index) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_account_record_identifier_cell_cell ON account_record_identifier_cell(sheet_id, row_index, column_index);

CREATE TABLE account_record_identifier_json_path (
    account_record_id INTEGER NOT NULL,
    type_id INTEGER NOT NULL,
    value TEXT NOT NULL,
    request_id INTEGER NOT NULL,
    json_path TEXT NOT NULL,
    PRIMARY KEY (account_record_id, type_id, value, request_id, json_path),
    FOREIGN KEY (account_record_id, type_id, value)
        REFERENCES account_record_identifier(account_record_id, type_id, value) ON DELETE CASCADE,
    FOREIGN KEY (request_id) REFERENCES api_response(request_id) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_account_record_identifier_json_path_item ON account_record_identifier_json_path(request_id, json_path);

-- What a source says about one person, in the same way.
CREATE TABLE person_record (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    source_id INTEGER NOT NULL,
    FOREIGN KEY (source_id) REFERENCES source(id) ON DELETE CASCADE
);

CREATE INDEX idx_person_record_source ON person_record(source_id);

CREATE TABLE person_record_name (
    person_record_id INTEGER NOT NULL,
    name_key TEXT NOT NULL CHECK (length(trim(name_key)) > 0),
    name TEXT NOT NULL CHECK (length(trim(name)) > 0),
    PRIMARY KEY (person_record_id, name_key),
    FOREIGN KEY (person_record_id) REFERENCES person_record(id) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_person_record_name_key ON person_record_name(name_key);

CREATE TABLE person_record_name_cell (
    person_record_id INTEGER NOT NULL,
    name_key TEXT NOT NULL,
    sheet_id INTEGER NOT NULL,
    row_index INTEGER NOT NULL,
    column_index INTEGER NOT NULL,
    PRIMARY KEY (person_record_id, name_key, sheet_id, row_index, column_index),
    FOREIGN KEY (person_record_id, name_key) REFERENCES person_record_name(person_record_id, name_key) ON DELETE CASCADE,
    FOREIGN KEY (sheet_id, row_index, column_index)
        REFERENCES sheet_cell(sheet_id, row_index, column_index) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_person_record_name_cell_cell ON person_record_name_cell(sheet_id, row_index, column_index);

CREATE TABLE person_record_name_json_path (
    person_record_id INTEGER NOT NULL,
    name_key TEXT NOT NULL,
    request_id INTEGER NOT NULL,
    json_path TEXT NOT NULL,
    PRIMARY KEY (person_record_id, name_key, request_id, json_path),
    FOREIGN KEY (person_record_id, name_key) REFERENCES person_record_name(person_record_id, name_key) ON DELETE CASCADE,
    FOREIGN KEY (request_id) REFERENCES api_response(request_id) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_person_record_name_json_path_item ON person_record_name_json_path(request_id, json_path);

-- 'Monzo user id'. Two people never share one.
CREATE TABLE person_identifier_type (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK (length(trim(name)) > 0)
);

CREATE TABLE person_record_identifier (
    person_record_id INTEGER NOT NULL,
    type_id INTEGER NOT NULL,
    value TEXT NOT NULL CHECK (length(trim(value)) > 0),
    PRIMARY KEY (person_record_id, type_id, value),
    FOREIGN KEY (person_record_id) REFERENCES person_record(id) ON DELETE CASCADE,
    FOREIGN KEY (type_id) REFERENCES person_identifier_type(id) ON DELETE RESTRICT
) WITHOUT ROWID;

CREATE INDEX idx_person_record_identifier_value ON person_record_identifier(type_id, value);

CREATE TABLE person_record_identifier_cell (
    person_record_id INTEGER NOT NULL,
    type_id INTEGER NOT NULL,
    value TEXT NOT NULL,
    sheet_id INTEGER NOT NULL,
    row_index INTEGER NOT NULL,
    column_index INTEGER NOT NULL,
    PRIMARY KEY (person_record_id, type_id, value, sheet_id, row_index, column_index),
    FOREIGN KEY (person_record_id, type_id, value)
        REFERENCES person_record_identifier(person_record_id, type_id, value) ON DELETE CASCADE,
    FOREIGN KEY (sheet_id, row_index, column_index)
        REFERENCES sheet_cell(sheet_id, row_index, column_index) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_person_record_identifier_cell_cell ON person_record_identifier_cell(sheet_id, row_index, column_index);

CREATE TABLE person_record_identifier_json_path (
    person_record_id INTEGER NOT NULL,
    type_id INTEGER NOT NULL,
    value TEXT NOT NULL,
    request_id INTEGER NOT NULL,
    json_path TEXT NOT NULL,
    PRIMARY KEY (person_record_id, type_id, value, request_id, json_path),
    FOREIGN KEY (person_record_id, type_id, value)
        REFERENCES person_record_identifier(person_record_id, type_id, value) ON DELETE CASCADE,
    FOREIGN KEY (request_id) REFERENCES api_response(request_id) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_person_record_identifier_json_path_item ON person_record_identifier_json_path(request_id, json_path);

-- The account belongs to this person: the holder of a statement, or the friend who was paid.
CREATE TABLE account_record_owner (
    account_record_id INTEGER NOT NULL,
    person_record_id INTEGER NOT NULL,
    PRIMARY KEY (account_record_id, person_record_id),
    FOREIGN KEY (account_record_id) REFERENCES account_record(id) ON DELETE CASCADE,
    FOREIGN KEY (person_record_id) REFERENCES person_record(id) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_account_record_owner_person ON account_record_owner(person_record_id);

-- Where it says that they own it: usually where their name is.
CREATE TABLE account_record_owner_cell (
    account_record_id INTEGER NOT NULL,
    person_record_id INTEGER NOT NULL,
    sheet_id INTEGER NOT NULL,
    row_index INTEGER NOT NULL,
    column_index INTEGER NOT NULL,
    PRIMARY KEY (account_record_id, person_record_id, sheet_id, row_index, column_index),
    FOREIGN KEY (account_record_id, person_record_id)
        REFERENCES account_record_owner(account_record_id, person_record_id) ON DELETE CASCADE,
    FOREIGN KEY (sheet_id, row_index, column_index)
        REFERENCES sheet_cell(sheet_id, row_index, column_index) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_account_record_owner_cell_cell ON account_record_owner_cell(sheet_id, row_index, column_index);

CREATE TABLE account_record_owner_json_path (
    account_record_id INTEGER NOT NULL,
    person_record_id INTEGER NOT NULL,
    request_id INTEGER NOT NULL,
    json_path TEXT NOT NULL,
    PRIMARY KEY (account_record_id, person_record_id, request_id, json_path),
    FOREIGN KEY (account_record_id, person_record_id)
        REFERENCES account_record_owner(account_record_id, person_record_id) ON DELETE CASCADE,
    FOREIGN KEY (request_id) REFERENCES api_response(request_id) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_account_record_owner_json_path_item ON account_record_owner_json_path(request_id, json_path);
```

### Accounts and people

```mermaid
erDiagram
    account_record ||--o| account_record_account : "is taken to be about"
    account_record_account }o--|| account : ""
    account_record ||--o| typed_account_record : "was typed for"
    typed_account_record }o--|| account : ""
    account ||--o| account_fee_account : "has its fees in"
    account ||--o| account_location : "is in"
    decision ||--o| decision_account_name : "shows it as"
    decision ||--o| decision_account_not_name : "refuses a name"
    decision ||--o| decision_account_not_identifier : "refuses an identifier"
    decision ||--o| decision_account_not_owner : "refuses an owner"
    decision ||--o| decision_account_pattern : "knows it by a pattern"
    decision ||--o| decision_account_merge : "merges it"
    decision_account_name }o--|| account : ""
    decision_account_not_name }o--|| account : ""
    decision_account_not_identifier }o--|| account : ""
    decision_account_not_owner }o--|| account : ""
    decision_account_pattern }o--|| account : ""
    decision_account_merge }o--|| account : ""
```

```sql
CREATE TABLE account (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    -- The name it is shown by, worked out as described in "Names". Two accounts can have the same one.
    name TEXT NOT NULL CHECK (length(trim(name)) > 0)
);

-- The account we take an account record to be about. This is a conclusion.
CREATE TABLE account_record_account (
    account_record_id INTEGER PRIMARY KEY NOT NULL,
    account_id INTEGER NOT NULL,
    FOREIGN KEY (account_record_id) REFERENCES account_record(id) ON DELETE CASCADE,
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE RESTRICT
);

CREATE INDEX idx_account_record_account ON account_record_account(account_id);

-- A person typed the record, for this account. Nothing has to be worked out.
CREATE TABLE typed_account_record (
    account_record_id INTEGER PRIMARY KEY NOT NULL,
    account_id INTEGER NOT NULL,
    FOREIGN KEY (account_record_id) REFERENCES account_record(id) ON DELETE CASCADE,
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE CASCADE
);

CREATE INDEX idx_typed_account_record ON typed_account_record(account_id);

-- Where the fees charged to this account go.
CREATE TABLE account_fee_account (
    account_id INTEGER PRIMARY KEY NOT NULL,
    fee_account_id INTEGER NOT NULL,
    CHECK (account_id <> fee_account_id),
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE CASCADE,
    FOREIGN KEY (fee_account_id) REFERENCES account(id) ON DELETE RESTRICT
);

CREATE INDEX idx_account_fee_account ON account_fee_account(fee_account_id);

-- Where it is, for its business days. Without a row, it is at the database's default location.
CREATE TABLE account_location (
    account_id INTEGER PRIMARY KEY NOT NULL,
    holiday_calendar_id INTEGER NOT NULL,
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE CASCADE,
    FOREIGN KEY (holiday_calendar_id) REFERENCES holiday_calendar(id) ON DELETE RESTRICT
);
```

People have the same, and can be favourites:

```sql
CREATE TABLE person (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL CHECK (length(trim(name)) > 0)
);

CREATE TABLE person_record_person (
    person_record_id INTEGER PRIMARY KEY NOT NULL,
    person_id INTEGER NOT NULL,
    FOREIGN KEY (person_record_id) REFERENCES person_record(id) ON DELETE CASCADE,
    FOREIGN KEY (person_id) REFERENCES person(id) ON DELETE RESTRICT
);

CREATE INDEX idx_person_record_person ON person_record_person(person_id);

CREATE TABLE typed_person_record (
    person_record_id INTEGER PRIMARY KEY NOT NULL,
    person_id INTEGER NOT NULL,
    FOREIGN KEY (person_record_id) REFERENCES person_record(id) ON DELETE CASCADE,
    FOREIGN KEY (person_id) REFERENCES person(id) ON DELETE CASCADE
);

CREATE INDEX idx_typed_person_record ON typed_person_record(person_id);

-- Their accounts are what screens start with.
CREATE TABLE person_favourite (
    person_id INTEGER PRIMARY KEY NOT NULL,
    FOREIGN KEY (person_id) REFERENCES person(id) ON DELETE CASCADE
);
```

### What a person decided

Anything that overrules how the app reads the sources is a [decision](history.md#decisions), as it is for a transaction. So it
says when it was decided and on which device, it is undone by withdrawing it, and the latest wins.

```sql
-- Of the account's names, the one to show.
CREATE TABLE decision_account_name (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    account_id INTEGER NOT NULL,
    name_key TEXT NOT NULL CHECK (length(trim(name_key)) > 0),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_account_name ON decision_account_name(account_id);

-- A source says this about the account, and it is wrong.
CREATE TABLE decision_account_not_name (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    account_id INTEGER NOT NULL,
    name_key TEXT NOT NULL CHECK (length(trim(name_key)) > 0),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_account_not_name ON decision_account_not_name(account_id, name_key);

CREATE TABLE decision_account_not_identifier (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    account_id INTEGER NOT NULL,
    type_id INTEGER NOT NULL,
    value TEXT NOT NULL CHECK (length(trim(value)) > 0),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE RESTRICT,
    FOREIGN KEY (type_id) REFERENCES account_identifier_type(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_account_not_identifier ON decision_account_not_identifier(account_id, type_id, value);

CREATE TABLE decision_account_not_owner (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    account_id INTEGER NOT NULL,
    person_id INTEGER NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE RESTRICT,
    FOREIGN KEY (person_id) REFERENCES person(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_account_not_owner ON decision_account_not_owner(account_id, person_id);
CREATE INDEX idx_decision_account_not_owner_person ON decision_account_not_owner(person_id);

-- Any name like this means this account: 'AMZN MKTP .*'.
CREATE TABLE decision_account_pattern (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    account_id INTEGER NOT NULL,
    pattern TEXT NOT NULL CHECK (length(trim(pattern)) > 0),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_account_pattern ON decision_account_pattern(pattern);
CREATE INDEX idx_decision_account_pattern_account ON decision_account_pattern(account_id);

-- This account is really the other one.
CREATE TABLE decision_account_merge (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    account_id INTEGER NOT NULL,
    into_account_id INTEGER NOT NULL,
    CHECK (account_id <> into_account_id),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE RESTRICT,
    FOREIGN KEY (into_account_id) REFERENCES account(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_account_merge ON decision_account_merge(account_id);
CREATE INDEX idx_decision_account_merge_into ON decision_account_merge(into_account_id);
```

The same for a person:

```sql
CREATE TABLE decision_person_name (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    person_id INTEGER NOT NULL,
    name_key TEXT NOT NULL CHECK (length(trim(name_key)) > 0),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (person_id) REFERENCES person(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_person_name ON decision_person_name(person_id);

CREATE TABLE decision_person_not_name (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    person_id INTEGER NOT NULL,
    name_key TEXT NOT NULL CHECK (length(trim(name_key)) > 0),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (person_id) REFERENCES person(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_person_not_name ON decision_person_not_name(person_id, name_key);

CREATE TABLE decision_person_not_identifier (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    person_id INTEGER NOT NULL,
    type_id INTEGER NOT NULL,
    value TEXT NOT NULL CHECK (length(trim(value)) > 0),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (person_id) REFERENCES person(id) ON DELETE RESTRICT,
    FOREIGN KEY (type_id) REFERENCES person_identifier_type(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_person_not_identifier ON decision_person_not_identifier(person_id, type_id, value);

CREATE TABLE decision_person_merge (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    person_id INTEGER NOT NULL,
    into_person_id INTEGER NOT NULL,
    CHECK (person_id <> into_person_id),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (person_id) REFERENCES person(id) ON DELETE RESTRICT,
    FOREIGN KEY (into_person_id) REFERENCES person(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_person_merge ON decision_person_merge(person_id);
CREATE INDEX idx_decision_person_merge_into ON decision_person_merge(into_person_id);
```

A merge, or a pattern, that is in force is then:

```sql
-- SQLite takes the other columns from the row with the highest decision_id, which is the latest.
CREATE VIEW account_merge AS
SELECT account_id, into_account_id, MAX(decision_id) AS decision_id
FROM decision_account_merge
JOIN decision_in_force USING (decision_id)
GROUP BY account_id;

CREATE VIEW person_merge AS
SELECT person_id, into_person_id, MAX(decision_id) AS decision_id
FROM decision_person_merge
JOIN decision_in_force USING (decision_id)
GROUP BY person_id;

CREATE VIEW account_name_pattern AS
SELECT pattern, account_id, MAX(decision_id) AS decision_id
FROM decision_account_pattern
JOIN decision_in_force USING (decision_id)
GROUP BY pattern;
```

### An account's names, identifiers and owners

These are views of what was said, without what a person refused. So there is no second copy to keep in step. Each row says
which record it comes from, so the same identifier from three sources is three rows.

```sql
CREATE VIEW account_name AS
SELECT account_record_account.account_id, said.name_key, said.name, said.account_record_id
FROM account_record_name AS said
JOIN account_record_account USING (account_record_id)
WHERE NOT EXISTS (
    SELECT 1 FROM decision_account_not_name AS refused
    JOIN decision_in_force USING (decision_id)
    WHERE refused.account_id = account_record_account.account_id AND refused.name_key = said.name_key
);

CREATE VIEW account_identifier AS
SELECT account_record_account.account_id, said.type_id, said.value, said.account_record_id
FROM account_record_identifier AS said
JOIN account_record_account USING (account_record_id)
WHERE NOT EXISTS (
    SELECT 1 FROM decision_account_not_identifier AS refused
    JOIN decision_in_force USING (decision_id)
    WHERE refused.account_id = account_record_account.account_id
        AND refused.type_id = said.type_id AND refused.value = said.value
);

CREATE VIEW account_owner AS
SELECT account_record_account.account_id, person_record_person.person_id, said.account_record_id
FROM account_record_owner AS said
JOIN account_record_account USING (account_record_id)
JOIN person_record_person USING (person_record_id)
WHERE NOT EXISTS (
    SELECT 1 FROM decision_account_not_owner AS refused
    JOIN decision_in_force USING (decision_id)
    WHERE refused.account_id = account_record_account.account_id
        AND refused.person_id = person_record_person.person_id
);

CREATE VIEW person_name AS
SELECT person_record_person.person_id, said.name_key, said.name, said.person_record_id
FROM person_record_name AS said
JOIN person_record_person USING (person_record_id)
WHERE NOT EXISTS (
    SELECT 1 FROM decision_person_not_name AS refused
    JOIN decision_in_force USING (decision_id)
    WHERE refused.person_id = person_record_person.person_id AND refused.name_key = said.name_key
);

CREATE VIEW person_identifier AS
SELECT person_record_person.person_id, said.type_id, said.value, said.person_record_id
FROM person_record_identifier AS said
JOIN person_record_person USING (person_record_id)
WHERE NOT EXISTS (
    SELECT 1 FROM decision_person_not_identifier AS refused
    JOIN decision_in_force USING (decision_id)
    WHERE refused.person_id = person_record_person.person_id
        AND refused.type_id = said.type_id AND refused.value = said.value
);
```

So this is where each of an account's identifiers comes from:

```sql
SELECT account_identifier_type.name, account_identifier.value, source.kind, source_file.name,
       cell.row_index, sheet_column.name, path.json_path
FROM account_identifier
JOIN account_identifier_type ON account_identifier_type.id = account_identifier.type_id
JOIN account_record ON account_record.id = account_identifier.account_record_id
JOIN source ON source.id = account_record.source_id
LEFT JOIN source_file ON source_file.source_id = source.id
LEFT JOIN account_record_identifier_cell AS cell USING (account_record_id, type_id, value)
LEFT JOIN sheet_column ON sheet_column.sheet_id = cell.sheet_id AND sheet_column.column_index = cell.column_index
LEFT JOIN account_record_identifier_json_path AS path USING (account_record_id, type_id, value)
WHERE account_identifier.account_id = ?;
```

| Identifier | Source | Place |
|---|---|---|
| Bank account `GB 200000 12345678` | `bank.csv` | Row 2, column "Payee account" |
| Bank account `GB 200000 12345678` | API download of 3 March | `$.accounts[0].number` |
| Card last four `7721` | Entered by hand, 9 January | |

Details that a person types for an account or a person are [attributes](attributes.md#accounts-and-people). How a
record's account is worked out is in [recognising accounts](../import-engine/accounts.md).

## Account and person records

- **They are to accounts what a [record](records.md) is to a transaction.** The difference is that a transaction's places are
  on its lines, as each amount can come from other rows. An account has no amounts, only facts, so each fact has its own.
- **Every record line points at the record of its account,** if its source gave one. A year of one bank's statements repeats
  the same number on every row. It is stored once for each file, with the first place that gave it.
- **An account record can stand alone.** An API that lists accounts gives each one, even without any payments yet.
- **A fact without a place comes from the file as a whole,** such as from its name, or was supplied by the strategy. It still
  has its source.
- **Reading a source again replaces its account and person records.** Nothing that a person decided points at one, so they
  need no lasting id.

### What a person types

Each edit that adds a name, an identifier or an owner is a `PERSON` source with an account or person record, like a cash
purchase typed by hand. It says which account it is for, in `typed_account_record`. Taking it away again deletes it from
there.

### Sources, decisions and settings

**If a source says it, taking it away is a decision,** such as `decision_account_not_name`. The source still says it, so
deleting it would only bring it back at the next import. Adding the same name again later withdraws the refusal.

| A person | Is kept as | Because |
|---|---|---|
| Adds a name, an identifier or an owner | A source | A file could have said it |
| Refuses one, merges two accounts, chooses the name to show, adds a pattern | A decision | It overrules how sources are read |
| Sets a favourite, a location, a fee account or an attribute | Its own row | No source says otherwise, so there is nothing to overrule |

The [history](#history) says when each of them happened.

## Names

- **An account has one name that is shown, and any number that mean it.** The shown name is the one a person chose, if it
  still has it, else what its own statement calls it, else what others call it, else one that the app made up. Of several, the
  one from the newest source.
- **Renaming an account keeps its old names,** so the next file that uses one still finds it.
- **Two accounts can have one name.** Two people called Jo Bloggs each have an account. Where both are listed, the app adds
  something that tells them apart, such as the end of the account number.
- **A pattern is for names that keep changing,** such as `AMZN MKTP` followed by a code. If two patterns fit one name and mean
  different accounts, a person is asked.

A person also has one name, as it is written. It isn't split into first and last: nothing needs the parts, and splitting goes
wrong for many names.

## Owners

An account can have several owners, or none. A source can name them: the top of a statement says whose it is, and a payment to
a friend says who they are. A shop has no owner.

**A favourite is a person whose accounts matter most.** Screens that filter by owner start with the accounts of the
favourites, and the filter can be cleared or changed as usual. An account shows if any of its owners is a favourite.

**An account with a statement should have an owner,** or that filter would hide it. If the source doesn't say, the app asks
when the file is added. It lists those still without one, and any filtered screen says how many there are.

## Fees

A source says that it charged a fee, not who received it. The fee goes to the fee account of the account that was charged. If
there is none yet, the app makes one, called after it: `Binance Fees`. A person can choose another, and several accounts can
share one.

## Merging

**A merge is one decision, and nothing moves.** The merged account keeps its own names, identifiers and everything else.
Records of it are still recognised as it. Their lines then follow the merge to the other account. Transactions are then
rebuilt.

| | After a merge |
|---|---|
| Names, patterns and identifiers | Both accounts' lead to the one that stays |
| Owners | Those of both |
| Location, fee account, attributes | Those of the one that stays. Where it has none, the other's |
| In lists | Only the one that stays, with the other's names shown as also its own |

- **Undoing it withdraws the decision.** Both accounts are as they were, because neither was changed.
- **Merges can follow one another.** If A is merged into B, and B into C, A leads to C. Undoing the second leaves A in B. They
  never form a circle.
- **Two accounts that paid each other can't be merged.** The payment would be from an account to itself. The app refuses, and
  lists those payments, as the accounts may not be one after all.

People are merged in the same way. Their accounts are then owned by the one who stays.

## Coming and going

- **An account is created** when a source names one that isn't known, or by a person.
- **It goes by itself** when no record is about it any more and nothing about it came from a person. Removing a file
  therefore leaves no stray accounts.
- **Editing an account confirms it.** The names and identifiers that the person left in place are saved as typed, beside what
  the files say. If its file is later removed, the account stays, and adding the file again finds it.
- **A person can delete one** only if no other source describes it and no transaction needs it. What they typed and decided
  about it goes too, and stays in its history. Otherwise it can be merged.
- **Its id stays** for as long as any record that led to it still does, so links and open screens stay valid.

## History

**Every fact that is added or removed is a row**, whatever caused it. Editing is removing one value and adding another, in the
same [change](history.md#the-model).

```sql
-- One fact about an account, added or removed. No foreign key to the account, which may be gone. Ids are never reused.
CREATE TABLE account_history (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    change_id INTEGER NOT NULL,
    account_id INTEGER NOT NULL,
    action TEXT NOT NULL CHECK (action IN ('ADDED', 'REMOVED')),
    -- What kind of fact. The ones starting with NOT_ are a person's refusals.
    fact TEXT NOT NULL CHECK (fact IN ('SHOWN_NAME', 'NAME', 'NOT_NAME', 'PATTERN', 'IDENTIFIER', 'NOT_IDENTIFIER', 'OWNER',
        'NOT_OWNER', 'FEE_ACCOUNT', 'LOCATION', 'ATTRIBUTE', 'MERGED_INTO')),
    -- What it is called on the screen: 'Name', 'IBAN', or the attribute's own name.
    label TEXT NOT NULL,
    -- As text. For another account, a person or a location, its id.
    value TEXT NOT NULL,
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE RESTRICT
);

CREATE INDEX idx_account_history_account ON account_history(account_id, id);
CREATE INDEX idx_account_history_value ON account_history(fact, value);

-- The sources that said it, at that moment. What a person decided or set has none.
CREATE TABLE account_history_source (
    account_history_id INTEGER NOT NULL,
    source_id INTEGER NOT NULL,
    PRIMARY KEY (account_history_id, source_id),
    FOREIGN KEY (account_history_id) REFERENCES account_history(id) ON DELETE CASCADE,
    FOREIGN KEY (source_id) REFERENCES source(id) ON DELETE CASCADE
);

CREATE INDEX idx_account_history_source ON account_history_source(source_id);

CREATE TABLE person_history (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    change_id INTEGER NOT NULL,
    person_id INTEGER NOT NULL,
    action TEXT NOT NULL CHECK (action IN ('ADDED', 'REMOVED')),
    fact TEXT NOT NULL CHECK (fact IN ('SHOWN_NAME', 'NAME', 'NOT_NAME', 'IDENTIFIER', 'NOT_IDENTIFIER', 'FAVOURITE', 'ATTRIBUTE',
        'MERGED_INTO')),
    label TEXT NOT NULL,
    value TEXT NOT NULL,
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE RESTRICT
);

CREATE INDEX idx_person_history_person ON person_history(person_id, id);
CREATE INDEX idx_person_history_value ON person_history(fact, value);

CREATE TABLE person_history_source (
    person_history_id INTEGER NOT NULL,
    source_id INTEGER NOT NULL,
    PRIMARY KEY (person_history_id, source_id),
    FOREIGN KEY (person_history_id) REFERENCES person_history(id) ON DELETE CASCADE,
    FOREIGN KEY (source_id) REFERENCES source(id) ON DELETE CASCADE
);

CREATE INDEX idx_person_history_source ON person_history_source(source_id);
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

- **Everything, whoever did it.** A person's edit, a file added, read again or removed, and an account that went by itself.
- **Who did it is said by the change.** It lists the sources that it added, read again or removed. If there are none, a person
  decided or set something.
- **Both ends.** An owner is stored once, with the account, and shown in the history of the account and of the person. A merge
  is shown for both accounts.
- **From the first row to the last.** An account always has one shown name, so its history begins when that is added and ends
  when it is removed and not replaced.
- **Facts, not how many say them.** When a second source gives the same name, the name hasn't changed, so there is no new row.
  Both are listed as where it comes from.
- **Only what changed.** Importing a file again adds nothing. Nor does saving an account as it was.
- **Names as they were.** Another account or person is stored by its id, and its own history says what it was called that day,
  even if it is gone since.

Transactions of an account are not in its history. They have [their own](history.md).

### Knowing that nothing is missed

**Replaying the history of an account gives exactly the account as it is now.** So there is one test for every way of changing
an account: change it, replay, and compare. The app's integrity check does the same. A write that forgets the history can't go
unnoticed, which is more than a list of things to remember could promise.

The history is still only a log. The app never reads it to decide anything.

### Erasing

[Erasing](history.md#removing-and-erasing) a source also deletes the values that only it gave, along with the history rows
that mention them. If another source gave the same value, its history row stays, with that source in place of the erased one.
Refusals of an erased value go too.

## Rules

| # | Rule | Enforced by |
|---|---|---|
| 1 | An identifier that can't be shared is on one account only. The same goes for a person's. | Writer |
| 2 | Which account a record is about is worked out from all of them, and doesn't depend on their order. | Tests |
| 3 | An import never alters what a person typed, decided or set. | Writer |
| 4 | A typed record is taken to be about the account it was typed for, and has a `PERSON` source. | Writer |
| 5 | Merges never form a circle. | Writer |
| 6 | Two accounts in one transaction are never merged. | Writer |
| 7 | Every change to an account or a person is in its history, and replaying it gives the present. | Tests, and the integrity check |
| 8 | A line is recognised as an account at the end of its merges, never as a merged one. | Writer |

## Still to design

- **A name that means different accounts in different sources,** where neither gives an identifier. For now, each line is
  settled by a person.
- **Sharing an account in parts,** such as half each. An owner is an owner, and the whole balance counts.
- **Categories of accounts,** if any are needed, together with those of transactions.

## Alternatives rejected

**Saying only whether a source or a person gave a name.** It is one column. But it can't say which source, and "where does
this number come from?" is the first thing to ask when it is wrong.

**Tables of names and identifiers for each account, with links to where each was said.** The same text would be stored twice,
and each kind of fact would need its own links to rows and to responses.

**Refusals and merges as rows that are deleted to undo them.** It is simpler to read. But it would be a second mechanism for
what decisions already do, with its own way to undo and no date of its own.

**One place for a whole account record.** It is four tables instead of ten. But a row also holds a date, an amount and a
reference, and the app could only point at all of it. If the number were at the top of the file and the name further down, it
couldn't say which gave which.

**A separate table for shops and other payees.** The list of accounts would be short without a filter. But the same thing can
be both, such as a friend who later adds their own statement, and a leg would have to point at one of two tables.

**Merging by rewriting every reference.** Reading is simpler, as there is nothing to follow. But each table that ever names an
account must join in, and so must undoing it.

**A copy of the whole account before each change,** as [transactions](history.md#earlier-versions) have. It is less to design.
But to see how one value changed, the app would have to compare every copy, and no query could find an old value. Transactions
manage with copies because a person's edits of them are already rows.

**An audit table for each table, filled by triggers.** Nothing could be forgotten. But a trigger doesn't know why a row
changed, and the history of one account would be spread over a dozen tables.

**Finding a person's own accounts by their statements.** It would need no owner. But people also import statements for others,
and cash has no statement.
