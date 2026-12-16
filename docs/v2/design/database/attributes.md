# Attributes

Status: **for review**. Part of the [database design](README.md).

An **attribute** is a named detail, such as "Category: Groceries" or "Mandate: 0042". A source gives it, or a person types it.

## The one rule

**An attribute is for people to read and search. The app never acts on one.**

If the app needs a fact, the fact has a table of its own, with the checks and keys that it deserves. So a mistyped, renamed or
missing attribute can never change a balance, a match or an account.

| The fact | Is the app's to use? | Kept in |
|---|---|---|
| The bank's id for the payment | Yes, to match it | [`record_transaction_identifier`](records.md#schema) |
| It was declined | Yes, it isn't counted | [`void_record`](records.md#schema) |
| The card it was paid with | Yes, to find the account | [`record_line_account_identifier`](records.md#schema) |
| The fee is missing | Yes, a person is asked | [`record_gap`](reconciliation.md#gaps) |
| This part is income tax | Yes, it is added up | [A figure](#figures) |
| Category, mandate, merchant type, tax code | No | An attribute |

The app may treat all attributes alike: show them, search them, list the values in use, or copy them all into a form. It may
not look for one by its name.

## The model

```mermaid
flowchart LR
    S["<b>A record</b> says<br/>Category: Shopping"] --> T["<b>The transaction</b> shows<br/>Category: Gifts<br/>Mandate: 0042"]
    S2["<b>Another record</b> says<br/>Mandate: 0042"] --> T
    P["<b>A person</b> decides<br/>Category: Gifts"] --> T
```

**A transaction has no attributes of its own.** It shows those of its records, with what a person decided on top:

1. A person's latest decision about that name, whether it sets a value or removes it.
2. Else the value from the newest of its records that gives that name. A void record counts like any other.

This is the order that [everything else](records.md#when-records-disagree) follows. An older value is still shown under its
own record. Two records that disagree about an attribute don't need a person, as no balance depends on it.

## Schema

```sql
-- What a detail is called. The same name is the same detail, whichever source gives it.
CREATE TABLE attribute_name (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK (length(trim(name)) > 0)
);

-- A detail that a source gives about an event.
CREATE TABLE record_attribute (
    record_id INTEGER NOT NULL,
    attribute_name_id INTEGER NOT NULL,
    value TEXT NOT NULL CHECK (length(trim(value)) > 0),
    PRIMARY KEY (record_id, attribute_name_id),
    FOREIGN KEY (record_id) REFERENCES source_record(id) ON DELETE CASCADE,
    FOREIGN KEY (attribute_name_id) REFERENCES attribute_name(id) ON DELETE RESTRICT
) WITHOUT ROWID;

CREATE INDEX idx_record_attribute_value ON record_attribute(attribute_name_id, value);

-- A person added this detail, or corrected it.
CREATE TABLE decision_attribute (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    attribute_name_id INTEGER NOT NULL,
    value TEXT NOT NULL CHECK (length(trim(value)) > 0),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (attribute_name_id) REFERENCES attribute_name(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_attribute_value ON decision_attribute(attribute_name_id, value);

-- A person took this detail away.
CREATE TABLE decision_attribute_removed (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    attribute_name_id INTEGER NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (attribute_name_id) REFERENCES attribute_name(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_attribute_removed_name ON decision_attribute_removed(attribute_name_id);

-- A detail that a person gave an account.
CREATE TABLE account_attribute (
    account_id INTEGER NOT NULL,
    attribute_name_id INTEGER NOT NULL,
    value TEXT NOT NULL CHECK (length(trim(value)) > 0),
    PRIMARY KEY (account_id, attribute_name_id),
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE CASCADE,
    FOREIGN KEY (attribute_name_id) REFERENCES attribute_name(id) ON DELETE RESTRICT
) WITHOUT ROWID;

CREATE INDEX idx_account_attribute_name ON account_attribute(attribute_name_id);

CREATE TABLE person_attribute (
    person_id INTEGER NOT NULL,
    attribute_name_id INTEGER NOT NULL,
    value TEXT NOT NULL CHECK (length(trim(value)) > 0),
    PRIMARY KEY (person_id, attribute_name_id),
    FOREIGN KEY (person_id) REFERENCES person(id) ON DELETE CASCADE,
    FOREIGN KEY (attribute_name_id) REFERENCES attribute_name(id) ON DELETE RESTRICT
) WITHOUT ROWID;

CREATE INDEX idx_person_attribute_name ON person_attribute(attribute_name_id);
```

## Names

- **A name doesn't say where it came from.** It is "Category", not "Wise category". The record already knows its source, and
  one search then finds the groceries of every bank.
- **It is what a person would call it,** as it is shown as it is.
- **A strategy chooses the names,** and can be changed. Its sources are then [read again](records.md#reading-a-source). A name
  that nothing uses any more goes.

Values are text. Nothing is calculated from them, so they have no other type.

## Whole records only

A line has no attributes, and neither does a leg or a sub-leg. A transaction then has one short list to show, and nobody has
to ask which of its parts "Category" describes.

A record can be made from several rows that say different things, such as the three rows of a trade with a remark each. The
strategy picks one. The rows themselves are a click away, because every line [links to its source](content.md).

**One value for each name.** Several labels on one transaction, such as "holiday" and "work", are a way of sorting
transactions. That belongs with categories.

## Accounts and people

These are not rebuilt from records, so their attributes are simply what a person typed. The facts the app uses about them,
such as bank details, an account's location or whose fees it collects, are not attributes. They belong to the accounts design.

Another kind of object gets a table of this shape when somebody needs one.

## History

Attributes have no history of their own. They are part of the history of what they describe:

| Attribute of | Why it has this value | What it was before |
|---|---|---|
| A record | Its source | The [earlier version](history.md#earlier-versions) of its transaction |
| A transaction, by a person | The decision, and its change | The earlier version, and the older decisions |
| An account or a person | The change | `account_version`, `person_version` |

An earlier version holds the attributes as they were shown, with their names as text. Editing an account's name and two of its
attributes at once is one change, and one entry in its history.

### Every edit is kept

A person's edit never overwrites the one before. Each is a new decision, with the time and device of its change. Suppose a bank
says "Shopping", and a person then changes their mind a few times:

| When | What happened | What is stored | Shown |
|---|---|---|---|
| 5 January | The file is added | `record_attribute`: Shopping | Shopping |
| 10 January | Changed to Gifts | Decision 1, with `decision_attribute`: Gifts | Gifts |
| 12 January | Changed to Travel | Decision 2, with `decision_attribute`: Travel | Travel |
| 20 January | Removed | Decision 3, with `decision_attribute_removed` | *nothing* |
| 21 January | The removal is undone | `decision_withdrawal` of decision 3 | Travel |

The audit trail is these rows in order. Reading the file again changes none of them.

An account or a person has no record underneath, so an edit does replace the value in `account_attribute` or `person_attribute`.
There, each save that alters something first keeps a version of the whole account or person, and the trail is the difference
between one version and the next.

## Figures

A payslip prints "Tax paid this year: £4,120". To [check it](reconciliation.md#checking-totals), the app has to find the
income tax on each payslip, whatever words the employer uses. The app acts on that, so it isn't an attribute. It is a
**figure**:

```sql
-- The line counts towards this figure of this subject: the income tax of one employment.
CREATE TABLE record_line_figure (
    record_line_id INTEGER PRIMARY KEY NOT NULL,
    subject TEXT NOT NULL CHECK (length(trim(subject)) > 0),
    figure TEXT NOT NULL CHECK (length(trim(figure)) > 0),
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE CASCADE
);

CREATE INDEX idx_record_line_figure ON record_line_figure(subject, figure);

-- The same, for part of a line.
CREATE TABLE record_sub_line_figure (
    record_sub_line_id INTEGER PRIMARY KEY NOT NULL,
    subject TEXT NOT NULL CHECK (length(trim(subject)) > 0),
    figure TEXT NOT NULL CHECK (length(trim(figure)) > 0),
    FOREIGN KEY (record_sub_line_id) REFERENCES record_sub_line(id) ON DELETE CASCADE
);

CREATE INDEX idx_record_sub_line_figure ON record_sub_line_figure(subject, figure);
```

The subject and the figure are the same words that a [stated total](reconciliation.md#stated-figures) uses. For a payslip of
the employment `Acme #1234`:

| Read from the payslip | Kept as | Figure |
|---|---|---|
| The employer pays | Claimed line, −3,000 | Gross pay |
| Overtime, 200 of it | Part of that line | *none* |
| Income tax | Part of the line to HMRC, +400 | Income tax |
| National Insurance | Part of the line to HMRC, +200 | National Insurance |
| A student loan repayment | Claimed line, +50 | Student loan |
| Gross pay this month | Stated total, −3,000, for the month | Gross pay |
| Tax paid this year | Stated total, +4,120, since 6 April | Income tax |

- **A stated total is signed like the lines it counts.** Gross pay leaves the employer, so it is negative. A tax refund makes
  the total smaller, as it should.
- **The pay period comes from the stated totals,** as each has a first and a last moment. That is how a missing payslip is
  noticed. What the payslip calls it, "Month 8", is an attribute.
- **A line and its own part never have the same figure,** or it would count twice.

## Rules

| # | Rule | Enforced by |
|---|---|---|
| 1 | No code looks for an attribute by its name. | Review: built-in strategies are the only code that names one |
| 2 | A record gives each name one value. | Schema |
| 3 | Attributes never take part in matching, in recognising accounts or in a balance. | Types: those steps aren't given them |
| 4 | A line and its sub-lines don't share a figure. | Writer |

## Still to design

- **The original amount of a foreign payment.** "Paid as 12.50 USD" can help to match the other side, so it belongs with
  payments in two currencies, not here.
- **Merging two accounts that both have a name,** with different values. That is part of how accounts are merged.

## Alternatives rejected

**One attribute table for every kind of object,** with a column for the kind. It is one table instead of several. But the
database couldn't check that the object exists, or delete its attributes with it.

**Attributes stored on the transaction.** They would be quicker to read. But they would be copies of what the records say, to
be kept in step whenever a record comes or goes.

**A link to the source's cell instead of a copy of its value.** It would save space. But a value can come from several cells
or be tidied up on the way, and searching would have to go through the source content.

**Everything in the source as an attribute.** Nothing would be lost, but nothing is lost now: the source is kept. A list of
forty details hides the two worth reading.

**Types for attributes: text, number, date.** Nothing is calculated from them, so there is nothing for a type to protect.
