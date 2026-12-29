# `mm`: the command line and its JSON

The commands of `//app/main/cli`, and the JSON they print, which scripts can rely on. [The guide](../webpage/cli.html) says
how to install `mm`.

```sh
bazel run --config=rbe //app/main/cli:mm-jvm -- --db ~/money.db accounts
bazel build --config=rbe --config=native //app/main/cli:mm
```

## Options and exit codes

| Option | |
|---|---|
| `--db PATH` | the database. Without it, the one that v2 opened last on this device. `mm` never creates one |
| `--format json\|table` | a table in a terminal, JSON when stdout is redirected |
| `--quiet`, `-q` | only the result and errors |
| `--verbose`, `-v` | debug logs on stderr too |
| `--vault-password-stdin` | the password of the credentials file is the first line of stdin |
| `--no-browser` | print the Google sign-in address instead of opening a browser |
| `--hydrate` | a database with a copy in the cloud: download it before the command |
| `--push`, `--no-push` | upload changes after the command, or don't. By default a terminal asks, and nothing is uploaded without one |
| `--keep-local`, `--drop-local` | keep the database on this device afterwards (the default), or delete it here |

They go before the command: `mm --format json accounts`. Stdout carries only the result. Everything else goes to stderr,
and logs from Info up to `~/.moneymanager/logs/mm2.log`.

`0` ok, `1` error (such as a file that isn't a v2 database), `2` usage error (including a database that isn't there, and a
name that matches nothing or several), `3` partial failure or needs attention, `130` interrupted.

## Passwords

The password of the credentials file comes from `--vault-password-stdin`, then `MM_VAULT_PASSWORD`, then a prompt that
shows nothing. That of the cloud copy comes from `MM_REMOTE_PASSWORD`, then a prompt. Neither is ever stored, logged or
printed. Without a terminal `mm` never asks: it says which variable to set, and exits 3. A terminal is offered a
credentials file when the database has none.

## A database with a copy in the cloud

The copy that was connected in the app is used as it is here. It is fetched first when the database isn't on this device,
or with `--hydrate`. While a newer copy is known to be in the cloud nothing can be changed here: run `mm download`. A copy
that this device never saw is only written over by `upload --replace-cloud`, and changes that are not in the cloud are only
given up by `--discard-changes` or a person saying so. Whichever copy loses is first written to a database of its own beside
this one, such as `books, set aside 2026-07-04.db`. `--drop-local` keeps the database here when the cloud doesn't have it
as it is. `sql` deletes again a database that was fetched only for it.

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
| `cloud` | `null`, or `{ name, provider, changed, newerInCloud, standing }`: the copy in the cloud. `changed` says there are changes here since the last upload or download. `standing` is `same`, `upload`, `download` or `bothChanged`, and `null` when the cloud wasn't asked. `--check` asks it, and needs no password of the copy |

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

### `checks [--account REGEX|ID] [--comparison NAME]`

Without options: `{ says, balances, comparisons, pay, uncheckedAccounts }`. `says` is the line under the title of the
page, and each of the three lists holds `{ title, about, says }`, as the page shows them.

With `--account`, which has to name one account: `{ account, checks: [{ asset, breaks: [{ from, to, change, findings }]
}] }`. `from` and `to` are the statement balances on either side, as said on the page, `change` is what we have more, and
`findings` is what could explain it.

With `--comparison`: `{ comparison, onlyTheirs, onlyOurs }`, each `[{ date, account, asset, amount, description }]`.

That something doesn't agree isn't an error: the exit code is 0.

### `history [CHANGE]`

What was changed, newest first. Nothing can be undone from here.

Without `CHANGE`: `[{ id, happenedAt, device, title, under, undid, undoneBy }]`, with `nextCursor` where there are older
ones. `title` is what caused the change and `under` what came of it. `undid` is the change that this one undid, and
`undoneBy` the one that undid it, or `null`.

The options leave changes out: `--mine` (only what a person did), `--cause files|hand|app`, one of `--account`,
`--person`, `--asset` or `--category NAME|ID` (also one that is gone), `--source NAME|ID`, `--device NAME|ID`, and
`--from DATE` and `--to DATE`. `--limit` is 100 by default and at most 1000, and `--cursor` continues.

With `CHANGE`, the number of a change: `{ id, title, facts, answer, standing, undo, whyNot, links, changed, gone,
madeCount, made, accountsAndNames, categories, decided, sources }`, as its page says them. `changed` is
`[{ title, payments }]` by what differs, `gone` and `made` are payments, and `made` has at most `--limit`, the newest. A
payment is `{ id, date, description, amounts: [{ amount, asset }], note }`; its `id` is `null` once it is gone. `undo` is
what the app offers, or `null`, and then `whyNot` may say why. A number that no change has exits 2.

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

### `try-strategy FILE (--strategy NAME | --strategy-file PATH)`

Reads a file with one strategy, a strategy of the database or one in a file, and saves nothing. Rules are numbered from 1,
as the strategy editor numbers them.

`data`: `strategy`, `fits` (whether the strategy recognises the file, which is read with it either way),
`records: [{number, rows, time, description, lines: [{name, account, amount}], rules}]`, where `rules` maps each part,
such as `description` or `lines.own.amount`, to the rule that gave it, and `otherRows: [{row, result, reason, rules}]` for
the rows that made no record (`left out`, `unreadable` or `nothing`, with the rules whose conditions held).

### `import dirs [--dir NAME]… [--replaced keep|remove]`

