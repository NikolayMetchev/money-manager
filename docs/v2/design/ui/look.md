# The look

Status: **chosen: Statement**. Part of the [UI design](README.md).

The Statement look sets type, colours, spacing, and how amounts, lists and problems are drawn.

The picture shows light on the left and dark on the right. At the top are Accounts and a transaction in a window. Below them are
Accounts, a trade, and a plain payment between two accounts on a phone. The people, banks and payments are made up, and chosen to
be difficult: long names, three currencies in one account, a coin with 18 decimals, and an account that doesn't agree with its
statement.

## Shared rules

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
- **On a phone, what a finger touches is at least 48 high.** What is drawn may be smaller. The same goes for a wider screen
  that a finger touches, such as a tablet or a phone held sideways, which is otherwise laid out as a window.
- **A short window still works,** such as a phone held sideways. A menu stays over or under its field, a dialog stays above
  the keyboard, and the strategy editor's heading scrolls away to leave room for the rows.
- **Large type works.** From 1.3 times the normal size, a phone puts amounts under names, and words go on to the next line
  rather than being cut. What stands over a list scrolls, so that the list keeps room. Only the names in the bar at the bottom
  stay small, as there are five of them. Set-up has a [text size](setup.md#what-a-device-remembers) for a computer, which has none
  of its own that reaches the app.
- **Everything works by keyboard.** What has the focus has a ring around it, and Tab always leads on.
- **Everything has a name** for a screen reader, also what is drawn as a sign.
- **Fonts are free to embed on every platform.** Their licences are kept beside them.

## Statement

**Paper and ink.** What a person compares the app with is a bank statement, and this looks like the best one they ever got.

![A. Statement](look/statement.png)

| | |
|---|---|
| Type | Noto Serif Display for titles and the answer, Noto Serif for names and amounts, Inter for what is small |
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

## How the pictures are made

The reusable parts live in `app/presenter/parts` and `app/ui/components`. The fonts are embedded so that each platform draws the same letters. Named columns are used for tables such as Checks and the strategy editor.

Run `bazel test --config=rbe //app/ui/components:test_jvm` to compare the light, dark and large-type pictures. Run `app/ui/components/draw-pictures.sh` to regenerate the pictures after an intentional change.
