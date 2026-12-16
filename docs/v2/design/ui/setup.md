# Set-up

Status: **outline**. Part of the [UI design](README.md).

**How is it all arranged?** Visited now and then.

| Page | Holds |
|---|---|
| **People** | Who owns accounts, who is a favourite, their other names, and merging them |
| **Assets** | Currencies, coins and others in use, what each source calls them, and [catalogues](../database/assets.md#the-catalogue) |
| **Strategies** | Those installed, the published ones, and the [editor](#the-strategy-editor) |
| **Connections** | Each login with a provider: whether it works, when it was last used, and its secrets |
| **Folders** | Those that are watched for new files |
| **Locations** | Holidays, for counting business days |
| **This database** | Where it is, its copy in the cloud, its size, and making, opening or closing one |
| **The app** | Language, how dates and amounts are written, and how it looks |

People and assets are here because their lists are rarely needed. Their pages are reached from wherever they are mentioned.

## The strategy editor

One editor, for [files and APIs](../import-engine/strategies.md). It works on a real file, with three things in view: the row,
the rules, and the record that they make of it. Changing a rule shows at once which records become different, over the whole
file. Every part of a record says which rule gave it.

## To fill in

- The strategy editor, which is the largest page of all.
- The first start, which goes through several of these in order.
- The cloud: what is said, and when, about two copies that differ.
- Which of these belong to the database, and which to this device.
