# Source content

Status: **for review**. Part of the [database design](README.md). What content is read *into* is in
[sources and records](records.md).

Schema definitions are in [base/Ledger.sq](../../../../app/db/schema/base/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/base/Ledger.sq),
[entities/Entities.sq](../../../../app/db/schema/entities/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/entities/Entities.sq),
[files/Files.sq](../../../../app/db/schema/files/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/files/Files.sq),
[files/Ledger.sq](../../../../app/db/schema/files/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/files/Ledger.sq),
[records/Ledger.sq](../../../../app/db/schema/records/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/records/Ledger.sq),
[sources/Downloads.sq](../../../../app/db/schema/sources/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/sources/Downloads.sq),
[sources/Entities.sq](../../../../app/db/schema/sources/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/sources/Entities.sq),
[sources/Strategies.sq](../../../../app/db/schema/sources/src/commonMain/sqldelight/com/moneymanager/database/sql/schema/sources/Strategies.sq).

## The model

Each kind of source keeps its content in the form it naturally has, in tables that are the same for every file:

| Source | What is stored | What is read into records |
|---|---|---|
| CSV, QIF, OFX, Excel workbook | The file's bytes, and one row per cell | The cells |
| PDF | The file's bytes, the text lines read from it, and the cells made from those lines | The cells |
| API download | Every request and its JSON response | The JSON |
| Person | Nothing: what they typed is the record | |

```mermaid
flowchart LR
    CSV["<b>CSV, QIF, OFX, workbook</b><br/>file_blob"] --> CELL["<b>Cells</b><br/>sheet_cell"]
    PDF["<b>PDF</b><br/>file_blob"] --> READ["<b>Reading</b><br/>pdf_reading, pdf_page:<br/>parsed, OCR or typed"]
    READ --> LINE["<b>Text lines</b><br/>pdf_line"]
    LINE -- "a strategy's line rules" --> CELL
    API["<b>API download</b>"] --> JSON["<b>Responses</b><br/>api_response"]
    CELL --> RL["<b>Record line</b>"]
    JSON --> RL
    RL --> LEG["<b>Leg</b>"]
```

Every step is linked to the one before it, so any leg can be followed back to the cells, the text line or the JSON it came
from.

## Cells