Adds what is new in the import folders: those on Google Drive, and those on this device's disk (folders of other devices
are `elsewhere`). The strategies are those of the database, and the built-in ones it has none of the same name of. A file that none fits is left and listed. When a newer file takes the place of
one and transactions would disappear, it is held until `--replaced` says whether to keep both or remove the old one.

What would do more than add waits too: transactions that would disappear otherwise, or a correction of yours that would
lose its record. It is `held`, listed under `needsAttention` as `waits`, and the rest is added. Add it in the app, which
shows first what it does. `import apis` and `import all` do the same.

### `import apis [--strategy NAME]… [--force-full] [--allow-server URL]…`

Downloads each connection, one after the other, and reads what came. Connections that the credentials file has and the
database hasn't are made first.

**Secrets only go to the servers that they were given for.** A connection whose strategy now names another one is `held`,
and nothing is sent to it. In a terminal it asks whether to agree; otherwise `--allow-server` agrees to the server that
the message names, such as `https://api.example.com`. The agreement is kept in the credentials file.

### `import all [--replaced keep|remove] [--force-full] [--allow-server URL]…`

Both of the above.

### `import read-again [--dir NAME]…`

Reads the stored files again with the strategies as they are now, each with the strategy and the account it had. Only what
differs is written. A file whose strategy is gone is `noStrategy` and left as it is.

A file with a row that was read before and can't be read now is `held`: nothing of it is written, it is listed under
`needsAttention` as `unread` with the reason, and the other files are saved. A row that a rule now skips is read, so what
it gave is removed. The same holds for a newer version of a file that `--replaced remove` would otherwise put in the place
of the old one, when a row of it can't be read, unless the old one had that very row and couldn't read it either.

A source that would take a correction's record away `waits`, as with `import dirs`. Transactions that only disappear
because the strategies no longer give them are removed: that is what reading again is for.

An import exits 3 if updated matching rules need acceptance. Open the same database with `mm tui` and accept
the report before retrying. If a newer version changed the database, update Money Manager before retrying.

### What `import` prints

| Field | |
|---|---|
| `folders` | `[{ folder, status }]` |
| `files` | `[{ folder, file, status, new, changed, gone, same, unreadRows }]`: `new`, `changed`, `gone` and `same` count records, and `unreadRows` rows; `folder` is `null` for `read-again` |
| `downloads` | `[{ connection, strategy, status, records }]`: `records` are the new ones |
| `transactions` | `{ made, changed, removed }` |
| `suggestions` | `{ matches, accounts }`: questions that wait in the app |
| `needsAttention` | `[{ kind, subject, reason }]`: `kind` is `file`, `replaces`, `waits`, `unread`, `setAside`, `decision`, `connection` or `failed`. Any of them exits 3 |

`status` is `added`, `changed`, `removed`, `unchanged`, `held`, `failed`, `elsewhere` or `noStrategy`. One folder, file or
connection that fails never stops the others.

### `download [--discard-changes] [--copy MARK]`

Replaces the database here by the cloud copy. `--copy` chooses when two devices uploaded without seeing each other; the
marks are listed. The other copy stays in the cloud, so `standing` is then `bothChanged` and it exits 3, until
`mm upload --replace-cloud` keeps only this one. Prints `{ database, name, standing, moved, setAside }`: `setAside` lists
the databases on this device that now hold what was given up.

### `upload [--replace-cloud]`

Uploads the database. Prints the same as `download`.

### `unlock`

Checks the passwords of the credentials file and of the cloud copy, and in a terminal creates a credentials file if there is
none. Nothing stays unlocked afterwards. Prints `{ credentials, cloud }`, each `unlocked` or `none`.

### `tui`

The app full screen in the terminal. It opens the database that the other commands would, and asks for one if there is none:
a path with no file makes a new database. `o` opens another, `?` lists the keys of the page, `q` quits.

| Place | What it has |
|---|---|
| Accounts | every account by who owns it, and an account's page with its payments |
| Transactions | the list, and a transaction with where each figure came from |
| Sources | adding a file or a folder by its path, looking for new files, downloading, reading again, removing, and the report |
| Set-up | the database, its copy in the cloud (check, upload, download) and the credentials file |

It needs a terminal, so it can't be used with `--vault-password-stdin`. It exits `3` if the copy in the cloud couldn't be
uploaded on the way out.

## What differs from version 1

- `schemaVersion` is 2. Logs are in `mm2.log`, and the database opened last is v2's own.
- A database that isn't there is never created, and the one opened last being gone is a usage error.
- `status` has `sizeBytes`, `setUp`, `counts` and `credentials` in place of `vault`. `cloud` says `name`, `provider`, `changed`, `newerInCloud` and `standing`.
- Accounts have no `openingDate` or `categoryId`. `shadow` and `--include-shadow` are now `comparison` and
  `--include-comparison`. Balances have `assetId` and no `kind`.
- `transactions` no longer needs `--account`, has `--asset`, and `--from`/`--to` are dates only. A row has all its
  `legs` in place of one amount with a counterparty; `timestamp`, `kind`, `runningBalance`, `excluded` and `reconciled`
  are now `date`, `balanceAfter` and `voidReason`. A comparison's account has no transactions.
- `transaction ID` is new.
- People have one `name`. Strategies have integer ids, `file` in place of `csv`, `institution`, and no `updatedAt`.
- `import-dirs` lists each folder once, without a row for every folder inside it, and without the last import's time.
- `pdf-lines` has `method`.
- `import reimport` is `import read-again`, without `--force`. `import dirs` has no `--download-only` or `--redownload`, and
  `import apis` no `--download-only`: nothing is staged. `import` prints other fields.
- Connections are downloaded one after the other.
- `download`, `upload` and `unlock` are new.
