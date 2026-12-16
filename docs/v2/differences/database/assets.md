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
| The published asset list, and the coins compiled into the app | `asset_catalog` |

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

### Suffixes of a code: settled

- **`main`:** `AssetCodeRules.stripSuffixes`, set for each strategy.
- **v2:** the same, before the code is passed on.

### Names with more words after them: open

- **`main`:** reads `EURO FRANCE` as the euro, by trying the longest run of words that is a name. Barclaycard writes the
  country after the currency.
- **Open:** either the strategy cuts off the country, for which it would have to know where the name ends, or the pattern
  `EURO .*` is listed. A person can add a pattern today, but a catalogue can't.

### Assets as a file: open

- **`main`:** exports a database's own assets and aliases as `assets.json`, and syncs it with the strategies.
- **Open:** in v2 these are what a person typed and decided, which is the same for accounts and people. One way to carry such
  things between databases would serve all three.

### Prices, investments and property: not on `main`

Nothing to replace. They are [still to design](../../design/database/assets.md#still-to-design), and the kinds are there for
them.

## What gets harder

- **An amount alone no longer says what it is in.** Every list of record lines has to join `record_line_asset`, which can be
  missing.
- **Strategies must say whose code it is.** Every built-in one needs the name of its provider's codes. Banks mostly give
  currency codes.

## Worklist

- [ ] Review the [assets](../../design/database/assets.md) design
- [ ] Publish a catalogue that keeps every coin, and gives each ticker to the one that is normally meant
- [ ] Decide how names with a country after them are read
- [ ] A catalogue format that says whose code each one is
