# Assets

Status: **for review**. Part of the [database design](README.md).

An **asset** is anything that an account can hold a quantity of: pounds, bitcoin, units of a fund, a house.

Assets are [entities](entities.md), like accounts and people. Their names, identifiers, sources, merging and history are
described there. This page is about what only they have.

## An asset, or an account?

**An asset is what is held. An account is where it is held, or whom it is owed to.** A pension, a loan and a mortgage are
therefore accounts, and need no kind of asset:

| We have | Account | Asset and quantity |
|---|---|---|
| Savings | The savings account | 500 GBP |
| Crypto | The exchange, or the wallet | 0.5 BTC |
| Shares or a fund | The broker | 12 units of the fund |
| A pension | The pension plan | Units of its funds, or GBP |
| A loan or a mortgage | The lender's account | −150,000 GBP |
| A house | "Home", with its owners | 1 of that house |

So all of them are made of [legs](transactions.md), and one sum gives what each account holds. What a fund or a house is
*worth* is [another question](#what-something-is-worth).

## Schema

```mermaid
erDiagram
    entity ||--o| asset : "is"
    entity_record ||--o{ entity_record_fact : "states"
    entity_record_fact ||--o| asset_record_kind : "is a kind of asset"
    entity_record_fact ||--o| asset_record_decimals : "is a number of decimals"
    source ||--o| source_catalog : "is a list of what exists"
    record_line }o--|| entity_record : "is in"
    record_line ||--o| record_line_asset : "is taken to be in"
    record_line_asset }o--|| asset : ""
    asset ||--o{ leg : "is measured in"
    decision ||--o| decision_asset : "corrects a line"
    decision ||--o| decision_asset_symbol : "shows it as"
    decision_asset }o--|| asset : ""
    decision_asset_symbol }o--|| asset : ""
```

```sql
-- An entity of kind ASSET. What has an amount, such as a leg, points here.
CREATE TABLE asset (
    id INTEGER PRIMARY KEY NOT NULL,
    -- What is shown after an amount, worked out as described in "Names and symbols". Two assets can have the same one.
    symbol TEXT NOT NULL CHECK (length(trim(symbol)) > 0),
    FOREIGN KEY (id) REFERENCES entity(id) ON DELETE CASCADE
);

-- What sort of asset a source says it is.
CREATE TABLE asset_record_kind (
    fact_id INTEGER PRIMARY KEY NOT NULL,
    asset_kind TEXT NOT NULL CHECK (asset_kind IN ('CURRENCY', 'CRYPTO', 'SECURITY', 'PROPERTY')),
    FOREIGN KEY (fact_id) REFERENCES entity_record_fact(id) ON DELETE CASCADE
);

-- How many decimals its amounts are usually written with: 2 for GBP, 0 for JPY.
CREATE TABLE asset_record_decimals (
    fact_id INTEGER PRIMARY KEY NOT NULL,
    decimals INTEGER NOT NULL CHECK (decimals BETWEEN 0 AND 18),
    FOREIGN KEY (fact_id) REFERENCES entity_record_fact(id) ON DELETE CASCADE
);

-- The source lists what exists, and not what anybody has: a catalogue of assets, or names from another database.
-- It makes currencies available for setup and supplies evidence for other entities as they are used.
CREATE TABLE source_catalog (
    source_id INTEGER PRIMARY KEY NOT NULL,
    FOREIGN KEY (source_id) REFERENCES source(id) ON DELETE CASCADE
);

-- The asset we take a line to be in: its asset record's, after any merge, unless a person decided otherwise for this line.
-- This is a conclusion, and is worked out again when assets change. While it is unclear, it has no row.
CREATE TABLE record_line_asset (
    record_line_id INTEGER PRIMARY KEY NOT NULL,
    asset_id INTEGER NOT NULL,
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE CASCADE,
    FOREIGN KEY (asset_id) REFERENCES asset(id) ON DELETE RESTRICT
);

CREATE INDEX idx_record_line_asset ON record_line_asset(asset_id);

-- The line is really in this asset.
CREATE TABLE decision_asset (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    record_line_id INTEGER NOT NULL,
    asset_id INTEGER NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE RESTRICT,
    FOREIGN KEY (asset_id) REFERENCES asset(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_asset ON decision_asset(asset_id);
CREATE INDEX idx_decision_asset_line ON decision_asset(record_line_id);

-- Of the asset's identifiers, the one to show as its symbol.
CREATE TABLE decision_asset_symbol (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    asset_id INTEGER NOT NULL,
    type_id INTEGER NOT NULL,
    value TEXT NOT NULL CHECK (length(trim(value)) > 0),
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (asset_id) REFERENCES asset(id) ON DELETE RESTRICT,
    FOREIGN KEY (type_id) REFERENCES entity_identifier_type(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_asset_symbol ON decision_asset_symbol(asset_id);
```

An asset has many names, but one kind and one number of decimals. If sources disagree, what a person typed comes first, then
the newest source:

```sql
CREATE VIEW asset_kind AS
SELECT asset_id, asset_kind
FROM (
    SELECT entity_record_entity.entity_id AS asset_id, said.asset_kind,
        ROW_NUMBER() OVER (
            PARTITION BY entity_record_entity.entity_id
            ORDER BY typed_entity_record.entity_id IS NULL, source.produced_at DESC, said.asset_kind
        ) AS position
    FROM asset_record_kind AS said
    JOIN entity_record_fact ON entity_record_fact.id = said.fact_id
    JOIN entity_record ON entity_record.id = entity_record_fact.entity_record_id
    JOIN source ON source.id = entity_record.source_id
    JOIN entity_record_entity ON entity_record_entity.entity_record_id = entity_record.id
    LEFT JOIN typed_entity_record ON typed_entity_record.entity_record_id = entity_record.id
)
WHERE position = 1;

CREATE VIEW asset_decimals AS
SELECT asset_id, decimals
FROM (
    SELECT entity_record_entity.entity_id AS asset_id, said.decimals,
        ROW_NUMBER() OVER (
            PARTITION BY entity_record_entity.entity_id
            ORDER BY typed_entity_record.entity_id IS NULL, source.produced_at DESC, said.decimals
        ) AS position
    FROM asset_record_decimals AS said
    JOIN entity_record_fact ON entity_record_fact.id = said.fact_id
    JOIN entity_record ON entity_record.id = entity_record_fact.entity_record_id
    JOIN source ON source.id = entity_record.source_id
    JOIN entity_record_entity ON entity_record_entity.entity_record_id = entity_record.id
    LEFT JOIN typed_entity_record ON typed_entity_record.entity_record_id = entity_record.id
)
WHERE position = 1;
```

## The asset of a line

**A line points at what its source called the asset, never at our asset.** "XBT" is what Kraken said. That it means Bitcoin is
our conclusion, and can be wrong.

```mermaid
flowchart LR
    K["<b>Kraken</b><br/>−0.5 XBT"] --> KR["<b>Asset record</b><br/>Kraken asset code XBT"]
    C["<b>Coinbase</b><br/>+0.5 BTC"] --> CR["<b>Asset record</b><br/>Coinbase asset code BTC"]
    L["<b>Asset catalogue</b>"] --> LR["<b>Asset record</b><br/>Bitcoin, ticker BTC,<br/>Kraken asset code XBT"]
    KR --> A["<b>Asset</b><br/>Bitcoin"]
    CR --> A
    LR --> A
```

- **Every line has an asset record,** as an amount of nothing in particular means nothing. If a bank's file never says that it
  is in pounds, its strategy does, and the fact has no place.
- **The asset is worked out** by [recognising](../import-engine/accounts.md#assets) it, together with accounts and before
  matching.
- **If it is unclear, a person is asked,** and the event is [set aside](records.md#3-check) until then. A leg always has an
  asset, and a wrong one would be hard to notice.

## Identifiers

| Type | Shareable | Example |
|---|---|---|
| Currency code | No | `GBP`, as in ISO 4217 |
| Ticker | Yes | `BTC`, `LUNA` |
| ISIN | No | `IE00B4L5Y983` |
| Contract address | No | The chain, and the address of the token on it |
| One provider's own code or id | No | Kraken asset code `XBT`, Koinly asset id `3960` |
| One provider's code, if it gives an id as well | Yes | Koinly asset code `LUNA` |

**A code belongs to the source that uses it.** A file says `LUNA` without saying whether that is a ticker, and two coins have
had that one. So a strategy passes it on as that provider's, such as "Crypto.com asset code". If a person says what it means,
that settles it for everything from Crypto.com, and for nobody else.

**An id goes before a code.** Koinly writes `LUNA;3960` for one coin and `LUNA;6089` for the other. The number is never used
for two, so the strategy passes on both parts, and [what the number means](../import-engine/accounts.md#a-code-with-an-id)
decides.

**There is nothing called an alias.** `XBT` is an identifier of Bitcoin, and `POUND STERLING` is a name of GBP, like any
other. A screen can still list them under "Also known as".

## Names and symbols

An asset is shown by its name in lists, `Bitcoin`, and by its **symbol** after an amount, `0.5 BTC`. The symbol is the one a
person chose, if the asset still has it, else its currency code, else its ticker, else another identifier that is made to be
read, such as a provider's code, else its name.

Two assets can have one symbol. Where both could be meant, the name is shown as well.

## Kinds

| Kind | Examples |
|---|---|
| `CURRENCY` | Pounds, euros |
| `CRYPTO` | Bitcoin, a token |
| `SECURITY` | A share, a fund, a bond |
| `PROPERTY` | A house, a car, a painting |

- **A kind is for finding and grouping,** and later for knowing where a price comes from. No balance or match depends on it.
- **It can be missing.** A source may name an asset that no other source describes. It then works like any other, and is
  listed as "other" until somebody says what it is.
- **A new kind is a new value in the list,** such as a commodity.

## The catalogue

A catalogue lists the assets that exist, with their names, codes, kinds and decimals. It is a [source](records.md) like any
other: a file that can be read, replaced by a newer one, and shown as the place where "Kraken calls it XBT" comes from.

**Currencies with a currency code are available as soon as the catalogue is added**, so a new database can choose a
default before importing any statements. Other entries are read into records when another source gives their code or name,
or when a person picks them. All matching entries are included, so that two coins with one ticker are both there to be
asked about. The rest stays in the file, where it can be searched.

**It gives a code only to the asset that is normally meant by it.** Thousands of coins exist, and several call themselves
`BTC`. If the catalogue listed it for all of them, a person would be asked about every common code. So it lists `BTC` for
Bitcoin, and the others by their names and contract addresses. Where the meaning really is in doubt, as with `LUNA`, it lists
the code for both, or says what each provider means. This is a matter for whoever publishes it, so the engine needs no rule
for which asset is better known.

The published v2 catalogue has a checksum index and separate strategy, asset and location JSON files. The asset file is kept
whole, and each materialised entry is linked to its position in that file. The same file can list people and accounts,
which is how [names go to another database](entities.md#taking-names-to-another-database). The catalogue source can be
replaced by a newer file of the same name in one import preview.

Without a catalogue everything still works. Assets are then called by the codes that the sources use, and a person has to say
that `XBT` and `BTC` are one.

## Amounts

**Every amount is in units of 10⁻¹⁸ of its asset, whichever asset it is.** £1.00 is `1000000000000000000`.

- **An amount can be read before the asset is known,** and stays right when a line turns out to be in another asset.
- **No asset has a setting that changes what its amounts mean.** The number of decimals is only for showing them.
- **An amount with more than 18 decimals is not rounded.** Its row is reported as one that could not be read,
  and a request a person or a program makes with such an amount is refused. Zeros at the end are not extra precision.

They are shown with the usual number of decimals, and with more if the amount has more, so nothing is hidden. If no source
says what is usual, all the decimals there are.

## Worked examples

### Buying a house

A £200,000 house, with £50,000 from savings and the rest from a mortgage.

| Leg | Account | Asset | Amount |
|---|---|---|---|
| 1 | Bank | GBP | −50,000 |
| 2 | Mortgage | GBP | −150,000 |
| 3 | Seller | GBP | +200,000 |
| 4 | Seller | The house | −1 |
| 5 | Home | The house | +1 |

Both assets add up to zero, so it isn't even an exchange. Half of a house is an amount of 0.5. The bank only knows about leg
1, the lender about leg 2, and a person types the rest.

### Paying the mortgage

£900 is paid, of which £300 is interest. The lender's statement prints the interest as a line of its own.

| Leg | Account | Amount |
|---|---|---|
| 1 | Bank | −900 |
| 2 | Mortgage | +900 |
| 3 | Mortgage *(interest)* | −300 |
| 4 | Interest paid | +300 |

The balance goes from −150,000 to −149,400. If the interest is charged on another day than the payment, these are two
transactions.

### Buying units of a fund

| Leg | Account | Asset | Amount |
|---|---|---|---|
| 1 | Broker | GBP | −1,203 |
| 2 | Broker | The fund | +12 |
| 3 | Broker Fees | GBP | +3 |

This is an [exchange](transactions.md#a-trade-with-the-fee-in-a-third-asset) of £1,200 for 12 units. A pension that lists its
units is the same. One that only says what it is worth has that [stated](#what-something-is-worth).

## Rules

Those for [all entities](entities.md#rules) apply, and:

| # | Rule | Enforced by |
|---|---|---|
| 1 | Every record line has an asset record. | Schema, and the writer for its kind |
| 2 | A line without a known asset supports no leg. | Writer |
| 3 | Every amount is in units of 10⁻¹⁸. | Writer |
| 4 | Catalogue currencies with a currency code are available for setup. Other catalogue assets need another source. | Writer |
| 5 | Two assets that were exchanged for each other can't be merged. | Writer, as for all entities |

## What something is worth

**The app has no prices.** Each asset is counted in its own units, and amounts of different assets are never added up. So
there is no total over several currencies.

**What a source says an account is worth is kept as [something stated](reconciliation.md#what-an-account-is-worth).** A
pension that only gives a value, or a house, can then be shown with it, next to what was paid in. No payment is made up to
explain the difference.

## Holdings that change by themselves

They are ordinary transactions, as the broker's statement has them:

| What happened | Legs |
|---|---|
| A coin was replaced by another | An exchange: −100 of the old, +100 of the new |
| Shares were split, ten for one | Broker +90 shares, the company −90 |
| A fund closed | An exchange of its units for money |

A rule on the asset itself, "since June, each counts as ten", would be one row. But every older balance would change, and no
longer agree with the statements of the time.

## Terms of a loan

Its rate and its end are [attributes](attributes.md#entities), until something is calculated from them.

## Names and codes that need a person

- **A name with more words after it.** Barclaycard writes the country after the currency: `EURO FRANCE`. Where the name ends
  is known neither to the strategy nor to the catalogue, and a pattern in a catalogue would hold for every source. So a person
  is asked once, and answers with a [pattern](entities.md#names), `EURO .*`.
- **A code that changed its meaning.** `LUNA` was another coin until May 2022. The old one is now called `LUNC`. Providers
  mostly tell the two apart themselves:

  | | The old coin | The new one |
  |---|---|---|
  | Crypto.com | `LUNA`, and later `LUNC` | `LUNA2` |
  | Koinly | `LUNA;3960` | `LUNA;6089` |

  So each needs one answer at most for a code or an id, as always. If a file has only `LUNA` for both, the lines of one of
  them are selected and corrected together.

## Alternatives rejected

**Aliases: a list of codes, each with the asset it means.** They are easy to explain. But one list for all sources can't hold
a code that two providers use differently, and an alias leads from many codes to one asset. The difficult case is one code for
two assets.

**A first and a last date for a code.** `LUNA` would mean one coin until May 2022 and another from then on. But providers
changed over on different days, or never did, and they go on listing the old coin after the new one exists. Koinly can have
both on one day, weeks later. So a date would give some lines the wrong coin, without anybody being asked.

**A table for each kind of asset.** Currencies and coins would each have their own columns. But they have the same ones, and
every amount would have to look in several tables for its symbol.

**The asset's id on the record line.** It is one table less. But it stores a conclusion as if the source had said it, so a
wrong one could only be corrected by reading the source again.

**An asset for every entry of the catalogue.** Nothing has to be made during an import. But every list would hold thousands of
assets that nobody has, and two coins with one code would be a problem for everyone instead of for the few who have them.

**A scale for each asset:** pence for pounds, satoshis for bitcoin. Amounts would be shorter. But an amount could not be read
until its asset was known, and correcting the asset or its scale would change what every stored amount means.

**A kind of asset for pensions and loans.** They would have a place of their own on the screen. But a loan is an amount of
pounds owed to somebody, and the same payment must reduce both the bank account and the loan.
