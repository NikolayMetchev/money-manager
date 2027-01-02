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
| `closed` | [Which of those will get nothing new](#only-what-is-new), so that they are asked once more and then no more |
| `items` | Where the items are in a response. `"result.trades[*]"` also reads an object's values, whose keys are then `{@key}` |
| `rules` | What an item says. A request that only supplies items to others needs none |
| `paging` | How to get the next page, below |
| `window` | The names and format of the two dates it takes, the most days it allows at once, how far back it goes, and [where the next download starts](#only-what-is-new) |
| `ok` | A condition that holds if the request worked, for servers that report errors inside a normal response |
| `keep: false` | Don't store the response. For long lists that are the same for everybody, such as an exchange's pairs |
| `every` | The least time in milliseconds between requests to its path, where the provider limits it more than [`pace`](#talking-to-the-server) allows for |
| `earlierPaths` | Paths the provider once answered it at, so that responses kept from before it moved are still its own: Starling's feed was `…/transactions-between` before it was paged |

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
| `oldest` | The time of the oldest item so far, to ask for what is before it |

Without `paging`, one response is everything.

| Part of `paging` | Says |
|---|---|
| `send` | The query parameter that asks for a page |
| `read` | Where the next token, the last item's id or time, or each item's time is: `next`, `result.nextPageCursor` |
| `link` | The token is a link, and its query asks for the next page |
| `linkQuery` | Which of the link's query parameters to send, when not all: Starling's link also carries a `limit`, which is left out so that every page is as long as the server makes it |
| `decode` | The token arrives percent-encoded, and is decoded so that it goes back as the server wrote it |
| `pages` | An offset counts pages, from one, rather than items |
| `size`, `sizeParameter` | How many items a page holds, and the parameter that asks for that many. A shorter page is the last, except with `oldest` |
| `add` | What is added to the last item's id: 1 asks for the items after it. With `oldest`, what is added to a numeric time: 1 asks again for the items at that very time, for a server that leaves out the end it is given |
| `resume` | With `last`, [a later download goes on](#only-what-is-new) from the last item |
| `formats` | With `oldest`, the items' times are read in these, and the pages stop once they reach what the last download had |

A page ends the walk when it is short, when its token is blank or the one just sent, or when its last item is the one before.
With `oldest`, a server may answer only a stretch of time at once, so a short page says nothing: the walk ends at an empty
page, or at one that reaches no further back.

## Only what is new

The next download starts where the last one ended, with a week's overlap, because payments can change after they first appear.
A window can set another `overlap`, and can say with `reached` that the newest item's time, not the last date asked, is where
it got to.
How far each request got is [stored](../database/content.md#api-downloads) only once all its pages have arrived. A person can
ask for everything again.

**A list paged by the last item can go on where it ended.** With `resume`, a download starts after the largest id (or, if
ids aren't numbers, the last one) in the answers to the same question that were added. It suits a list that only gains
items at its end and never changes one, such as trades. A request that returns nothing new is still made: only asking tells.

**What is closed is asked once more.** Where `closed` holds for an item, such as a pair no longer traded, its request is
made once, which brings what was added before it closed, and then not again. If it stops holding, it is asked as before,
and is asked once more when it closes again.

**How far a request got is kept for what it asks:** its method, path and query, without its dates and pages. So two requests
to one path, one for deposits and one for withdrawals, each start from where they ended.

| Part of `window` | Says |
|---|---|
| `from`, `to` | The query parameters for the first and the last moment asked about. Some servers only take the first |
| `days` | The most days a request may ask about at once |
| `format` | How a moment is written: `iso`, `seconds`, `milliseconds` or `date` |
| `goBack` | How many days back the first download goes |
| `skip` | A condition on a refusal that means the server has nothing that far back, so the window is passed over |
| `overlap` | How many days before where it got to the next download starts. A week unless it says otherwise |
| `reached` | An item's time. The next download then starts just after the newest item, for a server that publishes an item later than the time it gives it, and moves nowhere when it returns none. Binance's daily account snapshots use it with no overlap |

**Windows start at multiples of `days` since 1970.** So the windows a later download asks about are the same as the ones an
earlier one did, and their responses can be compared. Each spans a millisecond less than `days`, as servers count the limit
inclusively. A window that fails stops the request: how far it got is where the next download starts.

A field of an object around an item is `{@up.field}`, from the nearest one that has it. Where `items` is
`snapshotVos[*].data.balances`, an item is one balance, and `{@up.updateTime}` is its snapshot's time.

A rule can read the actual bounds as `{@windowFrom}` and `{@windowTo}` in the request's format. If the response lacks an
event timestamp, a rule can supply the request's start as its provisional date and the attributes `Event time range start`
and `Event time range end` as epoch milliseconds. Overlapping evidence from the same account can then supply the date
of a uniquely matching movement within that interval (up to one year).

A request without a window, paged by the time of its items, stops at the week before the last download, and then counts as
fetched up to now.

An item in the overlap is downloaded twice, in two sources. Its identifier makes them one event, and [the newer one
wins](../database/records.md#when-records-disagree).

Within one download, an item that two windows or pages both return, under the same parent items, is one item with a row in
each response: Wise's statement windows meet at a moment, and an item at that moment is in both. Two items alike in one
response are still two.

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
| `json` | Every request's body is JSON, as Crypto.com's exchange wants: what `put` adds is at its top, and the request's parameters are under `params`, or beside them when that isn't named |

`auth` is one of four:

| | How | Example |
|---|---|---|
| `token` | The person's token goes in a header | Monzo |
| `exchange` | An id and a secret are exchanged for a token that lasts a few hours | PayPal |
| `sign` | Each request is signed. `sign` lists what is signed, in order, and where the signature goes. | Kraken, Binance |
| `jwt` | Each request carries a small signed document, whose fields are listed | Coinbase |

`token` can also have a `challenge`, for a bank that answers "sign this first".

A signed request, as Binance's are:

```json
"sign": {
  "algorithm": "hmac-sha256",
  "message": ["{@query}"],
  "put": [{ "header": "X-MBX-APIKEY", "value": "{@key}" }, { "query": "timestamp", "value": "{@millis}" }],
  "signature": { "query": "signature" }
}
```

`put` adds what is signed with the request, then `message` is signed: text, or `{ "sha256": [...] }` for a hash of parts.
Kraken signs `["{@path}", { "sha256": ["{@nonce}", "{@body}"] }]` with a secret that `secretIs` base64. A part may read
`{@key}`, `{@nonce}` (the time in milliseconds, always more than the last), `{@millis}`, `{@seconds}`, `{@method}`,
`{@path}`, `{@name}` (the request's name), `{@query}`, `{@params}` (the parameters sorted by name, each name then its value) and
`{@body}`; a JWT's fields also `{@expires}` and `{@host}`. The algorithms are HMAC with SHA-256 or
SHA-512 and Ed25519, and for a JWT ES256 and EdDSA. What signing adds is not kept with the download: a kept request is what
was asked, with no key, signature or time in it.

A signature may read the server's clock first using `serverTime`, with a public `path` and a time expression `read`. Its
offset from the local clock is used for `{@millis}` and `{@seconds}` during the download. The public request is unsigned.

For a provider that takes form parameters, `formParameters: true` sends the request's query parameters in its form body.
The kept address still identifies the request and its paging bounds, so a replay can reconstruct which response it is.

A value such as `{@deposit status[refid=refid].txid}` reads the matching items of another request: its `refid` equals the
current item's `refid`. This can add the address and transaction identifier to a ledger movement from a funding-status
answer, which itself moves nothing.

Several comparisons, separated by commas, must hold on the same earlier item. A comparison `value~0=amount`
compares numbers exactly, while `time~7200000=divTime` accepts a difference of up to that many milliseconds. For example,
`{@rewards[asset=asset,value~0=amount,time~7200000=divTime].asset}` finds a reward that a distribution reports again.

When a server rate-limits a request, the downloader starts at `pace.wait` seconds and doubles the delay after each refusal.
Each request has at most one minute of total backoff time and `pace.tries` attempts. The downloader honors longer
`Retry-After` values within that budget. If the server asks for more time than remains, the downloader records the error
and sends nothing more: a server such as Binance bans an address that goes on asking. What was already fetched is kept.

Backing off is for what couldn't be foreseen. A strategy should stay within the provider's documented limits: `pace.every`
is the least time between any two requests, and a request's own `every` the least between requests to its path, for a path
that is limited more than the rest. Requests with one path, such as Binance's fiat deposits and withdrawals, share it.

**Secrets are never in a strategy,** or in the database. They are in the password-protected credentials file. `auth` says only
which ones are needed, so that the app can ask for them.

**A secret only goes to a server that it was given for.** The credentials file keeps, with each connection, the servers that
the strategy named when its secrets were typed in: scheme, host and port. A strategy that now names another one is sent
nothing until the person agrees. A server's redirect is never followed, and of a next page given as a link only the query
is used.

### Requests side by side

**Every request is asked at once,** so a path that waits for its `every` holds up no other path. Two things hold a request
back: those it is `for`, or reads all the items of (`{@deposits[*].coin}`), have to be done first, and it takes its turn for
the pacing that all share. `pace.every` is still the least time between any two requests being sent, and requests to one
path still keep its `every`. Its own items, windows and pages are asked one after another, and how far it got is kept as
before.

- A refusal for asking too often holds up every request, because a provider may count all requests from one address together.
- Requests signed with a `{@nonce}` wait for each answer before the next is sent, because a server refuses a nonce lower
  than one it has had.
- A try of the server asks one request after another.

The download keeps the responses in the strategy's order, whatever order they arrived in, so that reading it again is the
same.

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
