# Recognising accounts, people and assets

Status: **for review**. Part of the [import engine design](README.md).

Sources never use our accounts. One says `20-00-00 12345678`, another `GB29 ABCD 2000 0012 3456 78`, a third `JO SAVINGS`.
Before records can be [matched](matching.md), the engine has to see that all three are one account. Most matching then becomes
easy: "the bank says it paid this account, and this account says it was paid".

Accounts, people and assets are all [entities](../database/entities.md), so one step recognises all three.

## Order

The first of these that gives an answer is used:

| # | Evidence | Example |
|---|---|---|
| 1 | **A person said so**, about this line, else a name [in one institution's files](#one-name-at-two-institutions), else a name or a [pattern](../database/entities.md#names) anywhere | "JOINT means Joint Account" |
| 2 | **An identifier that only one account can have** | IBAN, sort code and account number, a provider's own account id, a wallet address |
| 3 | **An identifier that a few accounts could share**, if only one of ours has it | The last four digits of a card |
| 4 | **A name**, exactly, ignoring case and spacing, among accounts' names and other names | `Monzo` |
| 5 | **Nothing fits** | See below |

```mermaid
flowchart TD
    A["What the source calls the account"] --> P{"Has a person<br/>decided?"}
    P -- yes --> U["That account"]
    P -- no --> I{"Does one of our accounts<br/>have the identifier?"}
    I -- one --> U
    I -- several --> Q["Not decided:<br/>ask a person"]
    I -- none --> N{"Does one have<br/>the name?"}
    N -- "one, with no different<br/>identifier of that kind" --> U
    N -- several --> Q
    N -- "no, or it has<br/>a different one" --> W{"Did the source give a name, or an<br/>identifier only one account can have?"}
    W -- yes --> C["A new account"]
    W -- no --> X["No account:<br/>matching may find it"]
```

**Names never overrule identifiers.** Two people called Jo Bloggs have different account numbers, and are two accounts.

**If several accounts have the name, a person is asked.** The app never takes the first one it finds, as that would depend on
which file came first. The exception is a statement's own account. If only payees have its name, each with an identifier of its
own, the statement gets an account of its own: it speaks for one, and nothing says that a payee is it. So Curve's export is
about "Curve" even when a bank paid two others called Curve.

An account that [money passes through](#accounts-that-money-passes-through) is also what its bare name means to others. A
bank that writes `PAYPAL`, with no identifier, means PayPal's account, even if others that somebody paid are called that too,
each with a number of its own.

**Merges are followed last.** If the account found has been [merged](../database/entities.md#merging) into another, the line
is about that one.

**A fee has no name.** It goes to the [fee account](../database/accounts.md#fees) of the account that was charged.

**Nothing is guessed from a similar name.** `AMAZON UK` and `Amazon.co.uk` are two accounts until a person says otherwise. The
app can suggest it. A wrong guess here would move money between accounts, and it would be hard to see why.

### One name at two institutions

Two banks both write `SAVINGS`, and mean different accounts. Neither gives a number. A person is asked, as two accounts have
the name, and can answer for all files of [that institution](strategies.md#institution): "in Santander's files, `SAVINGS` is
this account". It is a [decision](../database/entities.md#what-a-person-decided), asked for once, and it says nothing about
any other bank's files.

This works for people and assets too. A code that a provider uses in its own way has its [own
identifier](#assets) already.

## Accounts that money passes through

A card's statement says `PAYPAL *UBER`. The money went to Uber, through PayPal. The engine takes such a name apart:

```mermaid
flowchart LR
    N["<code>CRV*PAYPAL *UBER</code>"] -- "Curve is written<br/><code>CRV\*(.+)</code>" --> N2["<code>PAYPAL *UBER</code>"]
    N2 -- "PayPal is written<br/><code>PAYPAL \*(.+)</code>" --> N3["<code>UBER</code>"]
    N -.-> C["through <b>Curve</b>"]
    N2 -.-> P["through <b>PayPal</b>"]
    N3 -.-> U["to <b>Uber</b>"]
```

- **The pattern is something known about the account,** like its name. It comes from [PayPal's own
  source](../database/accounts.md#accounts-that-money-passes-through), or a person types it. Then it works for every card, and
  no strategy of a card has to know about PayPal.
- **What is left is a name like any other.** Uber is recognised in the usual order. Any identifiers that the claim has are
  Uber's.
- **What a person said about the whole name comes first.** If someone says that `PAYPAL *UBER` is Taxi, it is Taxi.
- **If patterns of two accounts fit, a person is asked,** unless one comes first: what it leaves is still written the other's
  way, with the same end. PayPal's pattern allows any prefix, so it fits `CRV*PAYPAL *UBER` as Curve's does, and Curve is first.
- **It is still one claim.** It can be [met](matching.md#a-payment-through-other-accounts) by the own line of any account on
  the way, and the first of them that has one is taken. If none has, the money went to Uber, and the app shows "through
  PayPal". Nothing is made up for PayPal's account, where it would come in and go out again.

## Identifiers

- **Each has a type,** which says whether two accounts can share it, and how it is written:

  | Type | Shareable | Written as |
  |---|---|---|
  | Bank account | No | Country, bank code and account number: `GB 200000 12345678` |
  | IBAN | No | Capitals, without spaces |
  | Account number | Yes | Country and account number, for a statement that writes no bank code: `GB 12345678` |
  | Card last four | Yes | Four digits |
  | Wallet address, or a provider's own account id | No | As the source gives it |

- **They are put into that form first.** A British IBAN contains the sort code and account number, so it is stored as a
  `Bank account`. Then it is equal to the same account written the other way. A `Bank account` also says its `Account number`,
  so a statement that names an account by number alone finds the account a bank feed named by sort code and number, if only
  one of ours has that number.
- **The engine knows how to write the first four.** Any other type comes from a strategy, which says whether it can be
  shared. Two strategies that use one type must agree, or the second is refused.
- **An account can have several**, such as a bank account whose sort code changed.
- **An identifier that only one account can have is never on two.** If giving it to a second is what a person wants, the two
  accounts are really one, and the app offers to merge them.
- **They come from an account's own sources, or from a person.** A new account made from a claim starts with the identifiers
  that the claim gave. When a statement arrives with the same identifier, it is therefore the same account, and it takes the
  statement's name.
- **They are never learned from matching.** If the bank says it paid `20-00-00 12345678`, and Savings received the same amount
  that day, that suggests who the number belongs to, and the app can suggest it. If the engine assumed it, one wrong match
  would cause the next, and the result would depend on the order of the files.

## People

A person has names too, and owns accounts. The engine uses this for two things:

- **A payment that names the holder of the account.** It went to or came from another of their accounts, and the source
  doesn't say which. It is treated as a claim with no account, unless it also has an identifier. The holder is whoever the account is known
  to be owned by: the statement may say so, another source may, or a person.
- **A payment that names someone else.** It is an account owned by that person, created if needed.

A statement that names its holder gives its account an owner too. Only a strategy knows that a wording is the name of a
person, so it passes that on separately from the name of an account.

People are recognised in the same order: what a person said, then an identifier such as a provider's user id, then the name.

## Assets

An asset is recognised in the same order. What is special is the code, because most files give one without saying what sort of
code it is. A strategy passes it on as [the provider's own](../database/assets.md#identifiers):

| # | Evidence | Example |
|---|---|---|
| 1 | **A person said so**, about this line, a name or a pattern | "This line is in Terra Classic" |
| 2 | **An identifier that only one asset can have**, including a provider's code that someone listed for that provider | Currency code `GBP`, an ISIN, Kraken asset code `XBT` |
| 3 | **A provider's code that nobody listed**, if only one asset has it as a currency code or a ticker | Binance asset code `ETH` |
| 4 | **A name**, exactly | `POUND STERLING` |
| 5 | **Nothing fits** | A new asset, shown by its code |

```mermaid
flowchart TD
    A["Crypto.com says <code>LUNA</code>"] --> L{"Did someone list what<br/>Crypto.com means by it?"}
    L -- yes --> U["That asset"]
    L -- no --> T{"How many assets have it as a<br/>currency code or a ticker?"}
    T -- one --> U
    T -- several --> Q["Not decided:<br/>ask a person"]
    T -- none --> N{"Does one have<br/>the name?"}
    N -- yes --> U
    N -- no --> C["A new asset"]
    Q -. "the answer is listed for Crypto.com" .-> L
```

- **The assets of a [catalogue](../database/assets.md#the-catalogue) are counted too**, even those that nobody has yet. It
  lists a code only for what is [normally meant by it](../database/assets.md#the-catalogue), so being asked is rare.
- **One answer is enough.** It is stored as "Crypto.com asset code `LUNA` is Terra Classic", a typed identifier. It settles
  every line of every Crypto.com file, and nothing from other providers.
- **Currencies don't go before coins.** If one asset has a code as a currency and another as a ticker, those are "several"
  too.
- **Codes that nothing explains, and that are written the same, are one asset.** So a new coin that moves from one exchange to
  another is the same coin at both. If it isn't, a person refuses the code for one of them, and it becomes an asset of its
  own.
- **Only the strategy knows how a provider dresses up its codes,** such as `DOT.S` for DOT that is earning. It takes that off
  first.
- **If no asset can be given, the event is set aside.** For an account there is
  [Unidentified](../database/records.md#2-work-out-the-legs). But an amount of an unknown asset can't be added to anything.

### A code with an id

Some providers give a code that people read, and an id that is never used twice: Koinly's `LUNA;3960`. The strategy passes on
both, and says that [several assets can have the code](strategies.md#lines).

1. **The id alone decides, if somebody listed it.**
2. **Otherwise the code is looked up** as in step 3 above. Assets that are known to have a different id of that type are left
   out, as [for accounts](#order).
3. **Two ids never get one asset by themselves.** If the code would give both the same one, a person is asked which of them it
   is. They can be merged, but only by a person.

| Koinly says | The catalogue has | Result |
|---|---|---|
| `BTC;1` | One `BTC` | Bitcoin, and nobody is asked |
| `LUNA;3960` and `LUNA;6089` | Two with `LUNA` | A person is asked. Once `3960` is Terra Classic, only Terra is left for `6089` |
| `ETH;3`, and `ETH;9000` for a worthless token of that name | One `ETH` | A person is asked. Once `3` is Ether, `9000` is an asset of its own |

So a token that borrows a well-known code can make the real one wait for an answer. That is better than adding it to the real
one's balance. A catalogue that lists the provider's ids prevents it.

## What is stored

What the source said is kept apart from what the engine made of it, as everywhere in this design:

| Table | Holds | |
|---|---|---|
| [`entity_record`](../database/entities.md#what-was-said) and its facts | What a source, or a person typing, says about an account, a person or an asset | Given |
| `record_line_fee` | That it is a fee, and what was charged | Given |
| `account_record_through` | How names say that money goes through an account | Given |
| [Decisions](../database/entities.md#what-a-person-decided) to refuse, merge, or know by a pattern | What a person decided about an entity | Given |
| `entity_record_entity` | What such a record is about | Concluded |
| `record_line_through` | The accounts that a line's money passes through | Concluded |
| `record_line_account`, `record_line_asset` | The account and the asset of a line, after merges and decisions | Concluded |

So entities can be recognised again at any time, without reading the files. When a person merges two accounts, adds an
identifier or corrects a name, the engine repeats this step for the lines concerned, and then matches as usual. There is
nothing special to undo if they change their mind.

Entities themselves are in the [database design](../database/entities.md). All entity records are worked out together, never
one file at a time, so the order of the files can't matter. An entity has the names and identifiers of its records, and each
leads back to its source, and to its place there.

## New accounts

An account is created only from a name, or an identifier that only one account can have. The last four digits of a card are
not enough: the line is left without an account, and a person is [asked whose card it
is](../database/reconciliation.md#unknown-accounts-are-not-gaps). An account that no source describes any more, and that no
person has touched, goes again. So importing a file and removing it leaves nothing behind.
