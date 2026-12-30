# Database design

Status: **for review**.

Money Manager is told about the same payment by several sources, and they don't agree. This design keeps what each source
said apart from what we conclude happened.

```mermaid
flowchart LR
    subgraph given["What we were given"]
        S["<b>Source</b><br/>file, API, person"] --> K["<b>Content</b><br/>cells, text, JSON"] --> R["<b>Record</b>"] --> RL["<b>Record line</b>"]
        D["<b>Decision</b><br/>by a person"]
    end
    subgraph concluded["What we conclude"]
        T["<b>Transaction</b>"] --- L["<b>Leg</b>"]
        L --- SL["<b>Sub-leg</b>"]
    end
    RL -- "is evidence for" --> L
    D -- "overrules" --> T
```

| Word | Meaning | Example |
|---|---|---|
| **Source** | Something we received | A PDF, a CSV file, an API download, a person typing |
| **Content** | What a source contained, as it arrived | The cells of a CSV, the text of a PDF, the JSON of a response |
| **Record** | One event, as one source reports it. Accounts, people and assets have [records](entities.md#the-model) too | A row of a file, an API item, a whole payslip |
| **Record line** | One amount in a record | Bank −640.00 |
| **Entity** | An account, a person or an asset | Jo's savings account, Jo, pounds |
| **Transaction** | One event, as we conclude it happened | The credit card bill was paid |
| **Leg** | One account's balance changing because of it | Card +640.00 |
| **Sub-leg** | Part of a leg, explained | £20 of the £50 shop was wine |
| **Decision** | Something a person decided | "These two records are the same event" |
| **Change** | One thing that happened to the database | "Added statement.pdf" |

## Principles

1. **What we were given is kept as given.** A record is never altered to agree with another source.
2. **What we conclude can be rebuilt.** Transactions and legs follow from the records and the decisions, and from nothing
   else. The order in which sources arrived makes no difference.
3. **Balances come only from legs.**
4. **Every change says when, where and why.**
5. **No nullable columns.** A fact that only some rows have is its own table.

## Schema reference

The [SQLDelight schema](../../../../app/db/schema) defines the database. The
[generated schema reference](https://nikolaymetchev.github.io/money-manager/database/) lists every table, view, column and
relationship. The design pages explain how those pieces work together.

## Pages

| Page | Covers |
|---|---|
| [Transactions, legs and sub-legs](transactions.md) | What happened, and what balances are made of |
| [Source content](content.md) | What each source contained: cells, PDFs and their text, API responses |
| [Import folders and devices](folders.md) | Where files are found, on a disk or on Drive, and which are already here |
| [Sources and records](records.md) | What we were told, and how records become transactions |
| [Changes, decisions and history](history.md) | What people decided, what changed, and when |
| [Entities](entities.md) | What accounts, people and assets share: names, identifiers, merging, and everything that ever changed about them |
| [Accounts and people](accounts.md) | Who owns an account, where its fees go, and whose money only passes through |
| [Assets](assets.md) | Currencies, crypto, investments and property, and what amounts are measured in |
| [Strategies](strategies.md) | How the ways to read each format are kept and shared |
| [Categories](categories.md) | What payments were for |
| [Exchange orders](orders.md) | What an exchange was told to buy or sell, and the trades that came of it |
| [Attributes](attributes.md) | Details for people to read, such as a mandate or a tax code |
| [Reconciliation](reconciliation.md) | Filling gaps, comparing with other programs, and checking stated balances and totals |

How sources become records and transactions is the work of the [import engine](../import-engine/README.md).

How this differs from `main` is in [differences](../../differences/database/README.md).
