# Sources and records

Status: **for review**. Part of the [database design](README.md).

## The model

- A **source** is something we received: a file, an API download, or a person typing.
- A **record** is one event, as that source reports it: a row, an API item, a whole payslip.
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
    source ||--o{ source_content : "arrived as"
    source ||--o{ source_record : "contains"
    source_record ||--|{ record_line : "has"
    source_record ||--o{ record_identifier : "is identified by"
    source_record ||--o| record_date_only : "gives no time"
    source_record ||--o| void_record : "did not happen"
    record_line ||--o| record_line_account : "names an account"
    record_line ||--o{ record_sub_line : "is explained by"
    record_line ||--o| record_line_match : "is evidence for"
    record_line_match }o--|| leg : ""
```

```sql
-- Something we received. A person adding a transaction by hand is a source too. When it arrived is in change_source.
CREATE TABLE source (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    kind TEXT NOT NULL CHECK (kind IN ('FILE', 'API', 'PERSON'))
);

-- The checksum stops the same file being added twice.
CREATE TABLE source_file (
    source_id INTEGER PRIMARY KEY NOT NULL,
    name TEXT NOT NULL,
    format TEXT NOT NULL,
    checksum TEXT NOT NULL UNIQUE,
    FOREIGN KEY (source_id) REFERENCES source(id) ON DELETE CASCADE
);

CREATE TABLE source_api_download (
    source_id INTEGER PRIMARY KEY NOT NULL,
    connection_id INTEGER NOT NULL,
    FOREIGN KEY (source_id) REFERENCES source(id) ON DELETE CASCADE,
    FOREIGN KEY (connection_id) REFERENCES api_connection(id) ON DELETE RESTRICT
);

-- What arrived, byte for byte: one part for a file, one per response for a download. Kept apart from source, so that it
-- can be erased without losing the fact that the source existed.
CREATE TABLE source_content (
    source_id INTEGER NOT NULL,
    part INTEGER NOT NULL,
    content BLOB NOT NULL,
    PRIMARY KEY (source_id, part),
    FOREIGN KEY (source_id) REFERENCES source(id) ON DELETE CASCADE
);

-- One event as its source reports it. locator says where in the source: "row 12", "page 2 line 14", "0:$.transactions[3]".
CREATE TABLE source_record (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    source_id INTEGER NOT NULL,
    locator TEXT NOT NULL,
    timestamp INTEGER NOT NULL,
    description TEXT NOT NULL,
    FOREIGN KEY (source_id) REFERENCES source(id) ON DELETE CASCADE,
    UNIQUE (source_id, locator)
);

-- An id the source itself gives the event, such as a bank's transaction id or the id shared by the rows of one trade.
CREATE TABLE record_identifier (
    record_id INTEGER NOT NULL,
    name TEXT NOT NULL,
    value TEXT NOT NULL,
    PRIMARY KEY (record_id, name),
    FOREIGN KEY (record_id) REFERENCES source_record(id) ON DELETE CASCADE
);

CREATE INDEX idx_record_identifier_value ON record_identifier(name, value);

-- The source gave a date with no time of day.
CREATE TABLE record_date_only (
    record_id INTEGER PRIMARY KEY NOT NULL,
    FOREIGN KEY (record_id) REFERENCES source_record(id) ON DELETE CASCADE
);

-- The source says the event did not happen (a declined payment).
CREATE TABLE void_record (
    record_id INTEGER PRIMARY KEY NOT NULL,
    reason TEXT NOT NULL CHECK (length(trim(reason)) > 0),
    FOREIGN KEY (record_id) REFERENCES source_record(id) ON DELETE CASCADE
);

-- One amount in a record, signed like a leg's.
CREATE TABLE record_line (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    record_id INTEGER NOT NULL,
    position INTEGER NOT NULL,
    standing TEXT NOT NULL CHECK (standing IN ('OWN', 'CLAIMED')),
    asset_id INTEGER NOT NULL,
    amount TEXT NOT NULL
        CHECK ((amount GLOB '[0-9]*' OR amount GLOB '-[1-9]*') AND substr(amount, 2) NOT GLOB '*[^0-9]*'),
    FOREIGN KEY (record_id) REFERENCES source_record(id) ON DELETE CASCADE,
    FOREIGN KEY (asset_id) REFERENCES asset(id) ON DELETE RESTRICT,
    UNIQUE (record_id, position)
);

-- The account a line is about. A claim has no row when its source doesn't say which account.
CREATE TABLE record_line_account (
    record_line_id INTEGER PRIMARY KEY NOT NULL,
    account_id INTEGER NOT NULL,
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE CASCADE,
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE RESTRICT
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

`account`, `asset` and `api_connection` belong to later designs.

## Reading a source

A strategy reads a source's content into records. The content never changes, but the reading can: when a strategy is
corrected, its sources are **read again**. A record keeps its id if its locator is still there, so whatever was decided about
it still applies.

A newer copy of a file is a new source. The old one is removed in the same change.

Anything a person adds is also a record, from a `PERSON` source: a cash purchase, or the items on a receipt. If the bank
reports the same purchase later, the two are matched like any other records. Correcting something that is already there is
a [decision](history.md#decisions), not a record.

## From records to transactions

### 1. Find the records of one event

Records belong to one transaction when one of these links them:

| Link | Example |
|---|---|
| **The source says so.** They share an identifier. | The rows of one Binance trade |
| **The same line twice.** Two sources' own lines are for one account, with the same amount, at the same time. | Two bank files whose dates overlap |
| **A claim is met.** One record's claim fits another's own line. | The bank claims the card got 640.00, and the card's own line says so |

Two own lines from the *same* source are never the same line twice: two £3 coffees on one statement are two coffees. If a
second statement also lists two, they pair up in order.

A person's decision that two records are, or are not, the same event comes before all of these.

### 2. Work out the legs

| What | Comes from |
|---|---|
| Which legs there are | Every own line, then each claim that no own line meets |
| A leg's amount, date and wording | Its own line. With several, the most precise: a time beats a date alone |
| A leg with only claims | The claim's amount, and the date of the transaction |
| A side that no record names | One account, **Unidentified** (below) |
| The transaction's date | Its earliest own line |
| Sub-legs | The lines matched to the leg, preferring the record whose document itemises it |
| Void | Every record with an own line says it did not happen |

Decisions are applied last, and overrule all of it.

**Unidentified.** If the card's statement arrives before the bank's, all we know is "Card +640.00". The other leg goes to one
built-in account called Unidentified. When the bank's record arrives, the transaction is rebuilt and the bank takes its
place. A payslip's net pay waits there too, until the bank reports it. The account's balance is what is still unexplained,
and its legs are the list of what to look into.

### 3. Check

The result must satisfy the [rules for transactions](transactions.md#rules). If its records
name both sides and the two don't agree, nothing is guessed: the event is set aside for a person to resolve. It isn't counted
until then, so it has to be shown prominently.

## Rules

| # | Rule | Enforced by |
|---|---|---|
| 1 | Every own line names its account. | Writer |
| 2 | Every own line of a source still in use is matched to a leg, unless its event is set aside. A claim may be left unmatched, when better evidence replaces it. | Writer |
| 3 | All the matched lines of one record are in one transaction. | Writer |
| 4 | The same records and decisions always give the same transactions, in whatever order they arrived. | Tests |

## Still to design

- **Split payments.** The card lists £21.58 and £0.27, and the merchant one payment of £21.85. No line equals another, so
  neither way of matching finds it.
- **Amounts that include a fee.** One source says −101 and another claims +100. The claim is met only once the fee is known.
- **Two candidates that fit equally well.** Pair the nearest, or ask?
- **A second set of books.** A portfolio tracker's export describes the same events, but should be compared with ours, never
  merged into them.
- **How file rows and API responses are read and shown**, which is the staged files design.
