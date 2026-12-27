# Database code

The database is divided into layers, and each layer into modules by area.

## Layers

| Layer | Holds | May depend on |
|---|---|---|
| Schema, `app/db/schema` | Tables, indexes, views and triggers, and the rows a new database starts with. No queries | Schema modules below it |
| Read, `app/db/read` | Every `SELECT`. No modification | Schema |
| Write, `app/db/write` | Every `INSERT`, `UPDATE` and `DELETE` | Schema |

A module is all `.sq` files. Its path under `src/commonMain/sqldelight` is the package of what is generated from it, so
each module has its own package.

## Schema modules

Each depends only on those above it here.

| Module | Holds |
|---|---|
| `schema/base` | What everything refers to: devices, changes and sources |
| `schema/entities` | Accounts, people, assets, categories, attribute and identifier names, holiday calendars |
| `schema/files` | Files, their sheets and the PDF readings |
| `schema/records` | Records, their lines, transactions and legs |
| `schema/sources` | What a source says of entities, downloads, orders, strategies and import folders |
| `schema/decisions` | Decisions, history, reconciliation and suggestions |
| `schema` | The triggers that change the database's mark. It depends on all the others, and creates a new database |

A view, index or trigger is in the lowest module that sees everything it names.

## Read and write modules

| Area | Queries about |
|---|---|
| `entities` | Accounts, people, assets, categories, attributes, settings and the catalogue |
| `ledger` | Records, transactions and legs, and what the pages show of them |
| `sources` | Files, downloads, import folders, strategies and orders |
| `decisions` | Decisions, history, reconciliation and suggestions |

## Using them

`app/db/core` opens a database. Its `LedgerDatabase` gives the queries over it as `read` and `write`.

## Repositories

| Module | Holds |
|---|---|
| `app/model/accounts` | The types that the Accounts place reads |
| `app/model/setup` | The types of people, assets and categories |
| `app/model/repository/read` | The `*ReadRepository` interfaces, which speak in model types |
| `app/db/repository` | Their implementations, over the read modules |
| `app/db/di` | `Repositories`: the repositories over one database, as `LedgerDatabase.repositories` |

Accounts, people, assets and categories are read this way. The other areas are still read straight from `read`, by
`app/query` and the engine, and writing has no interfaces yet, so whatever holds a `LedgerDatabase` can write
([#2091](https://github.com/NikolayMetchev/money-manager/issues/2091)).
