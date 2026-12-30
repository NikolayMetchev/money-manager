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

`app/db/core` opens a database. Its `LedgerDatabase` gives the queries over it as `read`.

## Who may write

The [import engine](../import-engine/README.md) is the only code that writes, and the build holds it to that. `app/db/writer`
adds `write` to a `LedgerDatabase`. Only `app/importer` and the test fixtures may depend on it, and on the write modules, so
whatever changes the database is a function of the engine, also what keeps no history: strategies, connections and why a
download failed, folders and the files that wait, what was added from the catalogue or agreed with the library, and
settings. Tests of any module may write, to set up what they check.

Two things in `app/db/core` change a database without a query of their own: confirming a preview runs the statements that
the engine ran on a copy, and marks the database changed, and opening, copying and compacting work on the file.

## Repositories

| Module | Holds |
|---|---|
| `app/model/accounts` | The types that the Accounts place reads |
| `app/model/setup` | The types of people, assets and categories |
| `app/model/repository/read` | The `*ReadRepository` interfaces, which speak in model types |
| `app/db/repository` | Their implementations, over the read modules |
| `app/db/di` | `Repositories`: the repositories over one database, as `LedgerDatabase.repositories` |

Use the repositories for accounts, people, assets and categories when reading the shared domain models. Use
`app/query` for page and command reads, including projections that combine those entities with ledger records or
other areas. Query results use model types or types defined in `app/query`. Add a time limit in `QuerySpeedTest`
for new page and command reads.

`app/db/core` keeps the generated read modules as implementation dependencies. Modules that execute SQLDelight
reads, such as `app/query`, the repositories and the import engine, declare those dependencies explicitly.
Presenters and `mm` use the repository and query APIs. Test targets can depend on the read modules to inspect
their fixtures.
