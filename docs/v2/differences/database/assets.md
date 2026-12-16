# Differences from `main`: assets

Status: **for review**. Part of the [database differences](README.md). The design is
[here](../../design/database/assets.md).

## Tables

| `main` | v2 |
|---|---|
| `asset`, `currency`, `crypto` and the `asset_details` view | `entity`, and `asset` with its symbol |
| `currency.code` | A `Currency code`, in `entity_record_identifier` |
| `crypto.code`, which no two coins may share | A `Ticker`, which they may |
| `asset_alias` | Identifiers, such as `Kraken asset code`, and names, such as `POUND STERLING` |
| `asset_alias.publisher` | The source that gives the identifier or the name |
| Which of two tables an asset is in | `asset_record_kind` |
| `currency.fraction_digits`, which can be null | `asset_record_decimals` |
| `scale_factor`, which is always the same | Nothing. One scale for every amount |
| `currency_audit`, `crypto_audit`, `asset_alias_audit` and their triggers | `entity_history` |
| `transfer.asset_id`, `trade.from_asset_id`, `trade.to_asset_id`, set by the importer | `record_line.asset_record_id`, and what is concluded in `record_line_asset` |
| The published asset list, and the coins compiled into the app | `source_catalog` |

This settles [#1795](https://github.com/NikolayMetchev/money-manager/issues/1795), and
[#1331](https://github.com/NikolayMetchev/money-manager/issues/1331), which asks for identifiers with types.

## Feature by feature

### Aliases: settled

- **`main`:** one code means one asset in the whole database. Kraken's `XBT` is therefore an alias for everyone, and a coin
  that really had that code couldn't be told apart.
- **v2:** a code means something for the provider that uses it.
- **Changes:** an alias applies to what is already imported, as assets are recognised again. On `main` the files have to be
  imported again.

### Two coins with one ticker: settled

- **`main`:** the list keeps the best known coin for each ticker and drops the others, so they can't be told apart. The
  published list also leaves out coins whose ticker is a currency's code. The built-in one has 56 of them, such as `CAD`.
- **v2:** the catalogue lists all of them, but the ticker only for the one that is normally meant. Where that is in doubt, a
  person is asked, once for each provider.
- **Changes:** a few files that `main` imports without asking can now wait for an answer. The built-in strategies should be
  tried with the new catalogue, to see that these really are few.

### The catalogue: settled

- **`main`:** installing the asset list adds every currency, and older databases hold every coin. The app also carries the
  coins in its code.
- **v2:** a file in the database, like any other source. Only the assets that are used exist.
- **Changes:** pickers for a currency have to search the catalogue too.

### Assets that an import meets first: settled

- **`main`:** creates a coin for any code it doesn't know, named from its built-in list.
- **v2:** creates an asset, without guessing that it is a coin.

### Merging two assets: settled

- **`main`:** has none. An alias joins what is imported afterwards.
- **v2:** the same merge as for accounts, and it can be undone.

### A trade of an asset for itself: settled

- **`main`:** fails the import if an alias made both sides of a trade one asset.
- **v2:** that event is set aside and the rest goes on. Two assets that were traded for each other can't be merged.

### One code for two coins: settled

- **`main`:** cuts the number off Koinly's `LUNA;3960` and `LUNA;6089`, so both become one coin. The asset list also makes
  `LUNC`, the old coin, an alias of `LUNA`, the new one.
- **v2:** passes on [the id and the code](../../design/import-engine/accounts.md#a-code-with-an-id), and the id decides.
- **Changes:** Koinly's balances for such codes split in two. The catalogue must list `LUNC` for the old coin only.

### Suffixes of a code: settled

- **`main`:** `AssetCodeRules.stripSuffixes`, set for each strategy.
- **v2:** the same, before the code is passed on.

### Names with more words after them: settled

- **`main`:** reads `EURO FRANCE` as the euro, by trying the longest run of words that is a name. Barclaycard writes the
  country after the currency.
- **v2:** a person is asked once for each currency, and answers with the pattern `EURO .*`.
- **Changes:** that is one question more than now.

### Assets as a file: settled

- **`main`:** exports a database's own assets and aliases as `assets.json`, and syncs it with the strategies.
- **v2:** [one file](../../design/database/entities.md#taking-names-to-another-database) of names, identifiers and owners, for
  accounts, people and assets. It is added like any source.
- **Changes:** it isn't kept in step by itself.

### Prices, investments and property: not on `main`

Nothing to replace. v2 has [no prices](../../design/database/assets.md#what-something-is-worth) either. What a source says an
account is worth can be kept, and the kinds of asset are there for funds and houses.

## What gets harder

- **An amount alone no longer says what it is in.** Every list of record lines has to join `record_line_asset`, which can be
  missing.
- **Strategies must say whose code it is.** Every built-in one needs the name of its provider's codes. Banks mostly give
  currency codes.

## Worklist

- [ ] Review the [assets](../../design/database/assets.md) design
- [ ] Publish a catalogue that keeps every coin, and gives each ticker to the one that is normally meant
- [ ] A catalogue format that says whose code each one is
