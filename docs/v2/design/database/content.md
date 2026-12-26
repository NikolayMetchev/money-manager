# Source content

Status: **for review**. Part of the [database design](README.md). What content is read *into* is in
[sources and records](records.md).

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

```sql
CREATE TABLE sheet (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    source_id INTEGER NOT NULL,
    FOREIGN KEY (source_id) REFERENCES source_file(source_id) ON DELETE CASCADE
);

CREATE INDEX idx_sheet_source ON sheet(source_id);

-- Which worksheet of its workbook a sheet is.
CREATE TABLE workbook_sheet (
    sheet_id INTEGER PRIMARY KEY NOT NULL,
    name TEXT NOT NULL,
    FOREIGN KEY (sheet_id) REFERENCES sheet(id) ON DELETE CASCADE
);

CREATE TABLE sheet_column (
    sheet_id INTEGER NOT NULL,
    column_index INTEGER NOT NULL,
    name TEXT NOT NULL,
    PRIMARY KEY (sheet_id, column_index),
    FOREIGN KEY (sheet_id) REFERENCES sheet(id) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE TABLE sheet_row (
    sheet_id INTEGER NOT NULL,
    row_index INTEGER NOT NULL,
    PRIMARY KEY (sheet_id, row_index),
    FOREIGN KEY (sheet_id) REFERENCES sheet(id) ON DELETE CASCADE
) WITHOUT ROWID;

-- An empty cell has no row.
CREATE TABLE sheet_cell (
    sheet_id INTEGER NOT NULL,
    row_index INTEGER NOT NULL,
    column_index INTEGER NOT NULL,
    value TEXT NOT NULL,
    PRIMARY KEY (sheet_id, row_index, column_index),
    FOREIGN KEY (sheet_id, row_index) REFERENCES sheet_row(sheet_id, row_index) ON DELETE CASCADE,
    FOREIGN KEY (sheet_id, column_index) REFERENCES sheet_column(sheet_id, column_index) ON DELETE CASCADE
) WITHOUT ROWID;
```

A page of a file is one range read on the primary key:

```sql
SELECT row_index, column_index, value
FROM sheet_cell
WHERE sheet_id = ? AND row_index BETWEEN ? AND ?
ORDER BY row_index, column_index;
```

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

```sql
-- The bytes of a file. Every file has a row, until its content is erased.
CREATE TABLE file_blob (
    source_id INTEGER PRIMARY KEY NOT NULL,
    bytes BLOB NOT NULL,
    FOREIGN KEY (source_id) REFERENCES source_file(source_id) ON DELETE CASCADE
);
```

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

```sql
CREATE TABLE pdf_reading (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    source_id INTEGER NOT NULL,
    change_id INTEGER NOT NULL,
    FOREIGN KEY (source_id) REFERENCES file_blob(source_id) ON DELETE CASCADE,
    FOREIGN KEY (change_id) REFERENCES change(id) ON DELETE RESTRICT
);

CREATE INDEX idx_pdf_reading_source ON pdf_reading(source_id);

-- How a page's text was obtained: PARSED from the text in the PDF, OCR from its picture, or TYPED by a person.
CREATE TABLE pdf_page (
    reading_id INTEGER NOT NULL,
    page INTEGER NOT NULL,
    method TEXT NOT NULL CHECK (method IN ('PARSED', 'OCR', 'TYPED')),
    PRIMARY KEY (reading_id, page),
    FOREIGN KEY (reading_id) REFERENCES pdf_reading(id) ON DELETE CASCADE
) WITHOUT ROWID;

-- The program and version that read the page ("Tesseract 5.5.1"), so pages read by an older one can be found and read
-- again. A typed page has no row.
CREATE TABLE pdf_page_tool (
    reading_id INTEGER NOT NULL,
    page INTEGER NOT NULL,
    tool TEXT NOT NULL,
    PRIMARY KEY (reading_id, page),
    FOREIGN KEY (reading_id, page) REFERENCES pdf_page(reading_id, page) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE TABLE pdf_line (
    reading_id INTEGER NOT NULL,
    page INTEGER NOT NULL,
    line INTEGER NOT NULL,
    text TEXT NOT NULL,
    PRIMARY KEY (reading_id, page, line),
    FOREIGN KEY (reading_id, page) REFERENCES pdf_page(reading_id, page) ON DELETE CASCADE
) WITHOUT ROWID;

-- Where on its page the line is, in hundredths of a point from the top left corner. A typed line has no row.
CREATE TABLE pdf_line_box (
    reading_id INTEGER NOT NULL,
    page INTEGER NOT NULL,
    line INTEGER NOT NULL,
    left_edge INTEGER NOT NULL,
    top_edge INTEGER NOT NULL,
    right_edge INTEGER NOT NULL,
    bottom_edge INTEGER NOT NULL,
    PRIMARY KEY (reading_id, page, line),
    CHECK (left_edge < right_edge AND top_edge < bottom_edge),
    FOREIGN KEY (reading_id, page, line) REFERENCES pdf_line(reading_id, page, line) ON DELETE CASCADE
) WITHOUT ROWID;
```

