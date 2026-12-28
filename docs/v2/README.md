# Money Manager v2

This branch (`v2.0.0`) works out the architecture Money Manager should have, then moves the app to it.

**What is done, and what is next, is in [the plan](plan/README.md).**

Start with the [database overview](design/database/README.md), then the [import engine](design/import-engine/README.md) and
the [UI](design/ui/README.md).

**Every question and its answer is on one page: [decisions](decisions.md).**

| Directory | What it holds |
|---|---|
| [`design/`](design/) | The ideal design, written as if the app were new. It never mentions how `main` does it. |
| [`differences/`](differences/) | How each design differs from `main`: what it replaces, how each existing feature works under it, and what is still unsolved. |
| [`plan/`](plan/README.md) | The work, one pull request at a time, with every feature and test of `main` that has to be covered. |

Each area has a design and its differences.

| Area | Design | Differences | Status |
|---|---|---|---|
| Database: transactions, legs and sub-legs | [design](design/database/transactions.md) | [differences](differences/database/transactions.md) | For review |
| Database: source content | [design](design/database/content.md) | [differences](differences/database/records.md#content) | For review |
| Database: sources and records | [design](design/database/records.md) | [differences](differences/database/records.md) | For review |
| Database: changes, decisions and history | [design](design/database/history.md) | [differences](differences/database/records.md) | For review |
| Database: reconciliation | [design](design/database/reconciliation.md) | [differences](differences/database/reconciliation.md) | For review |
| Database: attributes | [design](design/database/attributes.md) | [differences](differences/database/attributes.md) | For review |
| Database: what accounts, people and assets share | [design](design/database/entities.md) | [differences](differences/database/accounts.md) | For review |
| Database: accounts and people | [design](design/database/accounts.md) | [differences](differences/database/accounts.md) | For review |
| Database: assets | [design](design/database/assets.md) | [differences](differences/database/assets.md) | For review |
| Database: categories | [design](design/database/categories.md) | [differences](differences/database/transactions.md#categories-settled) | For review |
| Database: import folders | [design](design/database/folders.md) | [differences](differences/database/records.md#import-folders-settled) | For review |
| Database: exchange orders | [design](design/database/orders.md) | [differences](differences/database/transactions.md#exchange-orders-settled) | For review |
| Database: code layout | [layout](design/database/code.md) | | Schema, read and write modules are built |
| Database: strategies and connections | [design](design/database/strategies.md) | [differences](differences/import-engine/strategies.md) | For review |
| Import engine: strategies and downloads | [design](design/import-engine/strategies.md) | [differences](differences/import-engine/strategies.md) | For review |
| Import engine: batches, recognising accounts and assets, matching | [design](design/import-engine/README.md) | [differences](differences/import-engine/README.md) | For review |
| UI: places, and what every page has | [design](design/ui/README.md) | [differences](differences/ui/README.md) | For review |
| UI: why, and what changed | [design](design/ui/evidence.md) | [differences](differences/ui/README.md#audit-history-settled) | For review |
| UI: sources, with adding and the report | [design](design/ui/sources.md) | [differences](differences/ui/README.md#adding-files-settled) | For review |
| UI: each place | [list](design/ui/README.md#places) | [list](differences/ui/README.md#where-each-screen-goes) | Outline |

The problems this starts from are in [#1787](https://github.com/NikolayMetchev/money-manager/issues/1787).
