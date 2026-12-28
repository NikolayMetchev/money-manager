# Reconciliation

Status: **for review**. Part of the [database design](README.md).

Reconciling means checking what we have against something else, and settling what doesn't agree. There are three different
jobs:

| Job | Example | What is settled |
|---|---|---|
| [A gap](#gaps) | A withdrawal "with the fee included", but not how much it was | A person supplies what the source left out |
| [A comparison source](#comparison-sources) | What Koinly or GnuCash has for the same accounts | Which of its events are ours, and which we lack |
| [A stated figure](#stated-figures) | "Balance after this payment: £640" | Whether our own sums agree |

```mermaid
flowchart LR
    R["<b>Records</b><br/>of our own sources"] --> T["<b>Transactions</b>"]
    P["<b>Answers</b><br/>typed by a person"] --> T
    G["Gaps"] -. "ask for" .-> P
    R -. "leave" .-> G
    O["<b>Records</b><br/>of comparison sources"] -. "compared with" .-> T
    S["<b>Stated figures</b>"] -. "checked against" .-> T
```

Only solid arrows change a balance. Comparing and checking never do.

**What can be worked out is not stored.** Which events agree with Koinly, and whether a balance is right, are calculated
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

**A part joins its event by a "same event" decision,** stored with the answer. An answer only claims, so matching doesn't
pair it by its own line: it joins the event that speaks for what it claims, and a record left on its own whose line is what
it claims, or what it says went somewhere nobody knows, joins too.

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

### Suggested answers

For a part of an event still missing, a record of another source left on its own can explain it: what it says arrived, in
the same asset, less than was sent and at about the same time. The suggestion is its line, and the rest as a fee in the
sending account's fee account (or a new "<account> Fees"). Of half of an exchange it is the other half: what a record on the
same account says arrived in another asset, or left. Taking one is answering with those lines, so the record that suggested
it joins the event.

A comparison source's events suggest answers in the same way, where they list the sending account at that time. Which
records are on their own is read from the transactions as they are stored, so nothing is matched again.

### Unknown accounts are not gaps

A source may say that a payment came from "card ending 7721", when no account is known to have that card. Nothing is missing
from the record: the card is kept in `entity_record_identifier`. What is missing is on our side.

So the answer is an edit to an account: "this card is mine". [Recognising accounts](../import-engine/accounts.md) runs again,
and every record with that card follows, with no file read again. The cards still to be settled are the ones on lines that
have no `record_line_account`.

## Comparison sources

A **comparison source** is a [source](records.md) that is compared with our accounts, and not counted in them.

It comes from another program that keeps the same accounts as we do: Koinly or Accointing, which collect everything from
exchanges and wallets, GnuCash, or another Money Manager database. Such a program has its own names for the accounts, its own
mistakes, and often the same bank data as its origin. Counting it would count everything twice.

All the sources from one program make up a **comparison**, such as "Koinly".

**Their records are kept, and no transactions are made from them.** So there are no legs, no balances and no accounts of ours
to keep them apart from. Anything that reads transactions can't see them. The only
exception is an event that a person [adopts](#adopting-an-event).

```mermaid
erDiagram
    comparison ||--o{ source_comparison : "has"
    source_comparison |o--|| source : "comes from"
    comparison ||--o{ comparison_account : "has"
    comparison_account ||--o{ decision_comparison_account : "is the same as"
    decision_comparison_account }o--|| account : ""
    comparison_account ||--o{ decision_comparison_account_none : "is none of ours"
    record_line ||--o| record_line_comparison_account : "is taken to be about"
    record_line_comparison_account }o--|| comparison_account : ""
```

```sql
-- Another program that our accounts are compared with: 'Koinly'.
CREATE TABLE comparison (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL UNIQUE CHECK (length(trim(name)) > 0)
);

-- The source is a comparison source. Without a row, it is one of our own.
CREATE TABLE source_comparison (
    source_id INTEGER PRIMARY KEY NOT NULL,
    comparison_id INTEGER NOT NULL,
    FOREIGN KEY (source_id) REFERENCES source(id) ON DELETE CASCADE,
    FOREIGN KEY (comparison_id) REFERENCES comparison(id) ON DELETE RESTRICT
);

CREATE INDEX idx_source_comparison_comparison ON source_comparison(comparison_id);

-- What the other program calls an account.
CREATE TABLE comparison_account (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    comparison_id INTEGER NOT NULL,
    name TEXT NOT NULL CHECK (length(trim(name)) > 0),
    FOREIGN KEY (comparison_id) REFERENCES comparison(id) ON DELETE CASCADE,
    UNIQUE (comparison_id, name)
);

-- Their account is this one of ours. It can be several, and several of theirs can be one of ours.
CREATE TABLE decision_comparison_account (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    comparison_account_id INTEGER NOT NULL,
    account_id INTEGER NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (comparison_account_id) REFERENCES comparison_account(id) ON DELETE RESTRICT,
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_comparison_account ON decision_comparison_account(comparison_account_id);
CREATE INDEX idx_decision_comparison_account_account ON decision_comparison_account(account_id);

-- It is none of ours.
CREATE TABLE decision_comparison_account_none (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    comparison_account_id INTEGER NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (comparison_account_id) REFERENCES comparison_account(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_comparison_account_none ON decision_comparison_account_none(comparison_account_id);

-- The links that are in force.
CREATE VIEW comparison_account_link AS
SELECT DISTINCT comparison_account_id, account_id
FROM decision_comparison_account
JOIN decision_in_force USING (decision_id);

-- For a line of a comparison source, this takes the place of record_line_account.
CREATE TABLE record_line_comparison_account (
    record_line_id INTEGER PRIMARY KEY NOT NULL,
    comparison_account_id INTEGER NOT NULL,
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE CASCADE,
    FOREIGN KEY (comparison_account_id) REFERENCES comparison_account(id) ON DELETE RESTRICT
);

CREATE INDEX idx_record_line_comparison_account ON record_line_comparison_account(comparison_account_id);

-- Count this event of a comparison source as ours.
CREATE TABLE decision_adopt (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE
);
```

**An account of theirs with no link and the same name as one of ours is taken to be that one**, unless a person said it is
none. The rest are listed for a person to link. One that can't be linked, such as Koinly's "External", is simply not compared.

Linking an account, and saying that it is none of ours, are [decisions](history.md#decisions). One account can have several
links, so a new link doesn't replace the others: each is undone by itself. Linking an account that was said to be none of
ours withdraws that, and the reverse. A link to an account that was [merged](entities.md#merging) follows the merge.

### Wallets in the source-format trial

Four real Koinly readings exposed explicit From and To wallet IDs and labels. Of 64,191 rows, 58,336 had one wallet ID
and 5,855 had two. Use the wallet on each populated side for that side's own line. Missing sides can still carry external
address or counterparty evidence. All 18,847 rows in two Accointing readings exposed a wallet name and provider, and 444
carried an associated-transfer ID. The row's wallet supplies the own line. When complementary rows identify two wallets, preserve both own lines and use the association
as matching evidence.

The original GnuCash account tree confirmed that account presence alone cannot identify a wallet. It supplied 2,032 expense,
1,949 income and nine equity postings alongside bank, cash, credit, investment and other asset postings. Carry the source
account type and stable account key and let the strategy mark which account types produce own lines. Preserve other postings
as evidence about the other side.

### The newest source wins

Such a program is exported again and again, so most of its files overlap. Something that was deleted there is missing from the
newer file, and still in the older one.

**Each moment is decided by the newest source that covers it.** A source covers the time from its first event to its last. An
event in an older source, at a time that a newer one covers, only counts if the newer one has it too.

```mermaid
flowchart LR
    subgraph A["<b>Older:</b> everything, 2020 to 2025"]
        direction LR
        A1["2020 to<br/>April 2024"] ~~~ A2["Tax year<br/>2024-25"] ~~~ A3["April 2025<br/>to the end"]
    end
    subgraph B["<b>Newer:</b> one tax year"]
        B1["Tax year<br/>2024-25"]
    end
    A1 --> U["<b>What is compared</b>"]
    B1 --> U
    A3 --> U
```

- **A file for one year doesn't hide the other years.** Nothing has to say whether an export is complete.
- **It covers all accounts, and not only those it mentions.** If an account was renamed or removed over there, its old events
  would otherwise stay for ever, next to the new ones. So an export of a single account hides the others for that time, and
  shouldn't be added.
- **[Newest](records.md#when-records-disagree) means produced last, not added last.** If two were produced at the same moment,
  both count.
- **What a person decided is kept.** Steps [1 and 2](../import-engine/matching.md#steps) of matching find the records of one
  event within a comparison. What was decided about the older one holds for the newer one too.
- **It is worked out, and not stored.** The older source stays as it is. If the newer one is removed, the older one counts
  again.
- **The [report](../import-engine/README.md#the-report) says what stops counting,** before the source is added.

**It can't see a deletion at the very edge.** If the first or the last event was deleted, the newer file starts later or ends
earlier, and no longer covers it. The old event then stays, until a person ignores it or removes the older source.

### Comparing

For each set of linked accounts, their events are paired with our transactions by asset, amount and time. Their accounts and people are
their own, never recognised as ours, but their assets are recognised like any source's, so the two sides name the same ones.

**A transfer within one set of linked accounts is left out**, such as Binance to Binance Earn, as the other side may keep both
as one account. Its two ends are lines in one asset with opposite signs, neither of them exchanged. A trade inside one account
is compared on every line, and so is its fee, even in an asset that it exchanges.

That gives:

| Result | Meaning |
|---|---|
| **Agrees** | The same amount at the same second, or a person said so |
| **Probably agrees** | Near in time, or only when several lines are added up, or at fewer decimal places |
| **Only theirs** | We may lack a transaction |
| **Only ours** | They may lack one. Nothing to do here. |

This is not [matching](../import-engine/matching.md), and is looser on purpose. Such programs round amounts, and sum many
small payouts into one row. Accepting that is safe here, because a wrong pair changes no balance.

### What a person can decide

| Choice | Stored as |
|---|---|
| These agree, or don't | [`decision_same_event`](history.md#decisions). Between a comparison source and ours it only says that they correspond. It never joins them. |
| Ignore this one, such as a spam airdrop | `decision_void` on their record |
| We lack this, so count it | `decision_adopt` |

**Our side of a pair is a record, not a transaction**, as in every [decision](history.md#decisions). If our transaction has
several records, any of them will do. One event against several is several decisions, in one change, and they are one pair.
The same goes for several events against one transaction. Neither these nor ignoring or linking changes a transaction,
unless the event was adopted.

### Adopting an event

Adopting an event doesn't copy it. Its records start to count as evidence, like those of our own sources:

- **All its lines are claims.** A comparison source is not the statement of any account of ours. If the exchange's own file
  arrives later, the two match, and the exchange's own line wins.
- **Its accounts become ours through their links.** Where there is no single link, the person chooses, which is a
  `decision_account` on the line.
- **It follows its source.** If a newer export corrects the amount, so does the transaction. If the event isn't in the newer
  one, or the decision is undone, the transaction goes.

Everything in that event is adopted together, so a trade brings its fee.

**An event that agrees in part adds nothing.** If we have the trade and lack only its fee, the adopted event matches our trade,
and our own lines say what happened. What is missing is added as a payment instead.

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
payslips state for their own periods. If it is only printed for the year so far, a payslip's part is what was added since the
one before it.

- **A period is whole days,** and a payslip's lines count on its pay day, whenever the bank received the money.
- **What the first payslip that we have already counted before it isn't an error,** as with an opening balance.
- **A difference that a [missing payslip](attributes.md#pay-periods) explains** is shown with it, and not as a problem of its own.
- **Rounding agrees:** a penny between payslips, and one unit of the currency with a document for the whole year.

Several documents can state one figure. A P60 and the year's last payslip should also agree with each other, whether or not we
have the payslips in between.

### Trial on payslip totals

Of 211 saved payslip readings, 174 had at least one staged year-to-date label, 157 had both period and year-to-date gross
pay, and 29 had both a period tax label and the canonical year-to-date tax label. Counts are based on the labels that
were stored when the slips were read.

The replay grouped by employer, employee number and UK tax year, then compared adjacent dated readings 25 to 35 days
apart. It used exact decimals and included only dates with a single value for each required figure. The change in stated
total was compared with the current period figure.

| Figure | Agreed | Compared |
|---|---:|---:|
| Gross pay | 41 | 42 |
| Income tax | 29 | 29 |
| Employee National Insurance | 28 | 28 |
| Employer National Insurance | 20 | 20 |
| Employer pension | 12 | 12 |

Both cumulative gross figures in the discrepant comparison were present in the original PDF text. The slips had
nonconsecutive numbered pay periods, despite the dates falling within the replay's 25-to-35-day window. The check
had assumed one period of activity where the printed period markers indicated a gap.

Retain the printed period and cumulative figures as separate evidence for the same named figure. Compare within one job
and tax year and keep a missing statement or missing figure visible in the result. For period-by-period checks use the
pay period number and frequency when they are printed, since a date gap alone does not establish consecutive periods.

## What needs a person

One list can hold everything that is waiting, whichever part of the design it comes from:

| Waiting | Found by |
|---|---|
| [Decisions whose target disappeared](history.md#when-a-reading-loses-a-target) | `decision_unpaired` without a withdrawal |
| Gaps | `record_gap`, less the closed ones |
| Unknown cards and accounts | Lines of our own sources whose account record has an identifier, and that have no `record_line_account` |
| Unclear [assets](assets.md#the-asset-of-a-line) | Lines that have no `record_line_asset` |
| Events [set aside](records.md#3-check) | Own lines of our own sources with no leg |
| [Suggestions](../import-engine/matching.md#suggestions) from matching | `suggestion`, [kept with every change](../import-engine/matching.md#kept-with-every-change) |
| A missing payslip, and pay that no payslip explains | Worked out from the [pay periods](attributes.md#pay-periods) |
| A payment that a person typed, which the account's own statement doesn't list for that day | Worked out |
| Rows and items that can't be read | `sheet_row_error` and `api_item_error` |
| Files and connections that wait for a choice or a login | [Sources](../ui/sources.md) |

Comparisons and checked figures are views of their own. Most of what they show needs nothing done. [To
do](../ui/todo.md) is what a person sees of the list.

### Closing and putting off

Questions aren't stored. Each is worked out from what is missing, so it goes by itself when that arrives. Most answers are
decisions that take away the reason for asking. Two things have to be stored:

```sql
-- "Leave it as it is", for a question that no other decision answers.
CREATE TABLE decision_question_closed (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    kind TEXT NOT NULL CHECK (kind IN ('UNREADABLE', 'NOT_LISTED')),
    -- What the question is about, in the words that the engine finds it by.
    subject TEXT NOT NULL CHECK (length(trim(subject)) > 0),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE
);

-- A setting, not a decision. No foreign key, as there is no table of questions.
CREATE TABLE question_put_off (
    kind TEXT NOT NULL CHECK (length(trim(kind)) > 0),
    subject TEXT NOT NULL CHECK (length(trim(subject)) > 0),
    -- The first day on which it is asked again.
    until_date TEXT NOT NULL,
    PRIMARY KEY (kind, subject)
) WITHOUT ROWID;
```

**The subject is what is asked about, not the payments that it holds up:**

| Question | Subject |
|---|---|
| Whose card, which asset | The identifier, or the institution and the name |
| A gap | Its name, and the account |
| Are these one? | The [keys](records.md#reading-a-source) of the records that were offered |
| Set aside | The keys of its records |
| Rows that can't be read | The source, and the reason |
| Typed, and not listed | The key of the typed record |

- **It has no ids,** as those of records can change when a source is read again. An account or a source is named by what is
  stored to find it by, as in a strategy.
- **Another payment with the same card is the same question,** so it stays put off. Another candidate, or another reason, is a
  new one.
- **Closing is a decision,** so it is in the history and can be withdrawn. **Putting off is a setting:** it has no history,
  but it renews the [database's mark](history.md#knowing-that-something-changed), so other devices get it.
- **A row whose question is gone does nothing.** Those whose day has passed are deleted with the next one that is put off.

## Rules

| # | Rule | Enforced by |
|---|---|---|
| 1 | A line of a comparison source supports a leg only if its event is adopted, and only as a claim. | Writer |
| 2 | A line of a comparison source never has `record_line_account`: an adopted event's accounts are worked out from the links each time. | Writer |
| 3 | A `STATED` line is exactly one of `stated_balance`, `stated_worth` and `stated_total`, and no other line is any. | Writer |
| 4 | A `STATED` line never supports a leg. | Writer |
| 5 | An account of a comparison never has both a link and "none of ours" in force. | Writer |
| 6 | Records of a comparison source are only matched with others of its comparison, unless their event is adopted. | Writer |
| 7 | An event of a comparison counts only if the newest source that covers its time has it. | Worked out |

## Alternatives rejected

**Comparison sources as hidden accounts and transactions of ours.** Everything that works for transactions would work for them
too, including opening one of their wallets like an account. But every balance, list and search would have to leave them out,
and one that forgets shows money twice.

**Copying an event that we lack.** It is easy to understand. But the copy doesn't know when its original is corrected, unless
something keeps the two in step.

**Filling a gap by editing the record.** Then the record would no longer be what the source said, and reading it again would
lose the answer.

**A strategy says that its exports are complete.** The newest file would then replace all earlier ones. But one format serves
for everything and for a single year, so only the file itself shows what it covers.

**Stored results: a flag on each event that agrees.** Every import could make a flag wrong. Only what people decide needs to
last.
