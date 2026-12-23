# Accounts and people

Status: **for review**. Part of the [database design](README.md).

An **account** is anything that money moves in or out of: a bank account, a card, cash, a shop, a tax office. A pension, a
loan and a mortgage are [accounts too](assets.md#an-asset-or-an-account). A **person** can own accounts.

Both are [entities](entities.md). Their names, identifiers, sources, merging and history are described there. This page is
about what only they have.

There are far more accounts of shops than of our own, and most are used once or twice. So an account has to cost nothing to
create, and the few that matter must be easy to find.

## Schema

```mermaid
erDiagram
    entity ||--o| account : "is"
    entity ||--o| person : "is"
    account ||--o| account_fee_account : "has its fees in"
    account ||--o| account_location : "is in"
    person ||--o| person_favourite : "is a favourite"
    entity_record_fact ||--o| account_record_owner : "says who owns it"
    account_record_owner }o--|| entity_record : "a person record"
    entity_record_fact ||--o| account_record_through : "says how others write it"
    record_line ||--o{ record_line_through : "passes through"
    record_line_through }o--|| account : ""
    decision ||--o| decision_account_not_owner : "refuses an owner"
    decision_account_not_owner }o--|| account : ""
    decision_account_not_owner }o--|| person : ""
    decision ||--o| decision_account_not_through : "refuses a way through"
    decision_account_not_through }o--|| account : ""
```

```sql
-- An entity of kind ACCOUNT. What has accounts, such as a leg, points here, so it can't be given a person.
CREATE TABLE account (
    id INTEGER PRIMARY KEY NOT NULL,
    FOREIGN KEY (id) REFERENCES entity(id) ON DELETE CASCADE
);

-- Where the fees charged to this account go.
CREATE TABLE account_fee_account (
    account_id INTEGER PRIMARY KEY NOT NULL,
    fee_account_id INTEGER NOT NULL,
    CHECK (account_id <> fee_account_id),
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE CASCADE,
    FOREIGN KEY (fee_account_id) REFERENCES account(id) ON DELETE RESTRICT
);

CREATE INDEX idx_account_fee_account ON account_fee_account(fee_account_id);

-- A location: a place with the days on which it rests.
CREATE TABLE holiday_calendar (
    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
    name TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK (length(trim(name)) > 0),
    time_zone TEXT NOT NULL CHECK (length(trim(time_zone)) > 0)
);

CREATE TABLE holiday (
    calendar_id INTEGER NOT NULL REFERENCES holiday_calendar(id) ON DELETE CASCADE,
    date TEXT NOT NULL,
    PRIMARY KEY (calendar_id, date)
);

CREATE TABLE holiday_calendar_weekend (
    calendar_id INTEGER NOT NULL REFERENCES holiday_calendar(id) ON DELETE CASCADE,
    -- The ISO number of a day of the week on which the place rests: 1 is Monday.
    day INTEGER NOT NULL CHECK (day BETWEEN 1 AND 7),
    PRIMARY KEY (calendar_id, day)
) WITHOUT ROWID;

-- Where it is, for its business days. Without a row, it is at the database's default location.
CREATE TABLE account_location (
    account_id INTEGER PRIMARY KEY NOT NULL,
    holiday_calendar_id INTEGER NOT NULL,
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE CASCADE,
    FOREIGN KEY (holiday_calendar_id) REFERENCES holiday_calendar(id) ON DELETE RESTRICT
);

-- An entity of kind PERSON.
CREATE TABLE person (
    id INTEGER PRIMARY KEY NOT NULL,
    FOREIGN KEY (id) REFERENCES entity(id) ON DELETE CASCADE
);

-- Their accounts are what screens start with.
CREATE TABLE person_favourite (
    person_id INTEGER PRIMARY KEY NOT NULL,
    FOREIGN KEY (person_id) REFERENCES person(id) ON DELETE CASCADE
);
```

### Owners in the database

```sql
-- The fact's account belongs to this person: the holder of a statement, or the friend who was paid. Its place is usually
-- where their name is.
CREATE TABLE account_record_owner (
    fact_id INTEGER PRIMARY KEY NOT NULL,
    person_record_id INTEGER NOT NULL,
    FOREIGN KEY (fact_id) REFERENCES entity_record_fact(id) ON DELETE CASCADE,
    FOREIGN KEY (person_record_id) REFERENCES entity_record(id) ON DELETE CASCADE
);

CREATE INDEX idx_account_record_owner_person ON account_record_owner(person_record_id);

-- A source says that they own it, and it is wrong.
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

CREATE VIEW account_owner AS
SELECT owned.entity_id AS account_id, owner.entity_id AS person_id, said.fact_id
FROM account_record_owner AS said
JOIN entity_record_fact ON entity_record_fact.id = said.fact_id
JOIN entity_record_entity AS owned ON owned.entity_record_id = entity_record_fact.entity_record_id
JOIN entity_record_entity AS owner ON owner.entity_record_id = said.person_record_id
WHERE NOT EXISTS (
    SELECT 1 FROM decision_account_not_owner AS refused
    JOIN decision_in_force USING (decision_id)
    WHERE refused.account_id = owned.entity_id AND refused.person_id = owner.entity_id
);
```

### Accounts on the way in the database

```sql
-- How others write that money goes through the fact's account to somebody else, whom the pattern's first group names:
-- 'PAYPAL \*(.+)'.
CREATE TABLE account_record_through (
    fact_id INTEGER PRIMARY KEY NOT NULL,
    pattern TEXT NOT NULL CHECK (length(trim(pattern)) > 0),
    FOREIGN KEY (fact_id) REFERENCES entity_record_fact(id) ON DELETE CASCADE
);

-- A source says that money is written going through the account like this, and it is wrong.
CREATE TABLE decision_account_not_through (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    account_id INTEGER NOT NULL,
    pattern TEXT NOT NULL CHECK (length(trim(pattern)) > 0),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_account_not_through ON decision_account_not_through(account_id, pattern);

CREATE VIEW account_through AS
SELECT entity_record_entity.entity_id AS account_id, said.pattern, said.fact_id
FROM account_record_through AS said
JOIN entity_record_fact ON entity_record_fact.id = said.fact_id
JOIN entity_record_entity USING (entity_record_id)
WHERE NOT EXISTS (
    SELECT 1 FROM decision_account_not_through AS refused
    JOIN decision_in_force USING (decision_id)
    WHERE refused.account_id = entity_record_entity.entity_id AND refused.pattern = said.pattern
);

-- The accounts that a line's money passes through, in order, before the one in record_line_account. This is a conclusion,
-- and is worked out again when accounts change.
CREATE TABLE record_line_through (
    record_line_id INTEGER NOT NULL,
    position INTEGER NOT NULL,
    account_id INTEGER NOT NULL,
    PRIMARY KEY (record_line_id, position),
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE CASCADE,
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE RESTRICT
) WITHOUT ROWID;

CREATE INDEX idx_record_line_through_account ON record_line_through(account_id);
```

## Owners

An account can have several owners, or none. A source can name them: the top of a statement says whose it is, and a payment to
a friend says who they are. A shop has no owner.

**A favourite is a person whose accounts matter most.** Screens that filter by owner start with the accounts of the
favourites, and the filter can be cleared or changed as usual. An account shows if any of its owners is a favourite.

**An account with a statement should have an owner,** or that filter would hide it. If the source doesn't say, the app asks
when the file is added. It lists those still without one, and any filtered screen says how many there are.

## People's names

A person has one name, as it is written. It isn't split into first and last: nothing needs the parts, and splitting goes wrong
for many names.

## Fees

A source says that it charged a fee, not who received it. The fee goes to the fee account of the account that was charged. If
there is none yet, the app makes one, called after it: `Binance Fees`. A person can choose another, and several accounts can
share one. Choosing confirms both accounts, so neither goes by itself. Cleared, the next fee opens a new one.

- **An account has at most one.** It is found by that link, never by its name. An account that a file calls `Binance Fees` is
  another account.
- **The link is what makes it a fee account.** Any leg on one is a fee, whether a source stated it, the app worked it out, or a
  person answered with it.
- **Its name follows its account's** as long as no source or person has given it one. If Binance is renamed to Binance UK,
  its fees go to `Binance UK Fees`, which is the same account. Once a person renames or edits it, it keeps its name.
- **After a merge, fees go to the fee account of the one that stays.** If that has none, to the other's, which is then called
  after the one that stays. Neither link changes, so undoing the merge puts both back. Until then lists leave out a fee account that
  the merge left unused.
- **It goes by itself** once no fee needs it and no person has touched it, like any account that nothing describes, unless its
  account is part of a merge. A fee that isn't counted, as its event is set aside, opens none.
- **Opening one, and its going, are in the history of the account that was charged.**

## Accounts that money passes through

PayPal and Curve pass money on. A card's statement then names both them and the shop: `PAYPAL *UBER`. How it writes this is
the same for every card, so it is stored once, as a pattern that belongs to PayPal's account:

| Account | Pattern | Takes `PAYPAL *UBER` to mean |
|---|---|---|
| PayPal | `PAYPAL \*(.+)` | Through PayPal, to `UBER` |

- **It is a fact with a source, like a name.** Whoever adds a PayPal file gets it from PayPal's strategy. Without one, a
  person can type it.
- **It isn't a [pattern for a name](entities.md#names).** That one says who is meant. This one says who is meant *and* who is
  next.
- **A claim then knows the way the money went,** even if PayPal's own file is never added. How that is used is in [recognising
  accounts](../import-engine/accounts.md#accounts-that-money-passes-through).

## Alternatives rejected

**Owners with a share,** such as half each. Totals for one person would be more exact. But a bank doesn't know of shares, and
neither does a payment. An owner is an owner, and the whole balance counts for each. A share could be added to an owner later.

**Legs for an account that money only passed through,** even without a file of its own. It would show every payment that used
PayPal in PayPal's account. But they would be two made-up legs each time, which add up to nothing. Those payments can be
found without them.

**A separate table for shops and other payees.** The list of accounts would be short without a filter. But the same thing can
be both, such as a friend who later adds their own statement, and a leg would have to point at one of two tables.

**Finding a person's own accounts by their statements.** It would need no owner. But people also import statements for others,
and cash has no statement.
