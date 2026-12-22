# The look

Status: **waits for the owner**. Part of the [UI design](README.md).

What the pages look like: type, colours, spacing, and how amounts, lists and problems are drawn. There are three directions to
choose from. They show the same content and the same [parts in the same order](README.md#what-every-page-has), so only the look
differs.

| | In one line |
|---|---|
| [A. Statement](#a-statement) | A well-set bank statement: paper, ink and hairlines |
| [B. Workbench](#b-workbench) | An instrument: tables, and as much as fits |
| [C. Cards](#c-cards) | A card for each thing, large and friendly |

Each picture shows light on the left and dark on the right. At the top are Accounts and a transaction in a window. Below them are
Accounts, a trade, and a plain payment between two accounts on a phone. The people, banks and payments are made up, and chosen to
be difficult: long names, three currencies in one account, a coin with 18 decimals, and an account that doesn't agree with its
statement.

## The same in all of them

**Amounts**

- **Figures all have one width,** and an amount ends where the one above it ends. The asset has a column of its own behind it.
- **Out has a minus (−, U+2212), in has a plus.** In is also green, but the sign says it first. An amount between a person's own
  accounts has no sign in a list, as it is neither.
- **Assets are written by their code,** such as GBP, because several share a symbol.
- **Long amounts are never cut silently.** A list shows the first decimals and "…". A page shows all 18, with those after the
  eighth quieter. If they don't fit on a line, they go on in the next one.

**Lists**

- **The name and the amount are read first.** What else is said is under the name, smaller and quieter.
- **What agrees says so in quiet words,** without a sign. A long name takes a second line, and is never cut.

**Problems**

- **Every state on a page has a sign, words and a colour,** and never only a colour:

  | State | Sign | Colour |
  |---|---|---|
  | It agrees | A tick | Green |
  | It doesn't, or isn't counted yet | A triangle | Red |
  | Nobody has explained it | A question mark | Amber |

- **Only a problem has a red ground:** the verdict, and the line of the list where it goes wrong.
- **The button that puts it right has the app's own colour.** Red would say that pressing it is dangerous.

**For everyone**

- **Text has a contrast of 4.5 to 1 or more** with everything it is put on, in light and dark (WCAG AA). `PaletteTest` checks it.
- **On a phone, what a finger touches is at least 48 high.** What is drawn may be smaller.
- **Large type works.** From 1.3 times the normal size, a phone puts amounts under names. Only the names in the bar at the bottom
  stay small, as there are five of them.
- **Fonts are free to embed on every platform.** Their licences are kept beside them.

## A. Statement

**Paper and ink.** What a person compares the app with is a bank statement, and this looks like the best one they ever got.

![A. Statement](look/statement.png)

| | |
|---|---|
| Type | Noto Serif Display for titles and the answer, Droid Serif for names and amounts, Inter for what is small |
| Sizes | Title 25, answer 42, name and amount 15, small 12.5 |
| Colours | Warm paper and brown-black ink, bank green, brick red. In the dark, warm black |
| Spacing | A row is 38 high or more in a window. Edges are 24 to 36 wide |
| Shapes | Hairlines, and a black line under each heading. No boxes, and corners of 2 |
| Lists | Lines of a statement, with the balance after each at the right |
| A transaction | **Gave** and **Received** side by side, as in a book of accounts |
| A problem | A tinted note with a red line above it. If all is well, a tick and a sentence |

- **For it:** it is calm, and unlike any other finance app. Nothing competes with the amounts, and what is wrong stands out at
  once. "Gave" and "Received" is how the app thinks.
- **Against it:** without boxes, spacing has to do all the work, so big forms such as the strategy editor need care. Some find
  serifs old-fashioned. The thin strokes of the display font are only for large sizes.

## B. Workbench

**An instrument.** For someone who sits down on a Sunday to go through everything.

![B. Workbench](look/workbench.png)

| | |
|---|---|
| Type | Inter for words, JetBrains Mono for figures |
| Sizes | Title 19, answer 28, name 13.5, amount 13, small 12 |
| Colours | White and cool grey, cobalt blue. In the dark, blue-black |
| Spacing | A row is 32 high or more in a window. Edges are 16 wide |
| Shapes | Tables with lines and grey headings. Corners of 4 |
| Lists | Tables with named columns. Balances have their decimal points in one line |
| A transaction | A table of accounts, with a column for out and one for in |
| A problem | A tinted strip with a red bar at its left. If all is well, the same strip in grey |

- **For it:** it shows the most. Out and In are columns of their own, so direction can be seen without reading. Tables suit Checks,
  Sources and the strategy editor best.
- **Against it:** it looks like a tool for work. Small type is tiring for some, and on a phone, where rows have to be higher,
  little of the advantage is left.

## C. Cards

**A thing for each thing.** For someone who looks at the phone on the bus.

![C. Cards](look/cards.png)

| | |
|---|---|
| Type | Cantarell, in three weights |
| Sizes | Title 24, answer 40, name 15, amount 16, small 13.5 |
| Colours | Petrol on a pale sea-green ground, coral, yellow. In the dark, green-black |
| Spacing | A card is about 56 high or more, with 8 between them. Edges are 12 to 28 wide |
| Shapes | Cards with corners of 20, and round buttons |
| Lists | A card for each account or payment, with the first letter of its bank |
| A transaction | **From** a card, an arrow, **to** a card |
| A problem | A whole card in coral. If all is well, the same card in the quiet colour |

- **For it:** it is the friendliest, and the easiest to read and touch. A payment is seen to move from one account to another.
- **Against it:** it shows the least: a window has room for about 8 payments, where the others have about 12. With dozens of
  coins or a year of transactions there is much scrolling. Cards inside cards run out of ways to show what belongs to what.

## Chosen

**Nothing yet: it waits for the owner.**

**Recommended: A, Statement.** The app is about being able to trust a number, and following it back to the paper it came from. A
looks like that paper. It shows nearly as much as B, and is as easy on the eyes as C. It also does best what the
[principles](README.md#principles) ask for: what is settled is quiet, and the one thing that is wrong is the only thing in
red.

If A is chosen, two things are worth taking from B: named columns wherever a page is really a table, as in Checks and the strategy
editor, and one column for all balance points where an account holds many coins.

Droid Serif is no longer developed. Its successor is Noto Serif, with nearly the same letters, and would take its place.

## How they are drawn

The pictures are real Compose code, in `screens/look`: the tokens of each direction, and the parts whose form differs. Draw them
again, each page alone as well and the phone with large type, with:

```bash
bazel run //screens/look:draw -- /tmp/look
```

[U2](../../plan/README.md#u-pages) keeps the chosen direction, moves its tokens and forms into the app's own parts, and removes the
other two, their fonts and this module. Desktop and browser can load a font from its bytes, as here. Android needs a file.
