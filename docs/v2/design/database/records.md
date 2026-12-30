# Sources and records

Status: **for review**. Part of the [database design](README.md).

## The model

- A **source** is something we received: a file, an API download, or a person typing.
- A **record** is one event, as that source reports it: a row, an API item, a whole payslip. Its table is
  `transaction_record`, because what a source says about an account, a person or an asset is a record too: an [entity
  record](entities.md#the-model). Alone, "record" always means one of a transaction.
- A **record line** is one amount in a record.

A transaction can have any number of records. Paying a £640 credit card bill, seen by three sources:

| Record | Its date | Line for its own account | What it claims about the other side |
|---|---|---|---|
| Card statement (PDF) | 2 January | Card +640.00 | nothing |
| Bank statement, January (CSV) | 5 January | Bank −640.00 | Card +640.00 |
| Bank statement, whole year (CSV) | 5 January | Bank −640.00 | Card +640.00 |

```mermaid
flowchart LR
    R1["<b>Card statement</b><br/>2 January<br/>Card +640.00"]
    R2["<b>Bank, January</b><br/>5 January<br/>Bank −640.00"]
    R3["<b>Bank, whole year</b><br/>5 January<br/>Bank −640.00"]
    subgraph T["One transaction"]
        L1["<b>Leg</b><br/>Card +640.00, 2 January"]
        L2["<b>Leg</b><br/>Bank −640.00, 5 January"]
    end
    R1 --> L1
    R2 --> L2
    R3 --> L2
    R2 -. claims .-> L1
    R3 -. claims .-> L1
```

## Own lines and claims

Every record line has a standing:

- **Own:** the line is about the account the source speaks for. A bank statement is the authority on that bank account.
- **Claimed:** the line is about some other account. The bank says the card was paid, but only the card's statement knows
  when it arrived.

A third standing, `STATED`, is for amounts that moved nothing, such as a balance, what an account is worth, or a year's total.
They are only [checked against](reconciliation.md#stated-figures), and the rest of this page leaves them out.

Two things follow.

**A record need not balance.** The card statement says "+640.00, payment received" and nothing more. It has one line, and no
account is invented for the other side. Only transactions balance.

**A claim may not know its account.** A payslip says £2,400 went to a bank, not which one. The line then has no account until
another record supplies it.

## Schema

```mermaid
erDiagram
    source ||--o| source_file : "is a file"
    source ||--o| source_api_download : "is a download"
    source ||--o{ transaction_record : "contains"
    transaction_record ||--|{ record_line : "has"
    transaction_record ||--o{ transaction_record_identifier : "identifies its transaction"
    transaction_record_identifier }o--|| transaction_identifier_type : "is a"
    transaction_record ||--o| record_date_only : "gives no time"
    transaction_record ||--o| void_record : "did not happen"
    record_line ||--o| record_line_account_record : "has for its account"
    record_line_account_record }o--|| entity_record : ""
    record_line }o--|| entity_record : "has for its asset"
    record_line ||--o| record_line_asset : "is taken to be in"
    record_line ||--o| record_line_fee : "is a fee"
    record_line ||--o| record_line_account : "is taken to be about"
    record_line ||--o{ record_sub_line : "is explained by"
    record_line ||--o| record_line_match : "is evidence for"
    record_line_match }o--|| leg : ""
```

```sql
-- Something we received. A person adding a transaction by hand is a source too. When it arrived is in change_source.
CREATE TABLE source (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    kind TEXT NOT NULL CHECK (kind IN ('FILE', 'API', 'PERSON')),
    -- How up to date it is: when it was produced, not when it was added. See "When records disagree".
    produced_at INTEGER NOT NULL
);

-- The checksum stops the same file being added twice.
CREATE TABLE source_file (
    source_id INTEGER PRIMARY KEY NOT NULL,
    name TEXT NOT NULL,
    format TEXT NOT NULL,
    checksum TEXT NOT NULL UNIQUE,
    last_modified INTEGER NOT NULL,
    FOREIGN KEY (source_id) REFERENCES source(id) ON DELETE CASCADE
);

CREATE TABLE source_api_download (
    source_id INTEGER PRIMARY KEY NOT NULL,
    connection_id INTEGER NOT NULL,
    FOREIGN KEY (source_id) REFERENCES source(id) ON DELETE CASCADE,
    FOREIGN KEY (connection_id) REFERENCES api_connection(id) ON DELETE RESTRICT
);

-- One event as its source reports it. Where in the source it was read from is kept for each of its lines.
CREATE TABLE transaction_record (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    source_id INTEGER NOT NULL,
    timestamp INTEGER NOT NULL,
    description TEXT NOT NULL,
    FOREIGN KEY (source_id) REFERENCES source(id) ON DELETE CASCADE
);

CREATE INDEX idx_transaction_record_source ON transaction_record(source_id);

-- What a transaction's identifier is: 'Wise transaction id', 'Binance trade id'. The number of an order has a type here too,
-- but identifies an order: see orders.md.
CREATE TABLE transaction_identifier_type (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK (length(trim(name)) > 0)
);

-- An id the source itself gives the transaction, such as a bank's own id for it or the id shared by the rows of one trade.
-- A record made from several rows can have several of one type.
CREATE TABLE transaction_record_identifier (
    record_id INTEGER NOT NULL,
    type_id INTEGER NOT NULL,
    value TEXT NOT NULL CHECK (length(trim(value)) > 0),
    PRIMARY KEY (record_id, type_id, value),
    FOREIGN KEY (record_id) REFERENCES transaction_record(id) ON DELETE CASCADE,
    FOREIGN KEY (type_id) REFERENCES transaction_identifier_type(id) ON DELETE RESTRICT
) WITHOUT ROWID;

CREATE INDEX idx_transaction_record_identifier_value ON transaction_record_identifier(type_id, value);

-- The source gave a date with no time of day.
CREATE TABLE record_date_only (
    record_id INTEGER PRIMARY KEY NOT NULL,
    FOREIGN KEY (record_id) REFERENCES transaction_record(id) ON DELETE CASCADE
);

-- The source says the event did not happen (a declined payment).
CREATE TABLE void_record (
    record_id INTEGER PRIMARY KEY NOT NULL,
    reason TEXT NOT NULL CHECK (length(trim(reason)) > 0),
    FOREIGN KEY (record_id) REFERENCES transaction_record(id) ON DELETE CASCADE
);

-- One amount in a record, signed like a leg's. A STATED line reports a balance or total.
-- account and asset hold the movement names. Source evidence is linked separately.
CREATE TABLE record_line (
    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
    record_id INTEGER NOT NULL,
    source_id INTEGER NOT NULL,
    position INTEGER NOT NULL,
    standing TEXT NOT NULL CHECK (standing IN ('OWN', 'CLAIMED', 'STATED')),
    account TEXT NOT NULL,
    asset TEXT NOT NULL,
    amount TEXT NOT NULL,
    FOREIGN KEY (record_id, source_id) REFERENCES transaction_record(id, source_id) ON DELETE CASCADE,
    UNIQUE (record_id, position),
    UNIQUE (id, source_id)
);

CREATE TABLE record_line_asset (
    record_line_id INTEGER PRIMARY KEY NOT NULL,
    asset_id INTEGER NOT NULL,
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE CASCADE,
    FOREIGN KEY (asset_id) REFERENCES asset(id) ON DELETE RESTRICT
);
CREATE INDEX idx_record_line_asset ON record_line_asset(asset_id);

-- The asset as reported by the source.
CREATE TABLE record_line_asset_record (
    record_line_id INTEGER PRIMARY KEY NOT NULL REFERENCES record_line(id) ON DELETE CASCADE,
    asset_record_id INTEGER NOT NULL REFERENCES entity_record(id) ON DELETE CASCADE
);
CREATE INDEX idx_record_line_asset_record ON record_line_asset_record(asset_record_id);

-- What the source says about the line's account: see accounts.md. A claim has no row when its source doesn't say.
CREATE TABLE record_line_account_record (
    record_line_id INTEGER PRIMARY KEY NOT NULL REFERENCES record_line(id) ON DELETE CASCADE,
    account_record_id INTEGER NOT NULL REFERENCES entity_record(id) ON DELETE CASCADE
);

CREATE INDEX idx_record_line_account_record ON record_line_account_record(account_record_id);

-- The line is a fee, and goes to the fee account of whichever account the other line is about.
CREATE TABLE record_line_fee (
    record_line_id INTEGER PRIMARY KEY NOT NULL,
    charged_line_id INTEGER NOT NULL,
    CHECK (record_line_id <> charged_line_id),
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE CASCADE,
    FOREIGN KEY (charged_line_id) REFERENCES record_line(id) ON DELETE CASCADE
);

CREATE INDEX idx_record_line_fee_charged ON record_line_fee(charged_line_id);

-- The line is one side of a trade. In each asset that isn't exchanged, the lines of an event have to add up to zero.
CREATE TABLE record_line_exchanged (
    record_line_id INTEGER PRIMARY KEY NOT NULL,
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE CASCADE
);

-- A person typed the record only to say what an amount was made of: see "Work out the legs".
CREATE TABLE record_only_itemises (
    record_id INTEGER PRIMARY KEY NOT NULL,
    FOREIGN KEY (record_id) REFERENCES transaction_record(id) ON DELETE CASCADE
);

-- The account we take the line to be about: its account record's, after any merge, unless a person decided otherwise for this
-- line. This is a conclusion, and is worked out again when accounts change.
CREATE TABLE record_line_account (
    record_line_id INTEGER PRIMARY KEY NOT NULL REFERENCES record_line(id) ON DELETE CASCADE,
    account_id INTEGER NOT NULL REFERENCES account(id) ON DELETE RESTRICT
);

CREATE INDEX idx_record_line_account ON record_line_account(account_id);

-- Part of a line, explained: a payslip's overtime, an item on a receipt. It becomes a sub-leg.
CREATE TABLE record_sub_line (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    record_line_id INTEGER NOT NULL,
    position INTEGER NOT NULL,
    description TEXT NOT NULL CHECK (length(trim(description)) > 0),
    amount TEXT NOT NULL
        CHECK ((amount GLOB '[0-9]*' OR amount GLOB '-[1-9]*') AND substr(amount, 2) NOT GLOB '*[^0-9]*'),
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE CASCADE,
    UNIQUE (record_line_id, position)
);

-- The leg a line is evidence for. A line supports at most one leg; a leg can have any number of lines. This is a
-- conclusion, and is rebuilt with the legs.
CREATE TABLE record_line_match (
    record_line_id INTEGER PRIMARY KEY NOT NULL,
    leg_id INTEGER NOT NULL,
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE CASCADE,
    FOREIGN KEY (leg_id) REFERENCES leg(id) ON DELETE CASCADE
);

CREATE INDEX idx_record_line_match_leg ON record_line_match(leg_id);
```

How a name or an identifier becomes an account is in [recognising accounts](../import-engine/accounts.md). What a source
contained is in [source content](content.md). `entity_record` is in [entities](entities.md), `account` in [accounts and
people](accounts.md), and `asset` and `record_line_asset` in [assets](assets.md). `api_connection` is in
[strategies](strategies.md#connections).

## Identifiers

An identifier says *which one*: which transaction, or which entity. Each has a type, because the same text can mean different
things, and the two kinds of type are kept apart because they are used differently:

| | Identifies | Examples of types | What its type says |
|---|---|---|---|
| `transaction_record_identifier` | The transaction | Wise transaction id, Binance trade id | What it is |
| [`entity_record_identifier`](entities.md#what-was-said) | The account, person or asset that a source describes | IBAN, card last four, Monzo user id, ISIN | Which kind of entity it is for, and whether two can share it |

- **A type is a row, not a list in the code.** A new provider's id then needs only a strategy. The types are few, so a
  misspelt one is easy to see in the list. As free text on every record, it would just never match.
- **Its name says whose id it is,** unlike an [attribute's](attributes.md#names). Wise's `1234` and Monzo's `1234` are
  different transactions.
- **A transaction's identifiers are those of its records,** and an entity's are those of its entity records. They have none
  of their own, so nothing has to be copied or kept in step.
- **A record can have several of one type,** when it was made from several rows with an id each. Having any one of them in
  common is enough.
- **An identifier is one value.** A sort code and an account number don't identify anything alone, so together they are one
  `Bank account`. How each is written is in [recognising accounts](../import-engine/accounts.md#identifiers).

## Reading a source

A strategy reads a source's [content](content.md) into records. The content never changes, but the reading can: when a
strategy is corrected, its sources are **read again**.

A reading never takes away what a row gave because the row can't be read now: a source with such a row is held back whole,
and a person is told why. A row that the strategy now skips is read, and what it gave goes. A reading made before the
chosen account was recorded uses the account all the source's own lines are on, if there is one.

The [pairing rules](../import-engine/batch.md#importing-the-same-file-again) say which records and lines keep
their ids and what happens to a decision if its target goes. A newer copy with different bytes is another
source. Both can stay. Only a [replacement](folders.md#when-a-file-is-replaced) can retire the old one
as part of importing the new one.

Anything a person adds is also a record, from a `PERSON` source: a cash purchase, or the items on a receipt. If the bank
reports the same purchase later, the two are matched like any other records. Correcting something that is already there is
a [decision](history.md#decisions), not a record.

## From records to transactions

Only our own records become transactions. Those of a [comparison source](reconciliation.md#comparison-sources) are compared
with them.

### 1. Find the records of one event

Records belong together when they share an identifier, when two sources list the same line of one account, or when what one
claims fits what another's own line says. How this is decided, and when a person is asked, is in
[matching](../import-engine/matching.md).

### 2. Work out the legs

A record line stores the account and asset names used by the matcher. Links in `record_line_account` and
`record_line_asset` identify resolved ledger entities. The separate `record_line_account_record` and
`record_line_asset_record` links preserve what the source reported, including when resolution changes.

| What | Comes from |
|---|---|
| Which legs there are | Every own line, then each [claim that counts](#which-claims-count) and that no own line meets |
| A leg's amount, date and wording | Its own line. With several, [the newest](#when-records-disagree) |
| A leg whose own lines [add up to another](../import-engine/matching.md#one-trade-or-several-fills) | The line that they add up to. If that one was rounded, their sum |
| A leg with only claims | The newest claim's amount, and the date of the transaction |
| A side that no record names | An unlinked leg named **Unidentified** (below) |
| The transaction's date | Its earliest own line, or its earliest record if it has none |
| A fee that [nobody states](#a-fee-that-nobody-states) | What was sent, less what arrived |
| Sub-legs | What a person typed, else the lines matched to the leg, preferring the record whose document itemises it, then the newest |
| Void | For every account with an own line, the newest record says it did not happen |

Decisions have the last word about all of it. A [corrected](history.md#correcting-a-value) value comes before any record's,
and if there are several for one leg, the latest counts.

**What a person typed to say what an amount was made of decides nothing else.** Such a record gives its parts to the leg of
its account and asset. Its amount, date and description count nowhere, so a receipt for 50.00 doesn't disagree with a bank
that says 47.30. It belongs to the event that a person says it is part of, and by itself it is set aside.

#### Which claims count

A record is the authority on its own account, and knows less about others the further away they are. A card's statement says a
payment went to `CURVE*UBER`. Curve says where it sent the money next.

- **A record is believed up to the first account that speaks for itself.** Once Curve's own record is in the group, the card's
  claims about what happened after Curve are left unmatched. A record's lines are in the order the money moved, so "after" is
  known. The same goes for one claim that goes [through several
  accounts](accounts.md#accounts-that-money-passes-through).
- **A claim about an account with no statement is about the record that says nothing of where its money came from,** once
  [amount and time alone](../import-engine/matching.md#steps) has made them one event. The bank paid `Freetrade Limited`,
  Freetrade's ISA received a top-up from nobody it names: the money went from the bank to the ISA. The same goes for a record
  that names this one's account: an exchange says that £1,000 reached the bank after its fee, and the bank was paid by
  `Payments Ltd`, so that is the exchange. Overlapping files that repeat the claim are all about that one record.
- **Of two records of the same line, the newer one's claims count.** If it makes none, the older one's do. If the older
  one's claims split the newer one's into more parts that add up to the same, they count instead: Wise's statement counts a
  cash withdrawal's fee in the payment, and its transaction history itemises the fee. Records produced at the same moment are
  neither newer, so both count, and if they disagree the event is set aside.

- **A payslip says who paid.** A document that itemises a receipt, and doesn't say which account received it, replaces what
  the receiving account's record says about the payer. A bank that calls the employer by a payment reference adds no second
  payer.
- **A typed fee is another amount beside the rest.** What a person typed as a fee, and the amount it is a fee of, are not a
  second account of a payment that another record claims.
- **Once a person has said that two sides are an exchange,** what each claimed about its own asset is left out: the other
  side is the other record's, in another asset.

What is left describes each side once.

#### A fee that nobody states

An exchange says it sent 1 BTC, and the wallet says that 0.9995 arrived. If their records share an identifier, they are about
one payment, so the difference was taken on the way. It becomes a leg on the sender's [fee account](accounts.md#fees).

- **No record supports that leg,** and the app says so: "worked out: 1 was sent, and 0.9995 arrived".
- **If the sender states a fee,** that is used, and there is no difference left.
- **If more arrived than was sent,** or there is no identifier in common, nothing is assumed.

#### When records disagree

**The newest record wins.** A hotel holds £50.00 and later settles at £47.30. Both records have the bank's id for the payment:

| Record | Produced | Amount | |
|---|---|---|---|
| Download of 3 May | 3 May | −50.00 | Kept, and shown as the older value |
| Download of 8 May | 8 May | −47.30 | The leg's amount |

The same goes for a payment that is pending in one download and declined in the next.

**Newest means produced last, not added last.** Someone who finds an old statement and adds it today must not undo what newer
ones say. A source's `produced_at` is the first of these that it has:

1. The date the document gives itself, such as a statement date.
2. When it was downloaded from an API, or typed by a person.
3. When the file was last modified. This is the weakest, as copying a file can change it.

If two sources were produced at the same moment and still disagree, neither is newer, and the event is set aside.

**It only settles disagreements about one account.** An account's own statement beats what another source claims about that
account, however new the claim is. When two accounts' own statements disagree, such as card +640.00 and bank −650.00, age
decides nothing and the [check](#3-check) sets the event aside.

**Less detail is not a disagreement.** If the older record says 5 January 14:32 and the newer one only 5 January, the time
stays. If the newer one says 6 January, its date wins. An empty description never replaces a real one.

**A person can choose an older record** for any of these facts. That is a
[decision](history.md#choosing-which-record-to-believe).

**Unidentified.** If the card's statement arrives before the bank's, all we know is "Card +640.00". The matcher names the
other leg Unidentified and the writer leaves it without a `leg_account` link. When the bank's record arrives, the
transaction is rebuilt with the bank on that side. A payslip's net pay waits there too, until the bank reports it, and
so does an exchange of which only one half is known. Queries group the unlinked Unidentified legs by name so their
balance shows what is still unexplained.

### 3. Check

The result must satisfy the [rules for transactions](transactions.md#rules). If its records name both sides and the two still
don't agree, nothing is guessed: the event is set aside for a person to resolve. It isn't counted until then, so it has to be
shown prominently. Each of its records is listed with the reason, and with the event's oldest record, so that they are
shown together and the event has a page.

## Rules

| # | Rule | Enforced by |
|---|---|---|
| 1 | Every own line names its account. | Writer |
| 2 | Every own line of a source of ours still in use is matched to a leg, unless its event is set aside. A claim may be left unmatched, when better evidence replaces it. | Writer |
| 3 | All the matched lines of one record are in one transaction. | Writer |
| 4 | The same records and decisions always give the same transactions, in whatever order they arrived. Age comes from `produced_at`, never from when a source was added. | Tests |