A **sheet** is a grid of rows and columns: a CSV, QIF or OFX file, one worksheet of a workbook, the rows made from a PDF's
lines, or the result of a query on a [SQLite file](#sqlite-files).

A sheet is keyed by `(source_id, sheet)` and stores its name directly. Rows and columns extend that key with
`row_number` and `column_number`. Cells, PDF highlights and record evidence use the same coordinates. A page of a file
is read as a range of row numbers within one sheet.

Kotlin puts the cells of each row together, and fills the gaps with empty text.

### Cell storage trial

A local SQLite prototype loaded the preserved tabular data of a real ledger, about 159,000 rows from 644
imports. It used the composite cell key above, skipped empty cells and added up to three illustrative evidence
links per row. It held 2.28 million cells and 476,000 evidence links. The links used the cell key and were
looked up by record ID.

| Cell and evidence storage | SQLite | After cloud compression |
|---|---:|---:|
| Without a value index | 61.7 MB | 19.5 MB |
| With an exact-value index on every cell | 116.2 MB | 30.8 MB |

The table uses a compacted SQLite copy and level-1 zlib, as in the desktop cloud archive before encryption.
The initial desktop load and commit took 5.3 s before compaction. The timed queries used one exact cell
value and one record with three evidence links.

| Platform | Open and first read | Scan for value | Indexed value | Evidence lookup |
|---|---:|---:|---:|---:|
| Desktop SQLite, warm median | 0.14 ms | 144 ms | 0.03 ms | 0.014 ms |
| Android 36 x86-64 emulator, single SQLite read | | 145 ms | <1 ms | <1 ms |
| Chrome SQLite WASM, in-memory query median | 24 ms | 269 ms | 0.4 ms | 0.3 ms |

The browser open figure measures attaching bytes already in memory and reading the schema. The desktop
and emulator ran on an i5-8250U. These are storage and query timings. The prototype still needs measurements
of original file import and rendering on a physical phone and of browser persistence, import and rendering.
It excludes original file blobs, the full transaction graph and attribute data.

Keep the cell key and indexed evidence path for F2. A blanket cell-value index nearly doubled compacted storage.
For typed attribute searches, measure a targeted index over the typed values that the query actually uses.

### Original-file follow-up

The follow-up read 409 original Drive exports (122 CSV, 63 QIF, 25 OFX, 196 PDF and three spreadsheets).
The storage prototype kept the original bytes, 186,122 parsed rows, 2.05 million nonempty cells and 504,000
illustrative evidence links. It represented PDF lines as text cells and QIF and OFX records as parsed fields.
It used one prototype transaction per nonempty row to exercise the evidence path.

| Measurement | Desktop SQLite | Chrome SQLite WASM |
|---|---:|---:|
| Parse original exports | 8.9 s | |
| Bulk write from parsed input | 4.4 s | 28.7 s |
| Open and first read | 0.12 ms | 71 ms |
| Exact cell-value scan | 126 ms | 268 ms |
| Transaction and three evidence cells | 0.014 ms | 0.4 ms |

The browser bulk write began with the same parsed input and reproduced the desktop table counts. Browser open includes
copying the SQLite image into WASM memory. Its evidence timing includes updating the DOM and forcing layout. The compacted
database occupied 99.2 MB and compressed to 42.5 MB at level 1. The prototype did not implement durable browser storage
or the final app screen. Keep import work out of the UI thread, batch inserts and time durable browser import at F2.
Physical Android validation is deferred.

## Files kept whole

Every file's bytes are kept exactly as they arrived, whatever its format. Cells and text lines are what a parser made of them,
so if the parser was wrong they can be made again without asking for the file. The bytes are also what a person gets back when
they export the original.

## PDF text

A **reading** is one attempt at getting the text out of a PDF. The same PDF can be read more than once: parsed, then again
with a better OCR engine, then typed by hand where both got it wrong.

How the text was obtained is recorded for each **page**, because one PDF can mix pages that hold text with pages that are
scans.

```mermaid
erDiagram
    file_blob ||--o{ pdf_reading : "is read by"
    pdf_reading ||--|{ pdf_page : "covers"
    pdf_page ||--o| pdf_page_tool : "was read with"
    pdf_page ||--o{ pdf_line : "gave"
    pdf_line ||--o| pdf_line_box : "is printed at"
    pdf_reading ||--o| pdf_sheet : "is laid out as"
    pdf_sheet |o--|| sheet : "is"
    sheet ||--o{ sheet_cell : "holds"
    pdf_line ||--o{ pdf_cell : "was the origin of"
    pdf_cell |o--|| sheet_cell : "explains"
```

The box is what lets the app [mark the line on the page](../ui/evidence.md#what-the-source-looks-like). Both the parser and
OCR find the text by its position, so they know it already.

A strategy's line rules then turn the lines into cells. Each cell remembers the line it came from.

The link is from the cell, not the row, because lines and rows don't match one to one. A payslip prints an earning and a
deduction on one line, which makes two rows. Its pay date is printed once, and belongs to every row.

**Nothing is lost by reading again.** A new reading is added beside the old ones, so a person's typing never replaces what the
PDF said, and can be compared with it or undone. Only the sheet is replaced, and that can always be made again from its
lines.

## API downloads

An imported download has a stable key in `api_download_identity`. The name of the strategy request and the JSON items of
earlier requests it was asked about are recorded in `api_request_reading`, so the saved response can be read in its original context.
Only explicitly public request headers are stored.

The JSON is kept whole rather than split into cells. It is nested, its shape differs from one provider to the next, and
strategies already address it by path.

## From content to legs

A row can hold both a payment and a fee. Linking both to the row alone would highlight the same cells for
both amounts. Keep two facts separately. `record_line_row` says which rows produced a line, even when a
rule supplied a fixed amount. `record_line_cell` says which cells contributed to that amount. A literal
uses no cells. Why opens its originating row without highlighting an invented input.

The link is on the line, not the record, because different legs of one transaction come from different places. On a payslip,
HMRC's leg comes from three rows and the pension's from two others.

For an API, follow `record_line_json_path` to the response and the JSON path within it.

For a file, open the rows from `record_line_row` via `record_line_match`. Cell evidence gives the highlights and links to the PDF line where available.

What a source says about an [account, a person or an asset](entities.md#what-was-said) is linked too, each name and code to
its own cell or path.

## SQLite files

A GnuCash file, and another Money Manager database, are SQLite files. Their bytes are a `file_blob` like any other, and the
result of the [strategy's query](../import-engine/strategies.md#sqlite-files) is a sheet. What is special is one step more:
each row of the sheet came from rows of the file's own tables.

The app opens a copy of the stored file to show that row, and the rest of its table. The tables aren't copied into ours, as
most of them would never be read. If a strategy's query changes, the sheet is made again from the same bytes.

## What became of each row

A file waiting for an account has a `file_waiting_account` entry. Individual rows have their own outcomes.

A row has no status column. What happened to it follows from what exists:

| State | Because |
|---|---|
| Not read yet | Its source has no `source_reading` |
| Imported | A line links to the row through `record_line_row` or `record_line_cell`, or an [order](orders.md) or entity fact points at it |
| Failed | It has an error |
| Skipped by the strategy | Its source was read, and neither of those is there |

## Alternatives rejected

**One table of bytes for every source.** It is one table instead of many, but no row or line could be pointed at by a foreign
key, the app would have to parse a file again to show it, and how a PDF's text was obtained would have nowhere to go.

**A table per file, with the file's own columns.** It is the smallest on disk, but tables are then created while the app runs,
queries on them can't be checked when the app is built, and the number of tables grows with every file.

**A row's cells as one JSON array.** It is probably smaller too, but a cell couldn't name its column or its PDF line, and
older Android versions have no JSON functions in SQLite.
