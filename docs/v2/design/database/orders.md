# Exchange orders

Status: **for review**. Part of the [database design](README.md).

An **order** tells an exchange what to buy or sell, and at which price. It moves no money. The trades that fill it do, and
there can be none, one or many.

So an order isn't a transaction, and has no legs. It is something that a source reports, with records of its own.

```mermaid
flowchart LR
    O["<b>Order 8841</b><br/>Buy 3 ETH, at most 2,000 GBP each"]
    R1["<b>Download of 3 May</b><br/>Open"] --> O
    R2["<b>Download of 5 May</b><br/>Filled"] --> O
    O --- T1["<b>Trade</b><br/>1 ETH for 1,990 GBP"]
    O --- T2["<b>Trade</b><br/>2 ETH for 4,000 GBP"]
```

## Schema

```sql
-- One order, by the number that its exchange gave it: 'Binance order number' 8841.
CREATE TABLE exchange_order (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    type_id INTEGER NOT NULL,
    number TEXT NOT NULL CHECK (length(trim(number)) > 0),
    UNIQUE (type_id, number),
    FOREIGN KEY (type_id) REFERENCES transaction_identifier_type(id) ON DELETE RESTRICT
);

-- What one source says about an order. against_asset_record_id is what it is paid in.
CREATE TABLE order_record (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    source_id INTEGER NOT NULL,
    order_id INTEGER NOT NULL,
    account_record_id INTEGER NOT NULL,
    placed_at INTEGER NOT NULL,
    side TEXT NOT NULL CHECK (side IN ('BUY', 'SELL')),
    asset_record_id INTEGER NOT NULL,
    against_asset_record_id INTEGER NOT NULL,
    state TEXT NOT NULL CHECK (state IN ('OPEN', 'FILLED', 'PARTLY_FILLED', 'CANCELLED', 'REJECTED')),
    UNIQUE (source_id, order_id),
    FOREIGN KEY (source_id) REFERENCES source(id) ON DELETE CASCADE,
    FOREIGN KEY (order_id) REFERENCES exchange_order(id) ON DELETE RESTRICT,
    FOREIGN KEY (account_record_id) REFERENCES entity_record(id) ON DELETE CASCADE,
    FOREIGN KEY (asset_record_id) REFERENCES entity_record(id) ON DELETE CASCADE,
    FOREIGN KEY (against_asset_record_id) REFERENCES entity_record(id) ON DELETE CASCADE
);

CREATE INDEX idx_order_record_order ON order_record(order_id);
CREATE INDEX idx_order_record_account ON order_record(account_record_id);
CREATE INDEX idx_order_record_asset ON order_record(asset_record_id);
CREATE INDEX idx_order_record_against ON order_record(against_asset_record_id);

-- How much was asked for, in units of 10^-18: of what is bought or sold (ASSET), or of what it is paid in (AGAINST).
CREATE TABLE order_record_quantity (
    order_record_id INTEGER PRIMARY KEY NOT NULL,
    measured_in TEXT NOT NULL CHECK (measured_in IN ('ASSET', 'AGAINST')),
    amount TEXT NOT NULL CHECK (amount GLOB '[1-9]*' AND amount NOT GLOB '*[^0-9]*'),
    FOREIGN KEY (order_record_id) REFERENCES order_record(id) ON DELETE CASCADE
);

-- The worst price that is accepted for one unit, in units of 10^-18. An order at any price has no row.
CREATE TABLE order_record_limit (
    order_record_id INTEGER PRIMARY KEY NOT NULL,
    price TEXT NOT NULL CHECK (price GLOB '[1-9]*' AND price NOT GLOB '*[^0-9]*'),
    FOREIGN KEY (order_record_id) REFERENCES order_record(id) ON DELETE CASCADE
);

-- Details for people to read, such as "Good until: cancelled". See attributes.md.
CREATE TABLE order_record_attribute (
    order_record_id INTEGER NOT NULL,
    attribute_name_id INTEGER NOT NULL,
    value TEXT NOT NULL CHECK (length(trim(value)) > 0),
    PRIMARY KEY (order_record_id, attribute_name_id),
    FOREIGN KEY (order_record_id) REFERENCES order_record(id) ON DELETE CASCADE,
    FOREIGN KEY (attribute_name_id) REFERENCES attribute_name(id) ON DELETE RESTRICT
) WITHOUT ROWID;

CREATE INDEX idx_order_record_attribute_value ON order_record_attribute(attribute_name_id, value);

-- Where it was read.
CREATE TABLE order_record_cell (
    order_record_id INTEGER NOT NULL,
    sheet_id INTEGER NOT NULL,
    row_index INTEGER NOT NULL,
    column_index INTEGER NOT NULL,
    PRIMARY KEY (order_record_id, sheet_id, row_index, column_index),
    FOREIGN KEY (order_record_id) REFERENCES order_record(id) ON DELETE CASCADE,
    FOREIGN KEY (sheet_id, row_index, column_index)
        REFERENCES sheet_cell(sheet_id, row_index, column_index) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_order_record_cell_cell ON order_record_cell(sheet_id, row_index, column_index);

CREATE TABLE order_record_json_path (
    order_record_id INTEGER NOT NULL,
    request_id INTEGER NOT NULL,
    json_path TEXT NOT NULL,
    PRIMARY KEY (order_record_id, request_id, json_path),
    FOREIGN KEY (order_record_id) REFERENCES order_record(id) ON DELETE CASCADE,
    FOREIGN KEY (request_id) REFERENCES api_response(request_id) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_order_record_json_path_item ON order_record_json_path(request_id, json_path);

-- The trade that this record reports filled this order, or part of it.
CREATE TABLE record_order (
    record_id INTEGER PRIMARY KEY NOT NULL,
    order_id INTEGER NOT NULL,
    FOREIGN KEY (record_id) REFERENCES transaction_record(id) ON DELETE CASCADE,
    FOREIGN KEY (order_id) REFERENCES exchange_order(id) ON DELETE RESTRICT
);

CREATE INDEX idx_record_order_order ON record_order(order_id);
```

## How it works

- **An order is its number.** Whatever mentions the number is about that order, so there is nothing to match. An order that
  only its trades mention exists too, with no record of its own.
- **An order's number is not an [identifier](records.md#identifiers) of a trade.** If it were, three trades that fill one
  order would be taken for one event.
- **The newest record says what it is like now,** as [for a transaction](records.md#when-records-disagree).
- **What it was before is in its older records.** "Open" on 3 May and "Filled" on 5 May are two downloads, both kept, each
  leading to its place in the response. That is its history, so it needs no versions.
- **How much was filled, and at what price on average, is worked out** from its trades. If the exchange states it, that is an
  attribute.
- **It goes when nothing mentions it any more.**
- **Nobody decides anything about an order.** If a person disagrees with a trade, that is a decision about the trade.

## Rules

| # | Rule | Enforced by |
|---|---|---|
| 1 | An order never changes a balance. | Schema: it has no legs |
| 2 | An order's account and assets are recognised like those of a line. | Writer |
| 3 | An order with no record and no trade is deleted. | Writer |

## Alternatives rejected

**An order as a transaction without legs.** It would appear in lists and searches for free. But a transaction means that
something moved, and every balance, total and check would have to leave these out.

**Only the number, as an attribute of each trade.** It is much less to build, and finds the trades of one order. But orders
that were never filled would be lost, and so would the price that was asked for.
