# To do

Status: **for review**. Part of the [UI design](README.md).

## What it answers

**What does the app need from me?** One list of questions, whatever part of the app they come from. An empty list means that
everything the app was told has been understood.

| Question | Example | Answered by |
|---|---|---|
| Something is [missing](../database/reconciliation.md#gaps) | "What was the fee of this withdrawal?" | An amount, or "nothing" |
| Whose is it? | "Whose card ends in 7721?" | An account |
| Which one is it? | "LUNA: Terra or Terra Classic?" | Choosing |
| Are these one? | "Is 1,000.00 to Jo Bloggs the 1,000.00 that Savings received?" | Yes or no |
| It [doesn't agree](../database/records.md#3-check) | "The bank says 650.00, and the card 660.00" | Choosing, or saying that they are two |
| How is this file read? | "Two strategies fit", "which account is it for?" | Choosing |
| Some rows can't be read | "3 rows of bank.csv have no date" | Another strategy, or "leave them out" |
| You typed it, and the bank doesn't list it | "Cash, 40.00, on 6 May" | Joining it, removing it, or "it is right" |
| [A correction lost its target](../database/history.md#when-a-reading-loses-a-target) | "Which payment was meant to be £50?" | Choose a new target or withdraw it |
| Pay isn't complete | "Where is the payslip of January?" | Adding it, or "there was none" |
| Something failed | "Monzo needs you to log in again" | Doing it |

A [table in the database design](../database/reconciliation.md#what-needs-a-person) says where each is found.

**It isn't a list of everything that could be better:**

| Isn't here | Is in |
|---|---|
| A balance or a total that doesn't agree, and what another program has differently | [Checks](checks.md) |
| A newer source that disagrees with what a person decided | [Why](evidence.md#every-fact-says-what-it-rests-on), as their answer still holds |
| A file that is new and was only not added yet | [Sources](sources.md) |

## What it shows

### The list

**A line is one question, and one answer settles all of it.** "Whose card is it?" is asked once, not for each of its 31
payments. In a window, the question that is chosen is beside the list:

```
┌─ To do ──────────────────────────────────┬─ Whose card ends in 7721? ──────────────────────────┐
│ 7 questions                              │ PayPal took 31 payments from a card that no account │
│                                          │ has. Until you say whose it is, 1,204.18 GBP of     │
│ Not added yet                            │ them is on Unidentified.                            │
│   statement.csv                        › │                                                     │
│     Two strategies fit it                │   20 December    Corner Books             −12.40    │
│   Monzo                                › │   14 December    Taxi                     −21.85    │
│     Log in again                         │   9 December     Garden Shop              −64.00    │
│                                          │   28 more                                         › │
│ Not settled yet                          │                                                     │
│ ▌ Whose card ends in 7721?               │ It is                                               │
│ ▌   PayPal, 31 payments                  │   ○ Everyday card                                   │
│   Which LUNA is it?                    › │     Has 29 of these amounts on the same days        │
│     Exchange, 12 trades                  │   ○ Another account …                               │
│   How much was the fee?                › │   ○ One that isn't in the app …                     │
│     Exchange, 9 withdrawals              │                                                     │
│   Which one received 1,000.00?         › │                                                     │
│     Everyday account, 3 May              │                                                     │
│   The bank and the card don't agree    › │                                                     │
│     650.00 or 660.00, 5 January          │                                                     │
│                                          │                                                     │
│ Worth a look                             │                                                     │
│   Are these one account?               › │                                                     │
│     Corner Books, Corner Boks            │                                                     │
│                                          │                                                     │
│ ▸ Put off                              2 │ Put off …                                  Continue │
└──────────────────────────────────────────┴─────────────────────────────────────────────────────┘
```

It has three parts, and one that has nothing isn't shown:

| Part | Holds | Counts |
|---|---|---|
| **Not added yet** | Files and connections. What is in them may answer other questions, so they come first | Yes |
| **Not settled yet** | Everything that keeps an amount from being counted, or in the right account, or that may count it twice | Yes |
| **Worth a look** | What moves no amount: two accounts that could be one because of their names alone, and pay that isn't complete | No |

- **Within a part, those that settle the most payments come first.** The rest are in the order of their dates, newest first.
- **The number on the icon counts questions,** not payments, and only those of the first two parts. A person can get it to
  nothing. What was [put off](#putting-a-question-off) isn't in it. (This is [question Q-U13-2](../../decisions.md#undecided).)
- **It follows the [filter by person](README.md#finding-things),** as the list does. The list says what is left out: "3 more
  are about other people's accounts". A question that has no known account, as of a file, is always there.

On a phone, the question takes the whole screen. After an answer, the next one follows:

```
┌─ To do ──────────────────────────┐      ┌─ ‹  1,000.00 on 3 May ───────────┐
│ 7 questions                      │      │ Which one received it?           │
│                                  │      │                                  │
│ Not added yet                    │      │ Everyday account says            │
│   statement.csv                › │      │   3 May, "J BLOGGS"              │
│     Two strategies fit it        │      │   −1,000.00 GBP                › │
│   Monzo                        › │      │                                  │
│     Log in again                 │      │ It could be either               │
│                                  │      │   ○ Savings, 3 May               │
│ Not settled yet                  │ ──▶  │     "TRANSFER IN"  +1,000.00   › │
│   Whose card ends in 7721?     › │      │   ○ Holiday fund, 4 May          │
│     PayPal, 31 payments          │      │     "DEPOSIT"      +1,000.00   › │
│   Which LUNA is it?            › │      │   ○ Neither                      │
│     Exchange, 12 trades          │      │                                  │
│   How much was the fee?        › │      │                                  │
│     Exchange, 9 withdrawals      │      │ Put off …                   Save │
└──────────────────────────────────┘      └──────────────────────────────────┘
```

### A question

Every question has the same parts, so a person learns it once:

| Part | Says |
|---|---|
| **The question** | In a sentence, with what is known |
| **What each source says** | "Monzo says …", with the date and the words. Each leads to [its place in the source](evidence.md#what-the-source-looks-like) |
| **What it is about** | The payments that the answer settles: the latest three, a count, and a way to all of them |
| **What is wrong meanwhile** | "Isn't counted", "is on Unidentified", or "may be counted twice" |
| **The answers** | All there are, the likely one first, with its reason. Nothing is chosen beforehand |
| **What it will do** | Before it is saved, if it goes [beyond the page](#what-can-be-done) |

Nobody has to open three pages first. The kinds only differ in their answers.

#### Something is missing

What is asked depends on the [kind of gap](../database/reconciliation.md#gaps), never on its name:

| Missing | Asks for |
|---|---|
| A part of a payment | How much of it that was, in the same asset, and which account it went to. It starts with the fee account of the one that paid |
| The other half of an exchange | The asset and the amount. It can't be the asset that was given |
| Another payment | The [form](transactions.md) of a payment, with the date and one account filled in |

**Gaps of one name on one account are one question,** with a line for each. So nine fees are typed in one go, and saved as
one change:

```
│ How much was the fee?                                                  │
│ Exchange says that these 9 withdrawals had the fee in them, and not    │
│ how much it was.                                                       │
│                                                                        │
│                       Sent        Fee            Arrived               │
│   2 May         100.00 USDT   [  1.00 ]            99.00             › │
│                 Wallet received 99.00 on the same day      Use 1.00    │
│   9 May          50.00 USDT   [       ]                              › │
│   7 more                                                             › │
│                                                                        │
│ The fee goes to  Exchange Fees  ▾                                      │
│                                                                        │
│ Use all 6 suggestions     None had a fee        Put off …     Save 1   │
```

- **Lines that are left empty stay in the question.** Only what was filled in is saved.
- **A [suggestion](../database/reconciliation.md#suggested-answers) says where it comes from,** and leads there. A comparison
  source, such as Koinly, suggests answers too.
- **The account of the last answer is offered again** for the next gap of that name: the interest of one bank goes to one place.
- **"None had a fee"** is "nothing to add", for the lines that are still open.

#### Whose is it, and which one is it?

| Known | Asked | The answer holds for |
|---|---|---|
| Something that several accounts may have, such as the last digits of a card | Whose is it? | Every payment with it, from any source |
| A name that several accounts have | Which `SAVINGS` does Santander mean? | That name in the files of [that institution](../import-engine/accounts.md#one-name-at-two-institutions) |
| A name that fits the [patterns](../import-engine/accounts.md#accounts-that-money-passes-through) of two accounts | Which one is it? | That name |
| A code or a name that several assets have | Which LUNA is it? | That provider's code, else that name in the files of that institution |

- **An account is suggested if its own statement has the same amounts on the same days,** and it says so. It is never taken
  without asking.
- **"One that isn't in the app"** asks for a name, and makes an account that has the card.
- **For one payment only,** the account or the asset is changed in its [form](transactions.md). That is no answer to this
  question, which stays for the others.
- **An account can have several cards.** One that was given to the wrong account is moved on the [account's
  page](accounts.md).

#### Are these one?

Each [suggestion](../import-engine/matching.md#suggestions) shows what both sides say, side by side, with what is the same:

| Suggestion | Asked as | Answers |
|---|---|---|
| Several accounts fit | "Which one received 1,000.00?" | One of them, or neither |
| Close amounts | "101.00 was sent, and 100.00 arrived. Is it one payment?" | Yes, and 1.00 was a fee. Yes, and I don't know what the rest was. No |
| Two currencies | "Is −80.00 GBP the 100.00 USD that Shop received?" | Yes, or no |
| Several halves of an exchange | "What was 10.00 GBP exchanged for?" | One of them, or none |
| Several sets that add up | "Which of these make up 10.00?" | One set, or none |
| Two accounts | "Are Corner Books and Corner Boks one account?" | Yes, with the name that stays, or no |

- **Pairs that share a payment are one question.** Two pairs, "to Savings?" and "to Holiday fund?", are one choice of three.
- **"One account?" comes before the payments that led to it,** if the same two names [kept
  matching](../import-engine/matching.md#suggestions). One yes settles all of them.
- **Pairs between the same two accounts are one question** if each has only one candidate: "Are these 8 payments from Current
  what Savings received?" Each has a tick, which can be taken off, and "Yes to 8" says how many.

#### It doesn't agree

An event that is [set aside](../database/records.md#3-check) counts nowhere, so this one says so first:

```
│ The bank and the card don't agree                                      │
│ 5 January. Not counted yet, in either account.                         │
│                                                                        │
│   ○ The bank is right       −650.00     "CARD PAYMENT 0412"          › │
│     Santander, January.csv                                             │
│   ○ The card is right       +660.00     "Payment received"           › │
│     Card, card.pdf                                                     │
│   ○ Something else …                                                   │
│   ○ They are two payments                                              │
│                                                                        │
│ Both have the reference 88120                                          │
│                                                    Put off …      Save │
```

- **"The bank is right" corrects the card's amount,** and the card's own stays visible under [Why](evidence.md#why).
- **If two sources of one account disagree,** "January.csv is right" believes it for that amount, date or description.
- **Events that disagree between the same two sources in the same fact are one question,** with a line for each: "January.csv
  is right for all 12".
- **"Something else"** opens the [form](transactions.md), as for a fee that neither says.

#### How is this file read?

| What is wrong | Answers |
|---|---|
| Several strategies fit | One of them, each with the first rows as it would read them |
| No strategy fits | [Make one](setup.md#the-strategy-editor), or leave the file out |
| It doesn't say whose it is | An account, for this file or for its [folder](../database/folders.md#looking-through-a-folder) |
| Its new version would make payments disappear | Keep both, or take the new one. The payments are listed |
| Some rows can't be read | Look at the [strategy](setup.md#the-strategy-editor), or leave them out |
| A connection needs its secret, or a new login | The step that is missing, and then the download goes on |
| A folder, a file or a download failed | Try again, with the reason |

**What a file or a connection waits for is found and kept by [Sources](sources.md),** and shown there as well. To do has one
line for each reason: "4 files that no strategy fits".

**Rows that can't be read are one question for each source and reason,** and show the rows. After the strategy was put right,
the file is read again, and the question is gone.

#### A correction that lost its target

A file was read again, and the payment that was corrected can't be told from others:

```
│ Which payment was meant to be 47.30?                                   │
│ On 3 May you changed 50.00 to 47.30. The file was read again on 9 May, │
│ and what you corrected isn't there as it was.                          │
│                                                                        │
│   It was      1 May, "HOTEL BRISTOL", −50.00, row 1 of card.csv        │
│                                                                        │
│   ○ 1 May   "HOTEL BRISTOL"    −50.00    row 2                       › │
│   ○ 1 May   "HOTEL BRISTOL"    −50.00    row 3                       › │
│   ○ Another payment …                                                  │
│   ○ None. Forget the correction                                        │
```

- **What was saved together is one question.** Both sides of a payment were corrected as one, and go to the new one as one.
- **Those that look most like it come first:** the same source, amount, date and words.
- **It says what the decision was,** in the words of [History](evidence.md#of-one-thing): a changed date, "these two are one",
  "didn't happen", or an answer to a gap.

#### You typed it, and the bank doesn't list it

A person typed a payment, and later the account's own statement of that day came without it.

| Answer | Does |
|---|---|
| It is this one | Joins them. The payments of those days that nobody typed are listed, nearest amount first |
| It didn't happen | Takes away what was typed |
| It is right | Closes the question. The bank left it out |

#### Pay isn't complete

A payslip is missing between two others, or an employer paid and no payslip says what for. The form is that of
[Pay](pay.md): add the file, fill it in, or "there was none". The missing ones of one job are one question.

### Where the same question is shown

**A question is shown where it belongs, in the same form,** and answering it there takes it off this list.

| Question | On the transaction | On the account |
|---|---|---|
| Something is missing | Under the amount it is about | In the verdict: "9 fees are missing" |
| Whose card, which asset | Beside the amount: "Card ending 7721. Whose is it?" | Of the account on the other side |
| Are these one? | "This could be the 1,000.00 that Savings received" | Both accounts, counted |
| Are these one account? | | Both accounts |
| It doesn't agree | First of all, before the amounts | Every account of it: "1 payment isn't counted" |
| You typed it | "Santander doesn't list this" | Counted |
| A lost correction | The candidates don't show it, as it is about at most one of them | The account it was about |
| Files, rows, failures | | On the [source](sources.md) instead |

- **A transaction has the question itself.** An account has one line, "4 questions about this account", which leads here with
  only those shown.
- **Unidentified** says how much of it each question would explain.

### When there is nothing

"Everything has been understood." If something was put off or left out by the filter, it says how many, and leads to them.

## What can be done

Each is one [`ImportRequest`](../import-engine/README.md#ways-in), so one change, however many payments it settles.

| A person | It becomes | Undone by |
|---|---|---|
| Fills in what is missing, or takes a suggestion | `RequestDecision.AnswerGap`, one for each line | Undoing the change |
| Says that nothing is missing | `RequestDecision.NothingMissing` | The same |
| Says whose card it is | `Edit.AddFacts` with the identifier | The same, or on the account's page |
| Says which account or asset a name means | `Edit.InstitutionName`. If the source has no institution, `Edit.Pattern` | The same |
| Says which asset a provider's code means | `Edit.AddFacts` with the provider's identifier | The same |
| Says that payments are one | `RequestDecision.SameEvent`, between the first and each of the others | The same |
| Says that they aren't | `SameEvent` with `same = false`, for each pair that was offered | The same |
| Says that accounts are one, or aren't | `Edit.Merge`, or `Edit.NotSame` | The same |
| Says who is right about an amount | `RequestDecision.CorrectAmounts` for the other account's line. For two sources of one account, `Believe` | The same |
| Gives a lost correction a new target | The same decision about the new one, and `Withdraw` of the old, together | The same |
| Forgets it | `Withdraw` | Deciding it again |
| Reads a file, tries again | What [Sources](sources.md) does | |
| Leaves rows out, or says that what they typed is right | Closes the question, which is a [decision](../database/reconciliation.md#closing-and-putting-off) | The same |
| Puts a question off | A [setting](../database/reconciliation.md#closing-and-putting-off), with no history | "Ask again now" |

**What it will do is shown first if it goes beyond the page.** This is the engine's preview, so it is exact: "31 payments go
to Everyday card. 29 of them become one with what the card says".

| Answer | Before saving |
|---|---|
| For one payment, with all it is about on the page | It is saved at once. "Undo" stays until the next answer |
| For several payments, accounts that become one, a file, or a card | "Continue" shows what it will do, and "Save" does it |

**Answers don't have to wait for each other.** Saving can take [seconds](../import-engine/README.md#full-pass-baseline). The
next question is there at once, and answers are saved in the background, in order, each as its own change. If one can't be
saved, its question comes back with the reason and what was typed.

### Refusing

**Saying no is an answer too.** The same question doesn't come back, not even when the file is read again. It is asked again
only if something else is asked: another candidate that fits, or rows that can't be read for another reason.

### Putting a question off

"In a week", "in a month", or a date. Until then it is under "Put off", and not in the number.

- **Nothing is lost.** What it is about stays as uncounted, or on Unidentified, as it was.
- **It is still shown on the transaction and the account,** as it is still true there.
- **It is the question that is put off.** Another payment with the card 7721 doesn't bring it back.
- **It is the same on every device.** (This is [question Q-U13-1](../../decisions.md#undecided).)
- **A question goes by itself** if another file answers it, put off or not.

## Where it leads

| From here | To |
|---|---|
| What a source says | [Its place there](evidence.md#what-the-source-looks-like) |
| A payment, an account | Its page |
| "Something else …" | The [form](transactions.md) |
| A file, a connection | Its page in [Sources](sources.md) |
| A strategy | [Its editor](setup.md#the-strategy-editor) |

It is reached from the places, from the [report](sources.md) of an import, which leads to the questions that it raised, and
from an account. Going back from any of them returns to the question, with what was filled in.

## When things aren't normal

| | Is shown |
|---|---|
| Still loading | Everything that is known at once. "Looking for payments that could be one …" stays at the end until those are there. The number is left out until it is complete, as a wrong one is worse than none |
| A database with thousands of questions, as after a first import | The first 50 of each part and a count. The largest groups come first, so a few answers settle most |
| A question with 400 payments | Three of them, and all in a list, read in parts |
| Its question was answered meanwhile, by a file or on another page | "This has been answered", with what by, and the next one |
| Something was saved while a preview was open | It is worked out again before it can be confirmed (`RequestStatus.STALE`) |
| The accounts can't be one, as they met in a payment | That payment, instead of "Save" |
| The amounts don't add up with the answer | What is still missing, and "Save" can't be chosen |
| The credentials file is locked | The connection's question asks for the password first |
| The folder is on another device | "Jo's laptop has to look at this", and nothing to answer |
| The database is locked | All questions can be read. None can be answered or put off |

## Queries

| For | There is | How fast |
|---|---|---|
| Gaps, events set aside, rows and items that can't be read | `ToDoQueries.open`: the first of each, without counts or groups | 10 seconds |
| "Are these one?", for payments | `ToDoQueries.possibleMatches`, which matches everything again. U13a keeps the answer | 90 seconds, and much less after U13a |
| "Are these one account?" | `accountSuggestions`, in the engine, from the same matching | The same |
| Suggested answers to gaps | `suggestedAnswers`, in the engine. It matches everything again | |
| Decisions that lost their target | `decisionsForReview`, as stored text | |
| A preview, or saving | `previewRequest`, `ImportPreview.confirm`, `applyRequest` | Seconds, in the background |

### What has to be added

**The engine, before the page can be built** (U13b):

- **A "no" ends the question.** `matchSuggestions` offers a pair again after `SameEvent` with `same = false`, for every kind of
  suggestion. Pairs that a person took apart have to be left out of steps 5 to 7, and of what they suggest.
- **A "yes" says what the difference was.** `SameEvent` for 101.00 and 100.00 is refused with "The transaction would not add
  up" if both sides name each other, and otherwise leaves 1.00 on Unidentified. It needs the fee as a typed record in the same
  request, and for two currencies, both amounts marked as exchanged. [Transactions](transactions.md) needs the same for
  joining two by hand, so it comes from U7b. Added here: "I don't know" puts the rest on Unidentified in both cases.
- **A decision that lost its target can be answered.** `Withdraw` refuses one now, as it isn't in force. Giving it a
  new target makes the same decision there and withdraws the old one, in one request.
- **What was decided is kept whole.** When a record goes, `saveUnpairedRecordDecision` keeps only what the record was. The
  other record of "these are one", the purchase of a refund, and the answer to a gap are deleted. The
  [design](../database/history.md#when-a-reading-loses-a-target) wants both ends.
- **Closing a question, and putting it off:** the two [tables](../database/reconciliation.md#closing-and-putting-off), a
  `RequestDecision` for the first, and a setting for the second that renews the database's mark.
- **Suggested answers without matching everything again,** from what U13a keeps. They also have to come from comparison
  sources, and to give the other half of an exchange. Now they do neither.

From earlier items: a new account and its card in one request, by `Edit.Create` with facts (U9a), and which records of an
event that isn't counted belong together (U7a).

**The queries, with the page** (U14), each with a limit in `QuerySpeedTest`:

- **`ToDoQueries.questions`,** in place of `open`: one entry for each question, with its kind, what it is about, how many
  payments it settles, the accounts for the filter by person, and whether it is put off. In parts, with the counts of all.
  **The number** is the same query's counts, asked when a database is opened and after each save.
- **`ToDoQueries.question`:** all that one question shows. For a gap, the payment, account and asset, and the account of the
  last answer to that name. For an event set aside, all of its records together, with what each says and what joined
  them. Now each record is a row of its own.
- **Whose, and which one:** lines whose account or asset isn't recognised, by identifier, or by institution and name, with
  the accounts that fit. For a card, also those whose statements have the same amounts on the same days.
- **What was typed and isn't listed:** a function of the engine beside `openGaps`, as it needs the days that each source covers.
- **Decisions that lost their target,** read from the stored text, with the candidates.
- **The questions about one account and about one transaction.** The second is part of every transaction's page, so it has 1
  second.

**Sources** has to keep what a file or a connection waits for, as `ImportOutcome.attention` is gone when the app is closed
(U11a). **Pay** has to find what is missing (U15a). Until then, To do is built without those questions.

## What smaller front ends leave out

| | Leaves out |
|---|---|
| **Phone** | Nothing. A question isn't beside the list |
| **Browser** | Questions about folders, and those that need a download the browser can't make |
| **Terminal** | The picture of a PDF's page, and making a strategy. The rest is the same |
| **Commands** | Answering. `mm import` says what it left for a person, and how many could be one |

## Alternatives rejected

**A tab for each kind of question.** Each would have the form that suits it best. But a person wants to know what to do next,
and would have to open all of them to find out.

**One question after another, without a list.** It works well on a phone, and is how it goes on after an answer. But someone
who came for one thing couldn't find it, and wouldn't see how much is left.

**Count payments in the number.** One unknown card would make it 400, and one answer take it to nothing. A number that jumps
says little about how much there is to do.

**Ask for confirmation every time.** It is safer. But "yes" to two payments that are on the page has no surprise in it, and
there may be fifty of them. Undoing is enough.

**Guess, and list what was guessed.** The list would be empty. But a wrong guess moves money without anybody noticing, and
that is what the app is there to prevent.
