# `mm`, the command line of v2

The commands of `//screens/cli` that show something. Until it replaces the old `mm`, this is its documentation; then it
moves to `docs/cli-json.md` and `webpage/cli.html` (X7). The commands that change something come with A5.

```sh
bazel run --config=rbe //screens/cli:mm-jvm -- --db ~/money.db accounts
bazel build --config=rbe --config=native //screens/cli:mm
```

## Options and exit codes

| Option | |
|---|---|
| `--db PATH` | the database. Without it, the one that v2 opened last on this device. `mm` never creates one |
| `--format json\|table` | a table in a terminal, JSON when stdout is redirected |
| `--quiet`, `-q` | only the result and errors |
| `--verbose`, `-v` | debug logs on stderr too |

They go before the command: `mm --format json accounts`. Stdout carries only the result. Everything else goes to stderr,
and logs from Info up to `~/.moneymanager/logs/mm2.log`.

`0` ok, `1` error (such as a file that isn't a v2 database), `2` usage error (including a database that isn't there, and a
name that matches nothing or several), `3` partial failure or needs attention, `130` interrupted.

## The envelope

```json
{ "schemaVersion": 2, "data": …, "nextCursor": "…" }
```

`nextCursor` is there only when another page follows. `schemaVersion` changes only when a field is renamed or removed, or
changes its meaning, so ignore fields you don't know. Every field below is always there, and is `null` when it has no value.

- **Amounts** are exact decimal strings (`"-12.5"`), without trailing zeros. Negative is out of the account.
- **Dates** are `YYYY-MM-DD`, and times are ISO-8601 instants in UTC.
- **Ids** are integers, and belong to one database.

## Commands

### `version`

`{ version }`. Needs no database.

### `status`

| Field | |
|---|---|
| `version` | app version |
| `database` | path of the database |
| `sizeBytes` | size of its file |
| `setUp` | the wizard was finished or skipped |
| `counts` | `{ accounts, people, assets, transactions, sources, strategies, connections, folders }`; merged accounts, people and assets aren't counted |
| `credentials` | `{ state, path }`: the credentials file. `state` is `none` (no file there yet) or `locked`. No password is asked |

### `accounts [--owner NAME|ID]… [--account REGEX] [--include-comparison]`

| Field | |
|---|---|
| `id` | `null` for an account that amounts only name, and for a comparison's |
| `name` | |
| `comparison` | the comparison that keeps the account, such as `Koinly`; `null` for an account of the ledger |
| `own` | it has an owner or a statement of its own |
| `owners` | `[{ id, name }]` |
| `otherNames` | names |
| `identifiers` | `[{ type, value }]` |
| `balances` | `[{ assetId, asset, amount }]`; `assetId` is `null` for an asset that only a source's text names |
| `onlyUncounted` | it has amounts, but none that counts |
| `feeAccount` | `{ id, name }` or `null` |
| `location` | name of its location, or `null` |

### `balances [--owner NAME|ID]… [--account REGEX] [--asset SYMBOL|ID]… [--include-comparison] [--non-zero]`

A row for each account and asset: `[{ accountId, account, comparison, assetId, asset, amount }]`.

For both commands: `--owner` is a full name (any case) or an id, `--account` a regular expression (any case) searched in
the account's names, old ones too. Different options combine with AND, repeated ones with OR.

### `transactions [--account REGEX|ID] [--from DATE] [--to DATE] [--asset SYMBOL|ID] [--limit N] [--cursor C]`

Newest first. With `--account`, which has to match exactly one account (an exact name wins over the longer names that
contain it), only its transactions, with the balance after each. `--from` and `--to` include their day. `--asset` with an
account is the asset of that account's amounts. `--limit` is 1 to 500, 100 by default. To read on, pass `nextCursor` as
`--cursor` with the same options; don't build or edit one.

| Field | |
|---|---|
| `id`, `date`, `description` | |
| `voidReason` | why it didn't happen, or `null`. It is listed and never counted |
| `legs` | its amounts: `[{ id, accountId, account, assetId, asset, amount, balanceAfter }]`. The listed account's own come first. `balanceAfter` is that account's balance in the asset, and `null` on other accounts' amounts (and on every amount without `--account`) |

