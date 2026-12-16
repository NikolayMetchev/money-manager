# Differences from `main`: sources, records and history

Status: **for review**. Part of the [database differences](README.md). The designs are
[sources and records](../../design/database/records.md) and [changes, decisions and history](../../design/database/history.md).

## The difference in one picture

`main` already separates what a source says (observations) from the result (transfers and trades). But the result then
collects its own revisions, its own audit trail and its own note of where it came from.

```mermaid
flowchart LR
    subgraph main["main"]
        A["import record"] --> B["observation"] --> C["transfer or trade"]
        C --> D["revisions and audit rows"]
        C --> E["a source for each revision"]
    end
    subgraph v2["v2"]
        F["source"] --> G["record"] --> H["transaction"]
        I["change"] -.-> F
    end
    main ~~~ v2
```

## Words

| `main` | v2 |
|---|---|
| Observation | Record |
| Own end | Own line |
| Placeholder end | A claim with no account |
| Import, staged file, API session | Source |
| Override, pin, split | Decision |
| Re-import | Read again |
| Unimport | Remove |

## Tables

| `main` | v2 |
|---|---|
| `import_record`, `csv_import_record`, `api_import_record` | `source_record`, with one `locator` for every kind of source |
| `observation`, `observation_record`, `observation_group`, `observation_manual` | `source_record`. A record owns itself, so nothing has to say who does |
| `transfer_observation`, `trade_observation` | `record_line`, with any number of lines |
| `import_group`, `import_group_member` | Records that share a `record_identifier` |
| `observation_own_end` | `record_line.standing` |
| `observation_placeholder_end` | No `record_line_account` row |
| `observation_approximate_time` | `record_date_only` |
| `entity_source` and its subtypes, for transactions | Read through a transaction's records, and their `change` |
| `transfer_override`, `transfer_attribute_override`, `transfer_attribute_removal` and the trade pair | Decisions about records. Attributes wait for their own design |
| `observation_pin`, `observation_split` | `decision_same_event` |
| `transfer_audit`, `trade_audit`, `transfer_attribute_audit`, `trade_attribute_audit` and their triggers | `transaction_version` |
| `observation_reserved`, `relationship_reserved`, `vacant_transaction` | Nothing: records keep their ids when a source is read again |

This goes further than [#1789](https://github.com/NikolayMetchev/money-manager/issues/1789),
[#1790](https://github.com/NikolayMetchev/money-manager/issues/1790) and
[#1792](https://github.com/NikolayMetchev/money-manager/issues/1792), and in the same direction.

## Feature by feature

### Importing a file that overlaps another: settled

- **`main`:** an observation for each, on one transaction.
- **v2:** the same, as records. Their lines support the same leg.

### Two statements that give different dates: settled

- **`main`:** a transfer has one date, so one of the two accounts disagrees with its statement. Statement Balances corrects
  for it when it compares.
- **v2:** each leg has its own statement's date, and there is nothing to correct.

### A statement that doesn't name the other account: settled

- **`main`:** an account is created from the wording, such as `PAYMENT RECEIVED - THANK YOU`, and marked as a placeholder.
- **v2:** the record has one line. The other leg is on the one Unidentified account until the other account's record arrives.

### Re-import: settled

- **`main`:** reserves the ids of everything the source made, runs the import again, then settles what was not claimed.
- **v2:** reads the source again and rebuilds the transactions its records belong to. Decisions need no special handling,
  because they are about records.

### Unimport and ignored files: settled

- **`main`:** deletes what the file made, resets rows of other files that depended on it, and marks the file ignored.
- **v2:** the source is removed, and the transactions are rebuilt from the records that remain.

### Matching and `reconciled`: open

- **`main`:** an ordered list of rules for particular situations, then `reconciled` relationships that exclude what the rules
  couldn't merge.
- **v2:** three links between records, and no exclusions.
- **Open:** whether three are enough. Every rule on `main` was written for a real case, so each needs checking against them.
  Payments split by one source, and amounts that include a fee, are known not to fit yet.

### Audit screens: open

- **`main`:** a list of revisions for each transfer, each with its source.
- **v2:** a timeline of changes, each with the source or decision behind it and what it altered.
- **Open:** what it looks like. Most entries on `main` are the app's own recalculations, which v2 doesn't show.

### Reconciliation sources (Koinly, Accointing): open

- **`main`:** their transactions are kept on shadow accounts, so they never touch real ones.
- **v2:** their records must not become evidence for our transactions. They could be records that are only compared, with no
  transactions of their own.

### Merging accounts: open

- **`main`:** rewrites every reference and remembers each one, so that it can be undone.
- **v2:** belongs to the accounts design, and probably [#1791](https://github.com/NikolayMetchev/money-manager/issues/1791)'s
  redirect. A record keeps naming the account it named.

### Cloud sync: open

- **`main`:** hashes audit rows and other tables to tell whether a database has changed.
- **v2:** the latest `change` says so, provided that every write makes one.

## What gets harder

- **Rebuilding must be exact.** If the same records can give different transactions on different days, history fills with
  noise and people stop trusting it. That needs strict tests from the start.
- **Rebuilding must be small.** Adding one file can't rebuild everything. A change has to find just the records it can affect,
  as `main`'s matcher already does.
- **Everything is a step further away.** To say where a leg came from, the app follows its lines to a record and a source,
  rather than reading one row.
