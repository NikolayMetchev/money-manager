# Set-up

Status: **outline**. Part of the [UI design](README.md).

**How is it all arranged?** Visited now and then.

It has two halves, because some of it belongs to the database and some doesn't.

**This database.** It goes wherever the database goes, to another computer or through the cloud:

| Page | Holds |
|---|---|
| **People** | Everyone who owns an account, and who is a favourite. Each has [a page](#a-persons-page) |
| **Assets** | Currencies, coins and others in use, what each source calls them, and [catalogues](../database/assets.md#the-catalogue) |
| **Categories** | The [tree of them](../database/categories.md#changing-the-tree), for [Spending](spending.md) |
| **Strategies** | Those installed, the published ones, and the [editor](#the-strategy-editor) |
| **Connections** | Each login with a provider: whether it works, and when it was last used |
| **Folders** | Those that are watched for new files |
| **Locations** | Holidays, for counting business days |
| **Defaults** | The currency and the location that are used when nothing else says |
| **The database itself** | Its copy in the cloud, and its size |

**This device.** It stays here, whichever database is open:

| Page | Holds |
|---|---|
| **Databases** | Which one is open, where it is, and making or opening another |
| **Credentials** | The password-protected file with the secrets of connections: where it is, unlocking it, and its backup |
| **The app** | How it looks, and what it remembers, such as filters |

**Most of this is reached from where it is needed.** A file that nothing recognises leads to the strategies, a login that has
expired to its connection, and an owner's name to the person. Nobody should have to come here to finish something else.

## A person's page

**What does this person have, and what have we paid each other?** The list of people is seldom opened, but people are
mentioned everywhere.

| Part | Shows |
|---|---|
| What it is | Their name, and whether they are a favourite |
| The answer | What their accounts hold together, in each asset |
| The details | The accounts they own, and the payments between those and ours |
| Why | Which source named them, and as the owner of what |
| History | Names added, owners added or refused, merges |

- **The same page is for oneself and for a friend.** For a friend it is mostly the payments, as their balances are only what
  we have sent and received.
- **What can be done:** rename them, add another name, make them a favourite, say which accounts are theirs or aren't, and
  merge them with another person.
- **From here the whole app can be filtered** to this person.

## The strategy editor

One editor, for [files and APIs](../import-engine/strategies.md). It works on a real file, with three things in view: the row,
the rules, and the record that they make of it. Changing a rule shows at once which records become different, over the whole
file. Every part of a record says which rule gave it.

## To fill in

- The strategy editor, which is the largest page of all.
- The first start, which goes through several of these in order.
- The cloud: what is said, and when, about two copies that differ.
- Folders, whose place on the disk differs from one device to the next, though the database knows them.
- The page of an asset: what is held of it and where, and later its price.
