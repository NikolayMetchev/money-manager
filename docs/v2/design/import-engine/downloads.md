# Downloading from APIs

Status: **for review**. Part of the [import engine design](README.md).

A [strategy](strategies.md) for an API has two parts. One says what to ask for, and how to talk to the provider's server. The
other is rules, and they are the same as for a file: an item of a response is a row.

**Downloading and reading are separate.** The responses are [kept as they arrived](../database/content.md#api-downloads), then
read. So correcting a rule needs no new download.

## An example

```json
{
  "name": "Example Bank API",
  "api": {
    "url": "https://api.bank.example",
    "connect": { "page": "https://bank.example/developers", "steps": ["Create a token.", "Paste it below."] },
    "auth": { "token": {} }
  },
  "requests": [
    {
      "name": "accounts",
      "path": "/accounts",
      "items": "accounts",
      "rules": [
        { "then": { "account": { "name": "Example Bank", "ids": { "Example Bank account id": "{id}" } } } }
      ]
    },
    {
      "name": "details",
      "for": "accounts",
      "path": "/accounts/{@accounts.id}/identifiers",
      "rules": [
        { "then": { "account": {
            "ids": { "Example Bank account id": "{@accounts.id}" },
            "bank": { "country": "GB", "code": "{sort_code}", "number": "{number}" },
            "owner": { "name": "{holder}" } } } }
      ]
    },
    {
      "name": "payments",
      "for": "accounts",
      "path": "/payments",
      "query": { "account_id": "{@accounts.id}" },
      "items": "payments",
      "paging": { "kind": "token", "send": "cursor", "read": "{next}" },
      "window": { "from": "since", "to": "before", "days": 90, "format": "iso", "goBack": 2000 },
      "rules": [
        { "if": [{ "value": "{status}", "is": "DECLINED" }], "then": { "void": "{reason}" } },
        { "then": {
            "time": { "read": "{created}", "formats": ["iso"] },
            "description": "{reference}",
            "identifiers": { "Example Bank payment id": "{id}" },
            "lines": {
              "own": {
                "is": "own",
                "account": { "ids": { "Example Bank account id": "{@accounts.id}" } },
                "asset": { "currency": "{currency}" },
                "amount": { "minor": "{amount}", "of": "{currency}" }
              },
              "other": { "is": "claimed", "account": { "name": ["{merchant.name}", "{counterparty.name}"] } }
            } } }
      ]
    }
  ]
}
```

The details are about an account with the same id, so the engine adds the sort code and the owner to the account that it
already has. No part of the strategy has to join the two.

## Requests

| Part | Says |
|---|---|
| `name` | What other requests call it |
| `path`, `query`, `method` | What to ask. `GET` unless it says otherwise |
| `for` | [Once for each item](#one-request-for-each-item) of another request |
| `if` | Which of those to ask for |
| `items` | Where the items are in a response. `"result.trades[*]"` also reads an object's values, whose keys are then `{@key}` |
| `rules` | What an item says. A request that only supplies items to others needs none |
| `paging` | How to get the next page, below |
| `window` | The names and format of the two dates it takes, the most days it allows at once, and how far back it goes |
| `ok` | A condition that holds if the request worked, for servers that report errors inside a normal response |
| `keep: false` | Don't store the response. For long lists that are the same for everybody, such as an exchange's pairs |

### One request for each item

**`for` is the one way in which requests depend on each other.** The item that was asked about is available as
`{@name.field}`, in the request and in its rules.

```mermaid
flowchart LR
    P["profiles"] -- "for each" --> A["accounts"] -- "for each" --> T["payments"]
    A -- "for each" --> D["details"]
```

A list is written with `[*]`, and is everything that the request has ever returned for this connection. An exchange that only
lists trades for one pair at a time, out of thousands, is then asked about the coins that the person has had:

```json
{
  "name": "trades",
  "for": "pairs",
  "if": [{ "value": "{@pairs.base}", "is": ["{@deposits[*].coin}", "{@conversions[*].to}"] },
         { "value": "{@pairs.quote}", "is": ["USDT", "USDC", "EUR"] }],
  "path": "/trades",
  "query": { "symbol": "{@pairs.symbol}" }
}
```

Each item of `pairs` also says which two coins it is made of. So nobody has to work out that `BTCUSDT` is BTC and USDT.
The example uses a short quote list. Binance uses the existing strategy's 21 configured quotes and its union of seen assets,
including current holdings and historical activity.

### Binance fan-out trial

Two real recorded downloads made 348 and 22 requests to the trade endpoint, each for a distinct symbol within its
download. A read-only replay used the recorded symbols to recover the base set for each download from a public
`exchangeInfo` catalogue with 3,773 symbols.

| Candidate predicate | First download | Second download |
|---|---:|---:|
| Base asset only | 459 | 35 |
| Base asset and the existing quote set | 348 | 22 |

The second predicate reproduced the recorded symbol sets exactly. The replay measures fan-out given those bases and does
not validate how v2 discovers them or whether newly listed pairs contain historical trades. Use both conditions and
maintain a trade-ID cursor per symbol. An incremental run should be checked against the old importer with the same
upstream responses, including an empty page and a symbol that needs another page.

Binance documents weight 20 for a `myTrades` request without an order ID. At that weight the two sweeps represent 6,960
and 440 units of IP weight, before other endpoints, retries and pagination. Use the documented weight
when scheduling calls. [Binance Spot REST account trade list](https://developers.binance.com/en/docs/catalog/core-trading-spot-trading/api/rest-api/account#account-trade-list-user_data)

### Pages

| `kind` | The next page is asked for with | 
|---|---|
| `offset` | How many items, or `"pages": true` for how many pages, came before |
| `token` | Something the last response gave, or a link from which it is taken |
| `last` | The id or the time of the last item |

Without `paging`, one response is everything.

## Only what is new

The next download starts where the last one ended, with a week's overlap, because payments can change after they first appear.
How far each request got is [stored](../database/content.md#api-downloads) only once all its pages have arrived. A person can
ask for everything again.

An item in the overlap is downloaded twice, in two sources. Its identifier makes them one event, and [the newer one
wins](../database/records.md#when-records-disagree).

## Talking to the server

This is the part that differs most between providers, and none of it is about money. It is kept apart from the rules, under
`api`.

| Part | Says |
|---|---|
| `url` | Where the server is |
| `auth` | How a request proves who it is from, below |
| `pace` | The least time between requests, how to recognise that there were too many, and how long to wait then |
| `headers` | Headers that are the same for every request |
| `connect` | For the person: where to get a key, and the steps |

`auth` is one of four:

| | How | Example |
|---|---|---|
| `token` | The person's token goes in a header | Monzo |
| `exchange` | An id and a secret are exchanged for a token that lasts a few hours | PayPal |
| `sign` | Each request is signed. `sign` lists what is signed, in order, and where the signature goes. | Kraken, Binance |
| `jwt` | Each request carries a small signed document, whose fields are listed | Coinbase |

`token` can also have a `challenge`, for a bank that answers "sign this first".

**Secrets are never in a strategy,** or in the database. They are in the password-protected credentials file. `auth` says only
which ones are needed, so that the app can ask for them.

## Connections

A **connection** is one login with a provider. It is what a download [belongs to](../database/records.md#schema), and how far
it got is known for each. Two people can each have their own with one bank. It is a name and a strategy, and
[is stored](../database/strategies.md#connections) with no secret in it.

## When it happens

**A person starts a download.** The app never does by itself. The file with the secrets would have to be unlocked for it, and
many banks ask for a new login every few months. Whoever wants one every night can schedule the
[command](../ui/README.md#front-ends).

## Alternatives rejected

**Special kinds of request,** such as "accounts", "trades", "deposits" and "orders", each with its own list of fields. It is
quick to fill in for a provider that fits. But most don't, and each then needs another optional field. What an item means is
said by the rules, as for a file.

**Building pairs from a list of coins and a list of currencies.** It needs a list that goes out of date, and makes pairs that
don't exist, which have to be checked against those that do. The list of those that do is enough.

**Reading items while they are downloaded.** It needs no storage. But a mistake in a rule could only be corrected by
downloading again, and some providers only go back a few months.
