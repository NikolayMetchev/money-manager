# Reconciliation

Status: **for review**. Part of the [database design](README.md).

Reconciling means checking what we have against something else, and settling what doesn't agree. There are three different
jobs:

| Job | Example | What is settled |
|---|---|---|
| [A gap](#gaps) | A withdrawal "with the fee included", but not how much it was | A person supplies what the source left out |
| [Other books](#other-books) | A portfolio tracker's own version of everything | Which of its events are ours, and which we lack |
| [A stated figure](#stated-figures) | "Balance after this payment: £640" | Whether our own sums agree |

```mermaid
flowchart LR
    R["<b>Records</b><br/>of our own sources"] --> T["<b>Transactions</b>"]
    P["<b>Answers</b><br/>typed by a person"] --> T
    G["Gaps"] -. "ask for" .-> P
    R -. "leave" .-> G
    O["<b>Records</b><br/>of other books"] -. "compared with" .-> T
    S["<b>Stated figures</b>"] -. "checked against" .-> T
```

Only solid arrows change a balance. Comparing and checking never do.

**What can be worked out is not stored.** Which events agree with a tracker, and whether a balance is right, are calculated
when they are looked at. The database keeps what the sources said, and what people decided.

## Gaps

A **gap** is something a source says is missing from what it reports. Its strategy knows that, and nobody but a person may
know the answer.

| Source says | Missing | Kind |
|---|---|---|
| Withdrew 100, fee included | How much of the 100 was the fee | `PART` of this event |
| Paid £100 for another currency, listed in a file we don't have | Which currency, and how much | `PART` of this event |
| Charged a fee on the interest we earned | The interest itself | Another `EVENT` |

```sql
-- Something the record's source left out, which a person may know.
CREATE TABLE record_gap (
    record_id INTEGER NOT NULL,
    -- What is missing, as a person is asked for it: 'Withdrawal fee'.
    name TEXT NOT NULL CHECK (length(trim(name)) > 0),
    kind TEXT NOT NULL CHECK (kind IN ('PART', 'EVENT')),
    PRIMARY KEY (record_id, name),
    FOREIGN KEY (record_id) REFERENCES transaction_record(id) ON DELETE CASCADE
) WITHOUT ROWID;

-- The person's answer, which is a record of its own. The gap is the one with this name on the decision's record. No foreign
-- key to it, as it goes if the source is read again without it.
CREATE TABLE decision_gap_answer (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    gap_name TEXT NOT NULL,
    answer_record_id INTEGER NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (answer_record_id) REFERENCES transaction_record(id) ON DELETE RESTRICT
);

-- There is nothing to add.
CREATE TABLE decision_gap_nothing (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    gap_name TEXT NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE
);
```

**An answer is an ordinary record, from a person.** Nothing that reads transactions has to know that a gap was ever there. All
its lines are claims, because a person is not the account's statement.

| Gap | The answer's lines | What happens |
|---|---|---|
| Withdrawal fee | Fees +1, *unknown account* +99 | `PART`: it is the same event as the withdrawal, which is now −100, +1, +99. The wallet's own record of +99 can then be matched. |
| The other currency | Exchange +120 EUR | `PART`: the event becomes an exchange |
| Interest earned | Account +5, Interest −5 | `EVENT`: a transaction of its own |

**A strategy never claims what it doesn't know.** For "withdrew 100, fee included" it gives the line of −100 and the gap. It
doesn't claim that 100 arrived somewhere, because it didn't.

**A real record that turns up later takes over.** If a statement then lists the interest, it is
[matched](../import-engine/matching.md) with the person's record like any other, and the statement's own line wins. The
interest is never counted twice.

### When a gap is closed

| It is closed when | |
|---|---|
| A person answered it, or said there is nothing to add | Stored, as a decision |
| `PART`: the event adds up without Unidentified | Worked out |
| `EVENT`: another source lists the account line by line for that day, and has no such gap | Worked out: the statement would show it |

While it is open, the event stays as the source reports it, with the rest on Unidentified.

### Unknown accounts are not gaps

A source may say that a payment came from "card ending 7721", when no account is known to have that card. Nothing is missing
from the record: the card is kept in `entity_record_identifier`. What is missing is on our side.

So the answer is an edit to an account: "this card is mine". [Recognising accounts](../import-engine/accounts.md) runs again,
and every record with that card follows, with no file read again. The cards still to be settled are the ones on lines that
have no `record_line_account`.

## Other books

A portfolio tracker, or another finance app, has its own complete version of events. It has its own accounts, its own
mistakes, and often the same bank data as its origin. Counting it would count everything twice.

**Its records are kept, and no transactions are made from them.** So there are no legs, no balances and no accounts of ours to
keep it apart from. Anything that reads transactions can't see it.

```mermaid
erDiagram
    book ||--o{ source_book : "has"
    source_book |o--|| source : "comes from"
    book ||--o{ book_account : "has"
    book_account ||--o{ decision_book_account : "is the same as"
    decision_book_account }o--|| account : ""
    book_account ||--o{ decision_book_account_none : "is none of ours"
    record_line ||--o| record_line_book_account : "is taken to be about"
    record_line_book_account }o--|| book_account : ""
```

```sql
-- Another set of books, such as a portfolio tracker's. Ours has no row.
CREATE TABLE book (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL UNIQUE CHECK (length(trim(name)) > 0)
);

-- The source belongs to another set of books. Without a row, it is one of our own.
CREATE TABLE source_book (
    source_id INTEGER PRIMARY KEY NOT NULL,
    book_id INTEGER NOT NULL,
    FOREIGN KEY (source_id) REFERENCES source(id) ON DELETE CASCADE,
    FOREIGN KEY (book_id) REFERENCES book(id) ON DELETE RESTRICT
);

CREATE INDEX idx_source_book_book ON source_book(book_id);

-- What the other books call an account.
CREATE TABLE book_account (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    book_id INTEGER NOT NULL,
    name TEXT NOT NULL CHECK (length(trim(name)) > 0),
    FOREIGN KEY (book_id) REFERENCES book(id) ON DELETE CASCADE,
    UNIQUE (book_id, name)
);

-- The other books' account is this one of ours. It can be several, and several of theirs can be one of ours.
CREATE TABLE decision_book_account (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    book_account_id INTEGER NOT NULL,
    account_id INTEGER NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (book_account_id) REFERENCES book_account(id) ON DELETE RESTRICT,
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_book_account ON decision_book_account(book_account_id);
CREATE INDEX idx_decision_book_account_account ON decision_book_account(account_id);

-- It is none of ours.
CREATE TABLE decision_book_account_none (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    book_account_id INTEGER NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (book_account_id) REFERENCES book_account(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_book_account_none ON decision_book_account_none(book_account_id);

-- The links that are in force.
CREATE VIEW book_account_link AS
SELECT DISTINCT book_account_id, account_id
FROM decision_book_account
JOIN decision_in_force USING (decision_id);

-- For a line in other books, this takes the place of record_line_account.
CREATE TABLE record_line_book_account (
    record_line_id INTEGER PRIMARY KEY NOT NULL,
    book_account_id INTEGER NOT NULL,
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE CASCADE,
    FOREIGN KEY (book_account_id) REFERENCES book_account(id) ON DELETE RESTRICT
);

CREATE INDEX idx_record_line_book_account ON record_line_book_account(book_account_id);

-- Take this event from the other books into ours.
CREATE TABLE decision_adopt (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE
);
```

**An account of theirs with no link and the same name as one of ours is taken to be that one**, unless a person said it is
none. The rest are listed for a person to link. One that can't be linked, such as a tracker's "External", is simply not
compared.

Linking an account, and saying that it is none of ours, are [decisions](history.md#decisions). One account can have several
links, so a new link doesn't replace the others: each is undone by itself. Linking an account that was said to be none of
ours withdraws that, and the reverse. A link to an account that was [merged](entities.md#merging) follows the merge.

**Records only match within their own books.** Trackers are exported again and again, so most of their files overlap. Steps
[1 and 2](../import-engine/matching.md#steps) of matching find the records of one event, and the newest wins. No
transaction follows.

### Comparing

For each set of linked accounts, their events are paired with our transactions by asset, amount and time. That gives:

| Result | Meaning |
|---|---|
| **Agrees** | The same amount at the same second, or a person said so |
| **Probably agrees** | Near in time, or only when several lines are added up, or at fewer decimal places |
| **Only theirs** | We may lack a transaction |
| **Only ours** | The tracker may lack one. Nothing to do here. |

This is not [matching](../import-engine/matching.md), and is looser on purpose. Trackers round amounts, and sum many small
payouts into one row. Accepting that is safe here, because a wrong pair changes no balance.

### What a person can decide

| Choice | Stored as |
|---|---|
| These agree, or don't | [`decision_same_event`](history.md#decisions). Between two sets of books it only says that they correspond. It never joins them. |
| Ignore this one, such as a spam airdrop | `decision_void` on their record |
| We lack this, so count it | `decision_adopt` |

**Our side of a pair is a record, not a transaction**, as in every [decision](history.md#decisions). If our transaction has
several records, any of them will do. One event against several is several decisions, in one change.

### Adopting an event

Adopting an event doesn't copy it. Its records start to count as evidence for our books:

- **All its lines are claims.** A tracker is not the statement of any account of ours. If the exchange's own file arrives
  later, the two match, and the exchange's own line wins.
- **Its accounts become ours through their links.** Where there is no single link, the person chooses, which is a
  `decision_account` on the line.
- **It follows its source.** If a newer export corrects the amount, so does the transaction. If the decision is undone, the
  transaction goes.

Everything in that event is adopted together, so a trade brings its fee.

## Stated figures

Some amounts in a source are not movements. "Balance £640" moves nothing, and neither does "Tax paid this year: £4,120". They
are the best check there is, because the source worked them out by itself.

They are record lines with a third [standing](records.md#own-lines-and-claims), `STATED`. They need what every line needs: an
amount, an asset, usually an account, and a link to [where they were read](content.md). A misread one is corrected like any
other, with `decision_amount`.

```sql
-- The line is the balance of its account at this time.
CREATE TABLE stated_balance (
    record_line_id INTEGER PRIMARY KEY NOT NULL,
    timestamp INTEGER NOT NULL,
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE CASCADE
);

CREATE INDEX idx_stated_balance_timestamp ON stated_balance(timestamp);

-- The line is what its account is worth at this time, in the line's asset: a pension's value, a house's. It isn't compared
-- with the balance.
CREATE TABLE stated_worth (
    record_line_id INTEGER PRIMARY KEY NOT NULL,
    timestamp INTEGER NOT NULL,
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE CASCADE
);

CREATE INDEX idx_stated_worth_timestamp ON stated_worth(timestamp);

-- The balances that this record states are all that its account holds. Any other asset is stated to be zero.
CREATE TABLE record_all_balances (
    record_id INTEGER PRIMARY KEY NOT NULL,
    FOREIGN KEY (record_id) REFERENCES transaction_record(id) ON DELETE CASCADE
);

-- The line is the total of one figure over a period: an employment's income tax since the start of the tax year.
CREATE TABLE stated_total (
    record_line_id INTEGER PRIMARY KEY NOT NULL,
    subject TEXT NOT NULL CHECK (length(trim(subject)) > 0),
    figure TEXT NOT NULL CHECK (length(trim(figure)) > 0),
    -- The first and last moments of the period. For a figure that has lines, the amount is signed like them.
    from_timestamp INTEGER NOT NULL,
    to_timestamp INTEGER NOT NULL,
    CHECK (from_timestamp <= to_timestamp),
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE CASCADE
);

CREATE INDEX idx_stated_total_subject ON stated_total(subject, figure, to_timestamp);
```

| Document | Its record |
|---|---|
| A statement row with a running balance | An own line, and a stated balance |
| A statement's closing balance | A stated balance only |
| An exchange's list of what an account holds | A stated balance for each asset, and that they are all |
| A pension's yearly letter | What it is worth, and perhaps what was paid in |
| A payslip | Its claims, and a stated total for gross pay, and for each year-to-date figure |
| A yearly tax summary, such as a P60 | Stated totals only |

**A record with only stated lines makes no transaction.** A P60 is therefore stored without pretending that money moved on 5
April.

### Checking balances

Our balance at each stated time is the sum of the account's legs until then. If a record has both a movement and a balance,
its leg is counted at the balance's time, as some banks date a payment when it was made and count it when it settled.

- **The first difference is the opening balance:** what the account held before our first record. It isn't an error.
- **A later change in the difference is a break.** Something between the two balances is missing, extra or wrong. One
  mistake gives one break, not one for every balance after it.
- **What a complete list leaves out is zero.** Some exchanges don't list a coin that was sold. The strategy can't say so about
  a coin it doesn't see. It says that the list is complete, and the check knows what the account holds. No line is made up.
- **Only whole moments are compared.** When several payments share a second, the order of their rows proves nothing.

### What an account is worth

A pension's letter says "worth 52,300", and nothing that explains the change since last year. That isn't a balance: the
account was paid 40,000, and its legs say so. Both are shown, "paid in" and "worth", with the date of the second.

- **It is never added to a balance or a total,** as it is an opinion of one day, not money that moved.
- **The newest is shown,** and the older ones are its history.
- **A person can type one,** such as the value of a house.

### Checking totals

A total is compared with the sum of the same [figure](attributes.md#figures), for the same subject, over the payslips of its
period. As with balances, a difference that stays the same is one problem, found where it first appears.

Some figures are on no line, such as taxable pay when part of it is a benefit. Those are added up from the totals that the
payslips state for their own periods.

Several documents can state one figure. A P60 and the year's last payslip should also agree with each other, whether or not we
have the payslips in between.

## What needs a person

One list can hold everything that is waiting, whichever part of the design it comes from:

| Waiting | Found by |
|---|---|
| Gaps | `record_gap`, less the closed ones |
| Unknown cards and accounts | Lines of our own sources whose account record has an identifier, and that have no `record_line_account` |
| Unclear [assets](assets.md#the-asset-of-a-line) | Lines that have no `record_line_asset` |
| Events [set aside](records.md#3-check) | Own lines of our own sources with no leg |
| [Suggestions](../import-engine/matching.md#suggestions) from matching | Worked out |
| A payment that a person typed, which the account's own statement doesn't list for that day | Worked out |

Comparing books and checking figures are views of their own. Most of what they show needs nothing done.

## Rules

| # | Rule | Enforced by |
|---|---|---|
| 1 | A line of other books supports a leg only if its event is adopted, and only as a claim. | Writer |
| 2 | A line has `record_line_account` or `record_line_book_account`, never both, unless its event is adopted. | Writer |
| 3 | A `STATED` line is exactly one of `stated_balance`, `stated_worth` and `stated_total`, and no other line is any. | Writer |
| 4 | A `STATED` line never supports a leg. | Writer |
| 5 | An account of other books never has both a link and "none of ours" in force. | Writer |
| 6 | Records of different books are never matched into one event, except an adopted one with ours. | Writer |

## Still to design

- **An event the tracker has deleted.** It is missing from the newer export, but still in an older one that overlaps. It goes
  when the older file is removed. Whether a full export should replace earlier ones by itself is open.

## Alternatives rejected

**Other books as hidden accounts and transactions of ours.** Everything that works for transactions would work for them too,
including opening a tracker's wallet like an account. But every balance, list and search would have to leave them out, and one
that forgets shows money twice.

**Copying an event that we lack.** It is easy to understand. But the copy doesn't know when its original is corrected, unless
something keeps the two in step.

**Filling a gap by editing the record.** Then the record would no longer be what the source said, and reading it again would
lose the answer.

**Stored results: a flag on each event that agrees.** Every import could make a flag wrong. Only what people decide needs to
last.
