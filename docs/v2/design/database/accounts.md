# Accounts and people

Status: **for review**. Part of the [database design](README.md).

An **account** is anything that money moves in or out of: a bank account, a card, cash, a shop, a tax office. A **person** can
own accounts.

There are far more accounts of shops than of our own, and most are used once or twice. So an account has to cost nothing to
create, and the few that matter must be easy to find.

## The model

```mermaid
flowchart LR
    S["<b>Sources</b><br/>say what they call it"] --> F["<b>Facts about an account</b><br/>names, identifiers, owners"]
    P["<b>A person</b><br/>adds, corrects, refuses"] --> F
    F --> R["<b>Recognising</b><br/>which account a line is about"]
    F -- "every fact added or removed" --> H["<b>History</b>"]
```

**Each fact says who gave it.**

- **From a source:** worked out again whenever sources change, from all the lines about the account together. So it never
  matters which file came first.
- **From a person:** never altered by an import.

**A person can also say no.** If a source keeps calling this account "Savings" and that is wrong, deleting the name would only
bring it back. So the refusal is stored, with `applies` = 0. A person's word about a fact stands above a source's.

## Schema

```mermaid
erDiagram
    account ||--o{ account_name : "is called"
    account ||--o{ account_name_pattern : "is called something like"
    account ||--o{ account_identifier : "is identified by"
    account_identifier }o--|| account_identifier_type : "is a"
    account ||--o{ account_owner : "belongs to"
    account_owner }o--|| person : ""
    account ||--o| account_fee_account : "has its fees in"
    account ||--o| account_location : "is in"
    account ||--o| account_merge : "is really"
    person ||--o{ person_name : "is called"
    person ||--o{ person_identifier : "is identified by"
    person_identifier }o--|| person_identifier_type : "is a"
    person ||--o| person_favourite : "is a favourite"
    person ||--o| person_merge : "is really"
```