### `transaction ID`

One transaction, what its sources say, and why.

| Field | |
|---|---|
| `id`, `date`, `description`, `voidReason` | as above |
| `category` | `{ id, name }` or `null` |
| `attributes` | `[{ type, value }]` |
| `legs` | `[{ id, accountId, account, assetId, asset, amount, workedOut, parts, why }]` |
| `legs[].workedOut` | how an amount that no source states was found, or `null` |
| `legs[].parts` | `[{ description, amount }]`: what it was made of |
| `legs[].why` | `[{ lineId, standing, description, source, rows, items }]`: each line that supports the amount |
| `rows` | `[{ sheet, row, cells: [{ column, value, used }] }]`: rows of a file; `used` marks the cells that were read |
| `items` | `[{ url, path, json }]`: items of a download, with the whole answer that holds them |
| `records` | `[{ id, date, description, source, lines: [{ id, standing, account, asset, amount, legId }] }]`: in the source's own words |
| `source` | `{ id, kind, name, producedAt, strategy, institution, comparison, removed }`; `kind` is `file`, `download`, `catalogue` or `typed` |
| `standing` | `own` (the source's own account), `claimed` (it says so) or `stated` (a figure it worked out) |

### `people`

`[{ id, name, favourite, accounts: [{ id, name }] }]`.

### `strategies [--kind file|api]`

The installed strategies, those for files first, then those for APIs, each by name:
`[{ id, name, kind, institution }]`. `kind` is `file`, `api` or `unreadable`. Tell strategies apart across databases by `name`.

### `import-dirs`

`[{ id, name, localPath, device, driveId, addsWithoutAsking, files, added, accounts: [{ path, account: { id, name } }] }]`.
`localPath` is on `device`. `files` were found, `added` of them were read. An account's `path` is inside the folder, and
empty for the folder itself.

### `sql [SQL] [--limit N]`

One read-only statement (`SELECT`, `WITH … SELECT` or `VALUES`); without `SQL`, or with `-`, it is read from stdin.
Anything else, a second statement, or SQL that SQLite rejects exits 2. It runs in a transaction that is rolled back.

`{ columns, rows, truncated }`: one array per row; integers and reals are numbers, text is a string, blobs upper-case hex,
`NULL` is `null`. `truncated` says there were more than `--limit` rows (1000 by default, 0 for all). The values are the
database's own, and its schema isn't part of this contract.

### `pdf-lines FILE`

A PDF's lines as a strategy reads them: `[{ page, line, text, method }]`, counted from 1. `method` is `parsed` (the PDF's
own text) or `ocr`. Needs no database.

## What differs from version 1

- `schemaVersion` is 2. Logs are in `mm2.log`, and the database opened last is v2's own.
- A database that isn't there is never created, and the one opened last being gone is a usage error.
- `status` has `sizeBytes`, `setUp`, `counts` and `credentials` in place of `vault`. The cloud copy comes with A2 and A5.
- Accounts have no `openingDate` or `categoryId`. `shadow` and `--include-shadow` are now `comparison` and
  `--include-comparison`. Balances have `assetId` and no `kind`.
- `transactions` no longer needs `--account`, has `--asset`, and `--from`/`--to` are dates only. A row has all its
  `legs` in place of one amount with a counterparty; `timestamp`, `kind`, `runningBalance`, `excluded` and `reconciled`
  are now `date`, `balanceAfter` and `voidReason`. A comparison's account has no transactions.
- `transaction ID` is new.
- People have one `name`. Strategies have integer ids, `file` in place of `csv`, `institution`, and no `updatedAt`.
- `import-dirs` lists each folder once, without a row for every folder inside it, and without the last import's time.
- `pdf-lines` has `method`.
- `--vault-password-stdin`, `--no-browser`, `--hydrate`, `--push` and `--keep-local` come with A5.