The box is what lets the app [mark the line on the page](../ui/evidence.md#what-the-source-looks-like). Both the parser and
OCR find the text by its position, so they know it already.

A strategy's line rules then turn the lines into cells. Each cell remembers the line it came from.

```sql
-- The reading a PDF's sheet was made from. A PDF has one sheet at a time, so this is also the reading in use.
CREATE TABLE pdf_sheet (
    sheet_id INTEGER PRIMARY KEY NOT NULL,
    reading_id INTEGER NOT NULL UNIQUE,
    FOREIGN KEY (sheet_id) REFERENCES sheet(id) ON DELETE CASCADE,
    FOREIGN KEY (reading_id) REFERENCES pdf_reading(id) ON DELETE CASCADE
);

-- The line a cell's value was found on. A value that a rule supplied, rather than found, has no row.
CREATE TABLE pdf_cell (
    sheet_id INTEGER NOT NULL,
    row_index INTEGER NOT NULL,
    column_index INTEGER NOT NULL,
    reading_id INTEGER NOT NULL,
    page INTEGER NOT NULL,
    line INTEGER NOT NULL,
    PRIMARY KEY (sheet_id, row_index, column_index),
    FOREIGN KEY (sheet_id, row_index, column_index)
        REFERENCES sheet_cell(sheet_id, row_index, column_index) ON DELETE CASCADE,
    FOREIGN KEY (reading_id, page, line) REFERENCES pdf_line(reading_id, page, line) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_pdf_cell_line ON pdf_cell(reading_id, page, line);
```

The link is from the cell, not the row, because lines and rows don't match one to one. A payslip prints an earning and a
deduction on one line, which makes two rows. Its pay date is printed once, and belongs to every row.

**Nothing is lost by reading again.** A new reading is added beside the old ones, so a person's typing never replaces what the
PDF said, and can be compared with it or undone. Only the sheet is replaced, and that can always be made again from its
lines.

## API downloads

```sql
CREATE TABLE api_request (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    source_id INTEGER NOT NULL,
    requested_at INTEGER NOT NULL,
    method TEXT NOT NULL CHECK (length(trim(method)) > 0),
    url TEXT NOT NULL CHECK (length(trim(url)) > 0),
    FOREIGN KEY (source_id) REFERENCES source_api_download(source_id) ON DELETE CASCADE
);

CREATE INDEX idx_api_request_source ON api_request(source_id);

-- Secrets are left out: a header that carries a token, a key or a signature is never stored.
CREATE TABLE api_request_header (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    request_id INTEGER NOT NULL,
    name TEXT NOT NULL CHECK (length(trim(name)) > 0),
    value TEXT NOT NULL,
    FOREIGN KEY (request_id) REFERENCES api_request(id) ON DELETE CASCADE
);

CREATE INDEX idx_api_request_header_request ON api_request_header(request_id);

-- The response as it arrived. A request that got none has no row.
CREATE TABLE api_response (
    request_id INTEGER PRIMARY KEY NOT NULL,
    responded_at INTEGER NOT NULL,
    json TEXT NOT NULL CHECK (length(trim(json)) > 0),
    FOREIGN KEY (request_id) REFERENCES api_request(id) ON DELETE CASCADE
);

-- How far each endpoint was downloaded, so the next download starts there. Written only once a stretch is complete: the
-- requests alone can't say that, as they include the ones that failed.
CREATE TABLE api_download_coverage (
    source_id INTEGER NOT NULL,
    endpoint_key TEXT NOT NULL CHECK (length(trim(endpoint_key)) > 0),
    covers_until INTEGER NOT NULL,
    PRIMARY KEY (source_id, endpoint_key),
    FOREIGN KEY (source_id) REFERENCES source_api_download(source_id) ON DELETE CASCADE
) WITHOUT ROWID;

-- What a download's responses were read as. One that is only kept, and was never read, has no row, and its coverage
-- isn't counted.
CREATE TABLE api_download_reading (
    source_id INTEGER PRIMARY KEY NOT NULL REFERENCES source_api_download(source_id) ON DELETE CASCADE,
    content TEXT NOT NULL CHECK (length(content) = 64)
);

-- What went wrong while downloading, in words that hold no secret.
CREATE TABLE api_download_error (
    source_id INTEGER NOT NULL REFERENCES source_api_download(source_id) ON DELETE CASCADE,
    position INTEGER NOT NULL CHECK (position >= 0),
    message TEXT NOT NULL CHECK (length(trim(message)) > 0),
    PRIMARY KEY (source_id, position)
) WITHOUT ROWID;
```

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

```sql
CREATE TABLE record_line_row (
    record_line_id INTEGER NOT NULL,
    sheet_id INTEGER NOT NULL,
    row_index INTEGER NOT NULL,
    PRIMARY KEY (record_line_id, sheet_id, row_index),
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE CASCADE,
    FOREIGN KEY (sheet_id, row_index) REFERENCES sheet_row(sheet_id, row_index) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_record_line_row_row ON record_line_row(sheet_id, row_index);

CREATE TABLE record_line_cell (
    record_line_id INTEGER NOT NULL,
    sheet_id INTEGER NOT NULL,
    row_index INTEGER NOT NULL,
    column_index INTEGER NOT NULL,
    PRIMARY KEY (record_line_id, sheet_id, row_index, column_index),
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE CASCADE,
    FOREIGN KEY (sheet_id, row_index, column_index)
        REFERENCES sheet_cell(sheet_id, row_index, column_index) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_record_line_cell_cell ON record_line_cell(sheet_id, row_index, column_index);

-- json_path is the exact place: "$.transactions[3]" for a payment, "$.transactions[3].fee" for the fee inside it.
CREATE TABLE record_line_json_path (
    record_line_id INTEGER NOT NULL,
    request_id INTEGER NOT NULL,
    json_path TEXT NOT NULL,
    PRIMARY KEY (record_line_id, request_id, json_path),
    FOREIGN KEY (record_line_id) REFERENCES record_line(id) ON DELETE CASCADE,
    FOREIGN KEY (request_id) REFERENCES api_response(request_id) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE INDEX idx_record_line_json_path_item ON record_line_json_path(request_id, json_path);
```

The link is on the line, not the record, because different legs of one transaction come from different places. On a payslip,
HMRC's leg comes from three rows and the pension's from two others.

For an API, follow the path to the response:

```sql
SELECT api_request.url, record_line_json_path.json_path, api_response.json
FROM record_line_match
JOIN record_line_json_path ON record_line_json_path.record_line_id = record_line_match.record_line_id
JOIN api_request ON api_request.id = record_line_json_path.request_id
JOIN api_response ON api_response.request_id = api_request.id
WHERE record_line_match.leg_id = ?;
```

For a file, open the rows from `record_line_row` via `record_line_match`. Use this query for the highlights,
including the text of a PDF line where available:

```sql
SELECT record_line_cell.sheet_id, record_line_cell.row_index, sheet_cell.column_index, sheet_column.name, sheet_cell.value,
       pdf_line.page, pdf_line.line, pdf_line.text, pdf_page.method
FROM record_line_match
JOIN record_line_cell ON record_line_cell.record_line_id = record_line_match.record_line_id
JOIN sheet_cell USING (sheet_id, row_index, column_index)
JOIN sheet_column ON sheet_column.sheet_id = sheet_cell.sheet_id AND sheet_column.column_index = sheet_cell.column_index
LEFT JOIN pdf_cell ON pdf_cell.sheet_id = sheet_cell.sheet_id AND pdf_cell.row_index = sheet_cell.row_index
    AND pdf_cell.column_index = sheet_cell.column_index
LEFT JOIN pdf_line ON pdf_line.reading_id = pdf_cell.reading_id AND pdf_line.page = pdf_cell.page
    AND pdf_line.line = pdf_cell.line
LEFT JOIN pdf_page ON pdf_page.reading_id = pdf_line.reading_id AND pdf_page.page = pdf_line.page
WHERE record_line_match.leg_id = ?
ORDER BY record_line_cell.sheet_id, record_line_cell.row_index, sheet_cell.column_index;
```

What a source says about an [account, a person or an asset](entities.md#what-was-said) is linked too, each name and code to
its own cell or path.

## SQLite files

A GnuCash file, and another Money Manager database, are SQLite files. Their bytes are a `file_blob` like any other, and the
result of the [strategy's query](../import-engine/strategies.md#sqlite-files) is a sheet. What is special is one step more:
each row of the sheet came from rows of the file's own tables.

```sql
-- A row of the original file that this row was made from. key is its key, as JSON: {"guid": "9f2c"}.
CREATE TABLE sheet_row_database_row (
    sheet_id INTEGER NOT NULL,
    row_index INTEGER NOT NULL,
    table_name TEXT NOT NULL,
    key TEXT NOT NULL,
    PRIMARY KEY (sheet_id, row_index, table_name, key),
    FOREIGN KEY (sheet_id, row_index) REFERENCES sheet_row(sheet_id, row_index) ON DELETE CASCADE
) WITHOUT ROWID;
```

The app opens a copy of the stored file to show that row, and the rest of its table. The tables aren't copied into ours, as
most of them would never be read. If a strategy's query changes, the sheet is made again from the same bytes.

## What became of each row

```sql
-- The strategy a source was read with, by the change that read it. The latest is the one in use.
CREATE TABLE source_reading (
    change_id INTEGER NOT NULL,
    source_id INTEGER NOT NULL,
    strategy_id INTEGER NOT NULL,
    PRIMARY KEY (change_id, source_id),
    FOREIGN KEY (change_id, source_id) REFERENCES change_source(change_id, source_id) ON DELETE CASCADE,
    FOREIGN KEY (strategy_id) REFERENCES import_strategy(id) ON DELETE RESTRICT
) WITHOUT ROWID;

-- The account a person said the file is for, when the file doesn't. Reading it again uses the same one.
-- It is kept whatever strategy read the file: a built-in strategy may have no source_reading row.
CREATE TABLE source_reading_account (
    change_id INTEGER NOT NULL,
    source_id INTEGER NOT NULL,
    account_id INTEGER NOT NULL,
    PRIMARY KEY (change_id, source_id),
    FOREIGN KEY (change_id, source_id) REFERENCES change_source(change_id, source_id) ON DELETE CASCADE,
    FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE RESTRICT
) WITHOUT ROWID;

-- Whose files the strategy reads: 'Santander'. One for a general format has no row.
CREATE TABLE source_reading_institution (
    change_id INTEGER NOT NULL,
    source_id INTEGER NOT NULL,
    institution TEXT NOT NULL COLLATE NOCASE CHECK (length(trim(institution)) > 0),
    PRIMARY KEY (change_id, source_id),
    FOREIGN KEY (change_id, source_id) REFERENCES source_reading(change_id, source_id) ON DELETE CASCADE
) WITHOUT ROWID;

-- No row means no override. An explicit three days and no override can give different matches.
CREATE TABLE source_reading_matching_window (
    change_id INTEGER NOT NULL,
    source_id INTEGER NOT NULL,
    business_days INTEGER NOT NULL CHECK (business_days >= 0),
    PRIMARY KEY (change_id, source_id),
    FOREIGN KEY (change_id, source_id) REFERENCES source_reading(change_id, source_id) ON DELETE CASCADE
) WITHOUT ROWID;

-- Whose files the latest reading read, and with which strategy, kept by name: a built-in strategy may have no import_strategy
-- row. Matching reads them: two records of one strategy are read the same way in every file.
CREATE TABLE source_institution (
    source_id INTEGER PRIMARY KEY NOT NULL REFERENCES source(id) ON DELETE CASCADE,
    institution TEXT NOT NULL COLLATE NOCASE CHECK (length(trim(institution)) > 0)
);

CREATE TABLE source_strategy (
    source_id INTEGER PRIMARY KEY NOT NULL REFERENCES source(id) ON DELETE CASCADE,
    strategy TEXT NOT NULL COLLATE NOCASE CHECK (length(trim(strategy)) > 0)
);

CREATE TABLE sheet_row_error (
    sheet_id INTEGER NOT NULL,
    row_index INTEGER NOT NULL,
    message TEXT NOT NULL,
    PRIMARY KEY (sheet_id, row_index),
    FOREIGN KEY (sheet_id, row_index) REFERENCES sheet_row(sheet_id, row_index) ON DELETE CASCADE
) WITHOUT ROWID;

CREATE TABLE api_item_error (
    request_id INTEGER NOT NULL,
    json_path TEXT NOT NULL,
    message TEXT NOT NULL,
    PRIMARY KEY (request_id, json_path),
    FOREIGN KEY (request_id) REFERENCES api_response(request_id) ON DELETE CASCADE
) WITHOUT ROWID;
```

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