```sql
CREATE TABLE account (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    -- The name it is shown by. Two accounts can have the same one.
    name TEXT NOT NULL CHECK (length(trim(name)) > 0),
    -- Who chose that name. APP: the app made the account, such as Unidentified or 'Binance Fees'.
    named_by TEXT NOT NULL CHECK (named_by IN ('SOURCE', 'PERSON', 'APP'))
);

-- A name that means this account. name_key is the name without differences of case and spacing.
CREATE TABLE account_name (
    account_id INTEGER NOT NULL,
    name_key TEXT NOT NULL CHECK (length(trim(name_key)) > 0),
    name TEXT NOT NULL CHECK (length(trim(name)) > 0),
    given_by TEXT NOT NULL CHECK (given_by IN ('SOURCE', 'PERSON')),
    -- 0: a person said that it does not mean this account.
    applies INTEGER NOT NULL CHECK (applies IN (0, 1)),
    PRIMARY KEY (account_id, name_key),
    CHECK (applies = 1 OR given_by = 'PERSON'),
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_account_name_key ON account_name(name_key);

-- A person said that any name like this means this account: 'AMZN MKTP .*'.
CREATE TABLE account_name_pattern (
    pattern TEXT PRIMARY KEY NOT NULL CHECK (length(trim(pattern)) > 0),
    account_id INTEGER NOT NULL,
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_account_name_pattern_account ON account_name_pattern(account_id);

CREATE TABLE account_identifier (
    account_id INTEGER NOT NULL,
    type_id INTEGER NOT NULL,
    value TEXT NOT NULL CHECK (length(trim(value)) > 0),
    given_by TEXT NOT NULL CHECK (given_by IN ('SOURCE', 'PERSON')),
    applies INTEGER NOT NULL CHECK (applies IN (0, 1)),
    PRIMARY KEY (account_id, type_id, value),
    CHECK (applies = 1 OR given_by = 'PERSON'),
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE CASCADE,
    FOREIGN KEY (type_id) REFERENCES account_identifier_type(id) ON DELETE RESTRICT
) WITHOUT ROWID;

CREATE INDEX idx_account_identifier_value ON account_identifier(type_id, value);

CREATE TABLE account_owner (
    account_id INTEGER NOT NULL,
    person_id INTEGER NOT NULL,
    given_by TEXT NOT NULL CHECK (given_by IN ('SOURCE', 'PERSON')),
    applies INTEGER NOT NULL CHECK (applies IN (0, 1)),
    PRIMARY KEY (account_id, person_id),
    CHECK (applies = 1 OR given_by = 'PERSON'),
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE CASCADE,
    FOREIGN KEY (person_id) REFERENCES person(id) ON DELETE RESTRICT
) WITHOUT ROWID;

CREATE INDEX idx_account_owner_person ON account_owner(person_id);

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

-- A person said that this account is really the other one.
CREATE TABLE account_merge (
    account_id INTEGER PRIMARY KEY NOT NULL,
    into_account_id INTEGER NOT NULL,
    CHECK (account_id <> into_account_id),
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE RESTRICT,
    FOREIGN KEY (into_account_id) REFERENCES account(id) ON DELETE RESTRICT
);

CREATE INDEX idx_account_merge_into ON account_merge(into_account_id);

CREATE TABLE person (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL CHECK (length(trim(name)) > 0),
    named_by TEXT NOT NULL CHECK (named_by IN ('SOURCE', 'PERSON'))
);

CREATE TABLE person_name (
    person_id INTEGER NOT NULL,
    name_key TEXT NOT NULL CHECK (length(trim(name_key)) > 0),
    name TEXT NOT NULL CHECK (length(trim(name)) > 0),
    given_by TEXT NOT NULL CHECK (given_by IN ('SOURCE', 'PERSON')),
    applies INTEGER NOT NULL CHECK (applies IN (0, 1)),
    PRIMARY KEY (person_id, name_key),
    CHECK (applies = 1 OR given_by = 'PERSON'),
    FOREIGN KEY (person_id) REFERENCES person(id) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_person_name_key ON person_name(name_key);

-- 'Monzo user id'. Two people never share one.
CREATE TABLE person_identifier_type (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK (length(trim(name)) > 0)
);

CREATE TABLE person_identifier (
    person_id INTEGER NOT NULL,
    type_id INTEGER NOT NULL,
    value TEXT NOT NULL CHECK (length(trim(value)) > 0),
    given_by TEXT NOT NULL CHECK (given_by IN ('SOURCE', 'PERSON')),
    applies INTEGER NOT NULL CHECK (applies IN (0, 1)),
    PRIMARY KEY (person_id, type_id, value),
    CHECK (applies = 1 OR given_by = 'PERSON'),
    FOREIGN KEY (person_id) REFERENCES person(id) ON DELETE CASCADE,
    FOREIGN KEY (type_id) REFERENCES person_identifier_type(id) ON DELETE RESTRICT
) WITHOUT ROWID;

CREATE INDEX idx_person_identifier_value ON person_identifier(type_id, value);

-- Their accounts are what screens start with.
CREATE TABLE person_favourite (
    person_id INTEGER PRIMARY KEY NOT NULL,
    FOREIGN KEY (person_id) REFERENCES person(id) ON DELETE CASCADE
);

CREATE TABLE person_merge (
    person_id INTEGER PRIMARY KEY NOT NULL,
    into_person_id INTEGER NOT NULL,
    CHECK (person_id <> into_person_id),
    FOREIGN KEY (person_id) REFERENCES person(id) ON DELETE RESTRICT,
    FOREIGN KEY (into_person_id) REFERENCES person(id) ON DELETE RESTRICT
);

CREATE INDEX idx_person_merge_into ON person_merge(into_person_id);
```

