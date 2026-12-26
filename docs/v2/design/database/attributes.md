# Attributes

Status: **for review**. Part of the [database design](README.md).

An **attribute** is a named detail, such as "Bank's category: Groceries" or "Mandate: 0042". A source gives it, or a person
types it.

## The one rule

**An attribute is for people to read and search. The app never acts on one.**

If the app needs a fact, the fact has a table of its own, with the checks and keys that it deserves. So a mistyped, renamed or
missing attribute can never change a balance, a match or an account.

| The fact | Is the app's to use? | Kept in |
|---|---|---|
| The bank's id for the payment | Yes, to match it | [`transaction_record_identifier`](records.md#schema) |
| It was declined | Yes, it isn't counted | [`void_record`](records.md#schema) |
| The card it was paid with | Yes, to find the account | [`entity_record_identifier`](entities.md#what-was-said) |
| The fee is missing | Yes, a person is asked | [`record_gap`](reconciliation.md#gaps) |
| This part is income tax | Yes, it is added up | [A figure](#figures) |
| What the payment was for, as a person sees it | Yes, spending is added up by it | [`decision_category`](categories.md) |
| The bank's own category, mandate, merchant type, tax code | No | An attribute |

The app may treat all attributes alike: show them, search them, list the values in use, or copy them all into a form. It may
not look for one by its name.

## The model

```mermaid
flowchart LR
    S["<b>A record</b> says<br/>Bank's category: Shopping"] --> T["<b>The transaction</b> shows<br/>Bank's category: Gifts<br/>Mandate: 0042"]
    S2["<b>Another record</b> says<br/>Mandate: 0042"] --> T
    P["<b>A person</b> decides<br/>Bank's category: Gifts"] --> T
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
    FOREIGN KEY (record_id) REFERENCES transaction_record(id) ON DELETE CASCADE,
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

-- A detail that a person gave an account, a person or an asset.
CREATE TABLE entity_attribute (
    entity_id INTEGER NOT NULL,
    attribute_name_id INTEGER NOT NULL,
    value TEXT NOT NULL CHECK (length(trim(value)) > 0),
    PRIMARY KEY (entity_id, attribute_name_id),
    FOREIGN KEY (entity_id) REFERENCES entity(id) ON DELETE CASCADE,
    FOREIGN KEY (attribute_name_id) REFERENCES attribute_name(id) ON DELETE RESTRICT
) WITHOUT ROWID;

CREATE INDEX idx_entity_attribute_name ON entity_attribute(attribute_name_id);
```

## Names

- **A name doesn't say where it came from.** It is "Bank's category", not "Wise category". The record already knows its
  source, and one search then finds the groceries of every bank.
- **It is what a person would call it,** as it is shown as it is.
- **A strategy chooses the names,** and can be changed. Its sources are then [read again](records.md#reading-a-source). A name
  that nothing uses any more goes.

Values are text. Nothing is calculated from them, so they have no other type.

## Whole records only

A line has no attributes, and neither does a leg or a sub-leg. A transaction then has one short list to show, and nobody has
to ask which of its parts "Merchant type" describes.

A record can be made from several rows that say different things, such as the three rows of a trade with a remark each. The
strategy picks one. The rows themselves are a click away, because every line [links to its source](content.md).

**One value for each name.** Several labels on one transaction, such as "holiday" and "work", are a way of sorting
transactions, and so is a [category](categories.md), of which each has one. Labels can be added if somebody needs them.

## Entities

Accounts, people and assets have attributes too: simply what a person typed. The facts the app uses about them, such as bank
details, an account's location or a currency's code, are not attributes. They are part of [entities](entities.md).

[Exchange orders](orders.md) have a table of this shape too. Anything else gets one when somebody needs it.

## History

Attributes have no history of their own. They are part of the history of what they describe:

| Attribute of | Why it has this value | What it was before |
|---|---|---|
| A record | Its source | The [earlier version](history.md#earlier-versions) of its transaction |
| A transaction, by a person | The decision, and its change | The earlier version, and the older decisions |
| An entity | Its [history](entities.md#history) | The same: each old value is a row |

An earlier version holds the attributes as they were shown, with their names as text. Editing an account's name and two of its
attributes at once is one change, and the app shows it as one.

### Every edit is kept

A person's edit never overwrites the one before. Each is a new decision, with the time and device of its change. Suppose a
bank says "Shopping", and a person then changes their mind a few times:

| When | What happened | What is stored | Shown |
|---|---|---|---|
| 5 January | The file is added | `record_attribute`: Shopping | Shopping |
| 10 January | Changed to Gifts | Decision 1, with `decision_attribute`: Gifts | Gifts |
| 12 January | Changed to Travel | Decision 2, with `decision_attribute`: Travel | Travel |
| 20 January | Removed | Decision 3, with `decision_attribute_removed` | *nothing* |
| 21 January | The removal is undone | `decision_withdrawal` of decision 3 | Travel |

The audit trail is these rows in order. Reading the file again changes none of them.

An entity's attributes have no record underneath, so an edit does replace the value in `entity_attribute`. The old and the new
value are both kept in its [history](entities.md#history), as two rows of one change.

## Figures

A payslip prints "Tax paid this year: £4,120". To [check it](reconciliation.md#checking-totals), the app has to find the
income tax on each payslip, whatever words the employer uses. The app acts on that, so it isn't an attribute. It is a
**figure**:

```sql
-- The line counts towards this figure of this subject: the income tax of one employment. It can count towards several.
CREATE TABLE record_line_figure (
    record_line_id INTEGER NOT NULL,
    subject TEXT NOT NULL CHECK (length(trim(subject)) > 0),
    figure TEXT NOT NULL CHECK (length(trim(figure)) > 0),
    PRIMARY KEY (record_line_id, subject, figure),
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE CASCADE
);

CREATE INDEX idx_record_line_figure ON record_line_figure(subject, figure);

-- The same, for part of a line.
CREATE TABLE record_sub_line_figure (
    record_sub_line_id INTEGER NOT NULL,
    subject TEXT NOT NULL CHECK (length(trim(subject)) > 0),
    figure TEXT NOT NULL CHECK (length(trim(figure)) > 0),
    PRIMARY KEY (record_sub_line_id, subject, figure),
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
| 100 given up for a pension | Part of the line to the pension, +100 | Gross pay, and Given up for Harbour Pension |
| Income tax | Part of the line to HMRC, +400 | Income tax |
| National Insurance | Part of the line to HMRC, +200 | National Insurance |
| A student loan repayment | Claimed line, +50 | Student loan |
| Gross pay this month | Stated total, −3,000, for the month | Gross pay |
| Tax paid this year | Stated total, +4,120, since 6 April | Income tax |
| Given up this year | Stated total, +1,200, since 6 April | Given up for Harbour Pension |

- **A stated total is signed like the lines it counts.** Gross pay leaves the employer, so it is negative. A tax refund makes
  the total smaller, as it should.
- **A line can have several figures.** What is given up for a pension takes from the gross pay, and a payslip also totals it
  by itself. So it counts towards both. It is named after the pension, so a label that a payroll changes is still one total.
- **A line and its own part never have the same figure,** or it would count twice.

## Pay periods

A missing payslip is noticed by the hole that it leaves, so the app has to know which days each payslip is for:

```sql
-- The days that the record pays for, both included, and the first day of the year that they are counted in: 6 April for
-- a British tax year. A payslip that doesn't say has its pay day as both.
CREATE TABLE record_pay_period (
    record_id INTEGER PRIMARY KEY NOT NULL,
    first_date TEXT NOT NULL,
    last_date TEXT NOT NULL,
    year_start TEXT NOT NULL,
    CHECK (year_start <= first_date AND first_date <= last_date),
    FOREIGN KEY (record_id) REFERENCES transaction_record(id) ON DELETE CASCADE
);
```

- **What the payslip calls it is an attribute,** "Month 8". The strategy works out the days from it.
- **It isn't the period of a stated total.** Two payslips can be for one month, such as pay and a bonus, and each has a gross pay
  of its own. So a payslip's own totals are for its pay day.

A person can say that there was no payslip for a hole, after unpaid leave, say. It is a decision about the payslip before the
hole, so it stays when that payslip's file is read again:

```sql
-- There was no payslip for the days, after the payslip of the decision's record.
CREATE TABLE decision_no_payslip (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    first_date TEXT NOT NULL,
    last_date TEXT NOT NULL,
    CHECK (first_date <= last_date),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE
);
```

## Rules

| # | Rule | Enforced by |
|---|---|---|
| 1 | No code looks for an attribute by its name. | Review: built-in strategies are the only code that names one |
| 2 | A record gives each name one value. | Schema |
| 3 | Attributes never take part in matching, in recognising accounts or in a balance. | Types: those steps aren't given them |
| 4 | A line and its sub-lines don't share a figure. | Writer |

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

## Built-in strategy attribute inventory

The v1 strategies currently give the following keys to transactions or entities. Strategies for v2 use the
names in the middle column for details an individual might look up. The last column records how the other
keys are represented, so they do not influence the engine through its attribute interface.

| Strategy and v1 key | Attribute name | Structured fact or omission |
|---|---|---|
| Monzo: `Monzo Category` | Bank's category | |
| Monzo: `Notes and #tags`, `Address`, `Receipt`, `Type` | Notes and tags; Merchant address; Receipt; Transaction type | |
| Monzo: `Monzo Transaction ID`, `Emoji` | | Transaction identifier; decorative emoji omitted |
| Marcus: `marcus-row-id`, `account-account-number` | | Transaction identifier; account identifier |
| PayPal: `paypal-type`, `paypal-item-title`, `paypal-event-code`, `paypal-payer-email` | Transaction type; Item title; Event code; Payer email | |
| PayPal: `paypal-status`, `paypal-transaction-id`, `paypal-fee` | | Outcome; transaction identifier; fee leg |
| Wise: `wise-category`, `wise-type`, `wise-exchange-rate`, `note`, `wise-created-by` | Bank's category; Transaction type; Quoted exchange rate; Note; Created by | |
| Wise: `wise-id`, `wise-status`, `wise-direction`, `wise-card-last4` | | Transaction identifier; outcome; direction of legs; card identifier |
| Revolut: `revolut-type`, `revolut-row-id` | Transaction type | Row identifier |
| Amex: `amex-process-date`, `amex-merchant-type`, `amex-exchange-rate` | Process date; Merchant type; Quoted exchange rate | |
| Amex: `amex-reference`, `amex-statement-line`, `amex-foreign-amount`, `amex-foreign-fee` | | Transaction identifiers; exchange and fee legs |
| Barclaycard: `barclaycard-subcategory`, `barclaycard-memo` | Bank's category; Memo | |
| Barclaycard: `barclaycard-fitid`, `barclaycard-card-number` | | Transaction identifier; card identifier |
| Santander: `santander-transaction-type`, `santander-reference`, `santander-mandate`, `santander-posted-date` | Transaction type; Payment reference; Mandate; Posted date | |
| Curve: `curve-mcc`, `curve-category`, `curve-notes` | Merchant category code; Bank's category; Note | |
| Curve: `curve-funding-card`, `curve-card-name`, `curve-fee`, `curve-foreign-amount`, `curve-foreign-currency`, `card-last4` | | Card identifiers and names; fee and exchange legs |
| Celsius: `celsius-type`, `celsius-original-reward-coin`, `celsius-original-reward-amount` | Transaction type; Original reward asset; Original reward amount | |
| Celsius: `celsius-id`, `celsius-usd-value` | | Transaction identifier; stated worth |
| Koinly: `koinly-type`, `koinly-tag`, `koinly-method` | Transaction type; Classification; Import method | |
| Koinly: `koinly-id`, `koinly-tx-hash`, `koinly-parent-id` | | Transaction identifiers and the grouping of related records |
| Accointing: `accointing-type`, `accointing-classification` | Transaction type; Classification | |
| Accointing: `accointing-id`, `accointing-tx-hash` | | Transaction identifiers |
| Binance: `binance-operation`, `binance-remark` | Transaction type; Remark | |
| Binance: `binance-user-id` | | Account identifier |
| Crypto.com: `cryptocom-kind` | Transaction type | |
| Crypto.com: `cryptocom-txn-currency`, `cryptocom-txn-amount`, `cryptocom-to-currency`, `cryptocom-to-amount` | | Legs and exchanged assets |
| Crypto.com: `cryptocom-native-currency`, `cryptocom-native-amount`, `cryptocom-usd-amount`, `cryptocom-hash` | | Stated worth; transaction identifier |
| Freetrade: `freetrade-type`, `freetrade-venue` | Transaction type; Trading venue | |
| Freetrade: `freetrade-order-id`, `freetrade-ticker`, `freetrade-isin`, `freetrade-stamp-duty`, `freetrade-fx-fee`, `freetrade-withheld-tax` | | Order link; asset identifiers; fee and tax legs |
| Bybit: `bybit-type`, `bybit-description`, `bybit-contract` | Transaction type; Note; Contract | |
| Bybit: `bybit-uid` | | Account identifier |
| GnuCash and Money Manager: `gnucash_id`, `mm_id` | | Transaction identifiers and SQLite row provenance |
| Starling: `starling-transaction-id` | | Transaction identifier |
| Monzo, Wise and Starling: `monzo-external-id`, `wise-external-id`, `starling-external-id` | | Person identifiers |
| Payslip: `payslip-period` | Pay period | |
| Payslip: `payslip-line-id`, `payslip`, `payslip-line` | | Transaction identifier; figure subject and figure |
| P60: `p60-tax-code`, `p60-ni-letter`, `p60-ni-bands` | Tax code; National Insurance category; National Insurance bands | |
| P60: `p60-line-id`, `p60`, `p60-line` | | Transaction identifier; figure subject and figure |

For other built-in strategies, no record attributes are emitted by their v1 rules. The raw cells and response
paths remain available, including the excluded display details.
