# Categories

Status: **for review**. Part of the [database design](README.md).

A **category** says what a payment was for: "Groceries", "Holidays". [Spending](../ui/spending.md) adds payments up by it.

**A category belongs to a payment, and a person gives it.** It belongs to the whole transaction, and not to the shop, or to
one item of a receipt.

## The model

```mermaid
flowchart LR
    F["<b>Food</b>"] --> G["<b>Groceries</b>"]
    F --> E["<b>Eating out</b>"]
    P["<b>A person</b> decides"] -- "Groceries" --> T["<b>Transaction</b><br/>Tesco, −50.00"]
    T -- "refunded by" --> R["<b>Transaction</b><br/>Tesco, +10.00<br/><i>also Groceries</i>"]
```

- **Categories form a tree.** What is spent on Groceries also counts as Food. A payment can be given any category in it, not
  only the lowest.
- **A payment has one category, or none.** With two, it would be counted twice.
- **Giving one is a [decision](history.md#decisions)** about the payment's record, like any other. So it says when, can be
  undone, and survives when the file is read again.
- **What a bank calls it is something else.** Monzo's "eating_out" is an [attribute](attributes.md). It can be searched for,
  and the app never acts on it.
- **A [refund](transactions.md#refunds) has the category of its purchase,** unless it was given its own.

## Schema

```sql
CREATE TABLE category (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL CHECK (length(trim(name)) > 0)
);

-- The category it is part of. One at the top has no row.
CREATE TABLE category_parent (
    category_id INTEGER PRIMARY KEY NOT NULL,
    parent_id INTEGER NOT NULL,
    CHECK (category_id <> parent_id),
    FOREIGN KEY (category_id) REFERENCES category(id) ON DELETE CASCADE,
    FOREIGN KEY (parent_id) REFERENCES category(id) ON DELETE RESTRICT
);

CREATE INDEX idx_category_parent_parent ON category_parent(parent_id);

-- It is no longer in use. It stays, because older decisions and history mention it.
CREATE TABLE category_removed (
    category_id INTEGER PRIMARY KEY NOT NULL,
    FOREIGN KEY (category_id) REFERENCES category(id) ON DELETE CASCADE
);

-- The payment that the decision's record is about has this category.
CREATE TABLE decision_category (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    category_id INTEGER NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE,
    FOREIGN KEY (category_id) REFERENCES category(id) ON DELETE RESTRICT
);

CREATE INDEX idx_decision_category_category ON decision_category(category_id);

-- It has none.
CREATE TABLE decision_category_none (
    decision_id INTEGER PRIMARY KEY NOT NULL,
    FOREIGN KEY (decision_id) REFERENCES decision(id) ON DELETE CASCADE
);

-- What a change did to a category: what it was before and after it, as JSON.
CREATE TABLE category_version (
    category_id INTEGER NOT NULL,
    change_id INTEGER NOT NULL,
    content TEXT NOT NULL,
    PRIMARY KEY (category_id, change_id),
    FOREIGN KEY (category_id) REFERENCES category(id) ON DELETE RESTRICT,
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE RESTRICT
);
```

## Giving thousands of them

Every payment needs one, so this has to be quick:

- **Many payments can be given one at once.** That is a decision for each, and one change.
- **The app can suggest one:** what the last payment to the same shop was given. Accepting it is a decision like any other.
  Until then it is only a suggestion, and isn't stored or counted.
- **Not every payment needs one.** A payment between two of our own accounts isn't spending.

## Adding them up

**A payment counts with what our own accounts gained or lost by it,** so a fee is included. With a trip of £50 and a fee of
£1, the bank lost £51.

- **Our own accounts** are those of the people that are [being looked at](../ui/README.md#finding-things). If they pay into
  each other's, nothing was gained or lost.
- **Each currency is added up by itself.** The app has [no prices](assets.md#what-something-is-worth), so it can't turn one
  into another.
- **Void payments don't count,** as everywhere.

## Changing the tree

- **Renaming or moving a category changes it for every payment,** because they point at it.
- **Those inside a removed one move up** to what it was below, in the same change.
- **Removing one first asks what its payments become:** another category, or none. Those are decisions, in the same change.
  Undoing that change brings everything back.
- **What it was before and after each change is kept,** in `category_version`: its name, what it is below, and whether it was
  removed.

## Rules

| # | Rule | Enforced by |
|---|---|---|
| 1 | No category is above itself. | Writer |
| 2 | Two categories in use, directly below the same one, have different names. | Writer |
| 3 | No decision in force gives a removed category. | Writer |
| 4 | A category never changes a balance or a match. | Types: those steps aren't given them |

## Alternatives rejected

**A category for each shop.** Each would need only one answer. But everything bought at a supermarket would be the same, and
so would everything paid to a friend.

**A category for each item of a receipt.** It is the most exact. But few payments have items, and each total would then have
to explain which parts of a payment are in it. A `sub_leg` could be given one later, without changing anything here.

**Letting a strategy give them,** from what the bank says. Every bank has its own list, so two banks would give two trees.