Details that a person types for an account or a person are [attributes](attributes.md#accounts-and-people). How a line's
account is worked out from all this is in [recognising accounts](../import-engine/accounts.md).

## Names

- **An account has one name that is shown, and any number that mean it.** The shown name is the one a person chose, else what
  its own statement calls it, else what others call it. Of several, the newest.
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

**A merge is one row, and nothing moves.** The merged account keeps its own names, identifiers and everything else. Lines that
name it are still recognised as it, then follow the merge to the other account. Transactions are then rebuilt.

| | After a merge |
|---|---|
| Names, patterns and identifiers | Both accounts' lead to the one that stays |
| Owners | Those of both |
| Location, fee account, attributes | Those of the one that stays. Where it has none, the other's |
| In lists | Only the one that stays, with the other's names shown as also its own |

- **Undoing it deletes the row.** Both accounts are as they were, because neither was changed.
- **Merges can follow one another.** If A is merged into B, and B into C, A leads to C. Undoing the second leaves A in B. They
  never form a circle.
- **Two accounts that paid each other can't be merged.** The payment would be from an account to itself. The app refuses, and
  lists those payments, as the accounts may not be one after all.

People are merged in the same way. Their accounts are then owned by the one who stays.

## Coming and going

- **An account is created** when a source names one that isn't known, or by a person.
- **It goes by itself** when no line names it any more and nothing about it came from a person. Removing a file therefore
  leaves no stray accounts.
- **Editing an account confirms it.** The names and identifiers that it has at that moment count as given by the person from
  then on. If its file is later removed, the account stays, and adding the file again finds it.
- **A person can delete one** only if no line or transaction needs it. Otherwise it can be merged.
- **Its id stays** for as long as any line that led to it still does, so links and open screens stay valid.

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
    cause TEXT NOT NULL CHECK (cause IN ('SOURCE', 'PERSON', 'APP')),
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE RESTRICT
);

CREATE INDEX idx_account_history_account ON account_history(account_id, id);
CREATE INDEX idx_account_history_value ON account_history(fact, value);

-- The source that caused it.
CREATE TABLE account_history_source (
    account_history_id INTEGER PRIMARY KEY NOT NULL,
    source_id INTEGER NOT NULL,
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
    cause TEXT NOT NULL CHECK (cause IN ('SOURCE', 'PERSON', 'APP')),
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE RESTRICT
);

CREATE INDEX idx_person_history_person ON person_history(person_id, id);
CREATE INDEX idx_person_history_value ON person_history(fact, value);

CREATE TABLE person_history_source (
    person_history_id INTEGER PRIMARY KEY NOT NULL,
    source_id INTEGER NOT NULL,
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
  The cause is that of the whole change: what the engine then works out because of a person's edit has that person's edit as
  its cause.
- **Both ends.** An owner is stored once, with the account, and shown in the history of the account and of the person. A merge
  is shown for both accounts.
- **From the first row to the last.** An account always has one shown name, so its history begins when that is added and ends
  when it is removed and not replaced.
- **Facts, not who vouches for them.** When a person confirms a name that a source gave, the name hasn't changed, so there is
  no new row.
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

## Rules

| # | Rule | Enforced by |
|---|---|---|
| 1 | An identifier that can't be shared applies to one account only. The same goes for a person's. | Writer |
| 2 | What a source gives is worked out from all lines, and doesn't depend on their order. | Tests |
| 3 | An import never alters what a person gave. | Writer |
| 4 | Merges never form a circle. | Writer |
| 5 | Two accounts in one transaction are never merged. | Writer |
| 6 | Every change to an account or a person is in its history, and replaying it gives the present. | Tests, and the integrity check |
| 7 | A line is recognised as an account at the end of its merges, never as a merged one. | Writer |

## Still to design

- **A name that means different accounts in different sources,** where neither gives an identifier. For now, each line is
  settled by a person.
- **Sharing an account in parts,** such as half each. An owner is an owner, and the whole balance counts.
- **Categories of accounts,** if any are needed, together with those of transactions.

## Alternatives rejected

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
