# Recognising accounts and people

Status: **for review**. Part of the [import engine design](README.md).

Sources never use our accounts. One says `20-00-00 12345678`, another `GB29 ABCD 2000 0012 3456 78`, a third `JO SAVINGS`.
Before records can be [matched](matching.md), the engine has to see that all three are one account. Most matching then becomes
easy: "the bank says it paid this account, and this account says it was paid".

## Order

The first of these that gives an answer is used:

| # | Evidence | Example |
|---|---|---|
| 1 | **A person said so**, about this line, a name or a [pattern](../database/accounts.md#names) | "JOINT means Joint Account" |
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
which file came first.

**Merges are followed last.** If the account found has been [merged](../database/accounts.md#merging) into another, the line
is about that one.

**A fee has no name.** It goes to the [fee account](../database/accounts.md#fees) of the account that was charged.

**Nothing is guessed from a similar name.** `AMAZON UK` and `Amazon.co.uk` are two accounts until a person says otherwise. The
app can suggest it. A wrong guess here would move money between accounts, and it would be hard to see why.

## Identifiers

- **Each has a type,** which says whether two accounts can share it, and how it is written:

  | Type | Shareable | Written as |
  |---|---|---|
  | Bank account | No | Country, bank code and account number: `GB 200000 12345678` |
  | IBAN | No | Capitals, without spaces |
  | Card last four | Yes | Four digits |
  | Wallet address, or a provider's own account id | No | As the source gives it |

- **They are put into that form first.** A British IBAN contains the sort code and account number, so it is stored as a
  `Bank account`. Then it is equal to the same account written the other way.
- **The engine knows how to write the first three.** Any other type comes from a strategy, which says whether it can be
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
  doesn't say which. It is treated as a claim with no account, unless it also has an identifier.
- **A payment that names someone else.** It is an account owned by that person, created if needed.

A statement that names its holder gives its account an owner too. Only a strategy knows that a wording is the name of a
person, so it passes that on separately from the name of an account.

People are recognised in the same order: what a person said, then an identifier such as a provider's user id, then the name.

## What is stored

What the source said is kept apart from what the engine made of it, as everywhere in this design:

| Table | Holds | |
|---|---|---|
| [`account_record`](../database/accounts.md#what-was-said) and its names, identifiers and owners | What a source, or a person typing, says about an account | Given |
| `person_record` and its names and identifiers | The same for a person | Given |
| `record_line_fee` | That it is a fee, and what was charged | Given |
| [Decisions](../database/accounts.md#what-a-person-decided) to refuse, merge, or know by a pattern | What a person decided about an account or a person | Given |
| `account_record_account`, `person_record_person` | Whom such a record is about | Concluded |
| `record_line_account` | The account of a line, after merges and decisions | Concluded |

So accounts can be recognised again at any time, without reading the files. When a person merges two accounts, adds an
identifier or corrects a name, the engine repeats this step for the lines concerned, and then matches as usual. There is
nothing special to undo if they change their mind.

Accounts and people themselves are in the [database design](../database/accounts.md). All account records are worked out
together, never one file at a time, so the order of the files can't matter. An account has the names and identifiers of its
records, and each leads back to its source, and to its place there.

## New accounts

An account is created only from a name, or an identifier that only one account can have. The last four digits of a card are
not enough: the line is left without an account, and a person is [asked whose card it
is](../database/reconciliation.md#unknown-accounts-are-not-gaps). An account that no source describes any more, and that no
person has touched, goes again. So importing a file and removing it leaves nothing behind.
