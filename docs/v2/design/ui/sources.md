# Sources

Status: **outline**. Part of the [UI design](README.md).

**What has the app been told, and by whom?** Files, downloads and what was typed are one list, as they all do the same thing.

| Page | The answer | The details |
|---|---|---|
| **All sources** | What there is, what is new, and what couldn't be read | Grouped by where they come from: a folder, a connection, or by hand |
| **A source** | What it gave: records, accounts, balances, and what failed | Its [content](evidence.md#what-the-source-looks-like), with what became of each row |
| **A report** | What adding it did, or will do | Transactions made, changed and gone, new accounts, and questions |
| **What is covered** | For which days we have sources for each account, and where there are holes | |

## Adding

```mermaid
flowchart LR
    F["A file is dropped,<br/>a folder has new ones,<br/>or a download is started"] --> K["It is kept"] --> R["It is recognised<br/>and read"] --> P["<b>The report</b><br/>what it will do"] --> G["It is done"]
    R -- "if it can't be" --> D["To do"]
    G --> D
```

- **There is one way to add,** whatever it is. The app finds out what sort of file it is.
- **Any number are added together,** as one change.
- **One that can't be read is still kept,** and can be looked at. It can be read later, when there is a strategy.
- **Many files a day shouldn't need many clicks.** A person can say that a folder or a connection is added without asking, and
  look at the reports afterwards. If a replaced file would make a transaction
  [disappear](../database/folders.md#when-a-file-is-replaced), they are asked anyway.

## What can be done

Download, add, read again, remove, restore, export the original, erase, and go to the strategy. **Removing shows first what
would go with it.**

## To fill in

- The report, which is the most important page here. A normal month should take a glance.
- Import [folders](../database/folders.md): what is new in each, and how a person says where one is now.
- Reading again after a strategy was changed: which files, and what would differ.
- Making a strategy from a file that nothing recognises.
