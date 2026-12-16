# Differences from `main`: sources, records and history

Status: **for review**. Part of the [database differences](README.md). The designs are [source
content](../../design/database/content.md), [sources and records](../../design/database/records.md) and [changes, decisions
and history](../../design/database/history.md).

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
| `import_record`, `csv_import_record`, `api_import_record` | `transaction_record`. Each of its lines points at the cells or the JSON it was read from |
| `observation`, `observation_record`, `observation_group`, `observation_manual` | `transaction_record`. A record owns itself, so nothing has to say who does |
| `transfer_observation`, `trade_observation` | `record_line`, with any number of lines |
| `import_group`, `import_group_member` | Records that share a `transaction_record_identifier` |
| `observation_own_end` | `record_line.standing` |
| `observation_placeholder_end` | A claim with no `record_line_account` row |
| Nothing: the account is chosen during the import, and what the file called it is only in its row | [`entity_record`](accounts.md#tables) |
| `observation_approximate_time` | `record_date_only` |
| `entity_source` and its subtypes, for transactions | Read through a transaction's records, and their `change` |
| `transfer_override`, `transfer_attribute_override`, `transfer_attribute_removal` and the trade pair | Decisions about records, including [attributes](attributes.md) |
| `observation_pin`, `observation_split` | `decision_same_event` |
| Nothing | `source.produced_at`, and `decision_use_line` to choose an older record |
| `transfer_audit`, `trade_audit`, `transfer_attribute_audit`, `trade_attribute_audit` and their triggers | `transaction_version` |
| `observation_reserved`, `relationship_reserved`, `vacant_transaction` | Nothing: records keep their ids when a source is read again |

### Content

| `main` | v2 |
|---|---|
| `csv_import_metadata` | `source_file`, and `source_reading` for how it was read |
| A `csv_import_…` table for each file, created while the app runs | `sheet_row` and `sheet_cell`, one row per cell |
| `csv_column_metadata` | `sheet_column` |
| `pdf_import_blob`, `xlsx_import_blob`, `import_sqlite_file` | `file_blob`, which also keeps the bytes of CSV, QIF and OFX files |
| `pdf_import_line` | `pdf_line`, kept for every reading of the PDF |
| `pdf_import_typed` | `pdf_page.method`, which also tells parsed text from OCR |
| Nothing | `pdf_cell`: the line each cell came from |
| `csv_import_application` | `source_reading`, `source_reading_account` |
| `import_status`, `csv_import_error`, `api_response_transaction` | `sheet_row_error`, `api_item_error`. Any other state follows from the records |
| `import_directory` | `import_folder`, with `import_folder_local` or `import_folder_drive` |
| `import_directory.excluded`, `account_id` | `import_folder_skipped`, `import_folder_account` |
| `import_directory_file`, `import_directory_file_csv_import` | `import_folder_file`, `import_folder_file_source` |
| `device`, with `platform`, `os`, `machine`, `device_make` and `device_model` | `device` |
| `api_session` | `source_api_download`, with its change saying when and on which device |
| `api_request`, `api_request_header`, `api_response`, `api_download_coverage` | The same |

The cells follow [#1793](https://github.com/NikolayMetchev/money-manager/issues/1793), which measured them on a real database:
somewhat larger than a table per file, and quick to load, page and delete. v2 adds `sheet_row`, so that records and errors
have a row to point at, and the link from a cell to its PDF line.

The rest of this page goes further than [#1789](https://github.com/NikolayMetchev/money-manager/issues/1789),
[#1790](https://github.com/NikolayMetchev/money-manager/issues/1790) and
[#1792](https://github.com/NikolayMetchev/money-manager/issues/1792), and in the same direction.

## Feature by feature

### Reading a PDF: settled

- **`main`:** a page without text goes through OCR, but nothing records that it did. Typing a PDF's figures by hand replaces
  the lines that were read from it.
- **v2:** each page says whether it was parsed, read by OCR or typed, and with which program. Every reading is kept, so typed
  figures can be compared with the PDF's, and pages read by an older OCR engine can be found.
- **Changes:** a payslip or P60 typed with no PDF at all is a record from a person, not text lines made up for the strategy to
  read.

### A CSV, QIF or OFX file that was parsed wrongly: settled

- **`main`:** keeps only the rows it parsed, so fixing the parser means finding the file again.
- **v2:** keeps the file, and parses it again.
- **Changes:** the database grows by the size of those files.

### The file and API screens: settled

- **`main`:** pages through a file's own table, and finds what a row made through its record and observations.
- **v2:** pages through `sheet_cell`, and follows `record_line_cell` or `record_line_json_path` to the legs. The same links
  work backwards, from a leg to its row, PDF line or JSON.
- **Changes:** `mm sql` can't query a file by its own column names unless a temporary view is made for it.

### Importing a file that overlaps another: settled

- **`main`:** an observation for each, on one transaction.
- **v2:** the same, as records. Their lines support the same leg.

### Records of one account that disagree: settled

- **`main`:** the most precise observation wins. Between equally precise ones, the values are put in sorted order and the
  first is taken, so the winner has nothing to do with which is more up to date. A person can type a value over the result,
  but not choose one of the observations.
- **v2:** the newest record wins, by when its source was produced. A person can choose an older one for a single fact, and is
  told if newer evidence disagrees.
- **Changes:** some amounts, dates and descriptions will differ from `main` where two files disagree. The balance comparison
  has to list those, so each can be checked.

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

### Import folders: settled

- **`main`:** a Drive folder for every device, and a local one for the device that added it.
- **v2:** [the same](../../design/database/folders.md).
- **Changes:** folders inside a folder are part of it. On `main` each becomes an entry of its own, which is some of what
  [#1397](https://github.com/NikolayMetchev/money-manager/issues/1397) found confusing.
- **Changes:** a replaced file takes the place of the older one. On `main` both stay until a person removes one.
- **Changes:** a person can say where a folder is now.

### Devices: settled

- **`main`:** a device is the kind of app, the operating system and the computer's name. So the desktop app and `mm` on one
  computer are two devices, and neither can open the other's local folders.
- **v2:** [an installation](../../design/database/folders.md#devices), known by a random value in the settings that both
  share.

### Matching and `reconciled`: moved

This is now part of the [import engine's differences](../import-engine/README.md#rule-by-rule).

### Audit screens: settled in outline

- **`main`:** a list of revisions for each transfer, each with its source.
- **v2:** a timeline of changes, each with the source or decision behind it and what it altered.
- **Changes:** most entries on `main` are the app's own recalculations, which v2 doesn't show.
- **How:** [why, and what changed](../../design/ui/evidence.md), on the page of everything that has them.

### Reconciliation sources (Koinly, Accointing): moved

These have [a page of their own](reconciliation.md).

### Merging accounts: moved

This is now part of [accounts and people](accounts.md#merging-accounts-and-people-settled).

### Cloud sync: settled

- **`main`:** hashes audit rows and other tables to tell whether a database has changed.
- **v2:** [one random mark](../../design/database/history.md#knowing-that-something-changed), which every write renews.

### A newer version of the app: not on `main`

- **`main`:** matches only what a later import or edit touches. So after an update, old and new conclusions are side by side,
  and nothing says which version came to which.
- **v2:** [it is a change](../../design/database/history.md#when-the-app-improves), caused by the version, and a person sees
  the report first.

## What gets harder

- **Rebuilding must be exact.** If the same records can give different transactions on different days, history fills with
  noise and people stop trusting it. That needs strict tests from the start.
- **Rebuilding must be quick.** The [import
  engine](../../design/import-engine/README.md#matching-everything-or-only-what-changed) starts by matching everything each
  time, and may have to narrow that down on a phone.
- **Everything is a step further away.** To say where a leg came from, the app follows its lines to a record and a source,
  rather than reading one row.
