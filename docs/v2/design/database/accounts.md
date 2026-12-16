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
    decision ||--o| decision_account_not_owner : "refuses an owner"
    decision_account_not_owner }o--|| account : ""
    decision_account_not_owner }o--|| person : ""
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
share one.

## Still to design

- **Sharing an account in parts,** such as half each. An owner is an owner, and the whole balance counts.
- **Categories of accounts,** if any are needed, together with those of transactions.

## Alternatives rejected

**A separate table for shops and other payees.** The list of accounts would be short without a filter. But the same thing can
be both, such as a friend who later adds their own statement, and a leg would have to point at one of two tables.

**Finding a person's own accounts by their statements.** It would need no owner. But people also import statements for others,
and cash has no statement.
