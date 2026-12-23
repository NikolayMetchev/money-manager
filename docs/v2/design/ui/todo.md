# To do

Status: **outline**. Part of the [UI design](README.md).

**What does the app need from me?** One list of questions, whatever part of the app they come from. An empty list means that
everything the app was told has been understood.

| Question | Example | Answered by |
|---|---|---|
| Something is [missing](../database/reconciliation.md#gaps) | "What was the fee of this withdrawal?" | An amount, or "nothing" |
| Whose is it? | "Whose card ends in 7721?" | An account |
| Which one is it? | "LUNA: Terra or Terra Classic?" | Choosing |
| Are these one? | "Is 1,000.00 to Jo Bloggs the 1,000.00 that Savings received?" | Yes or no |
| It [doesn't agree](../database/records.md#3-check) | "The bank says 650.00, and the card 640.00" | Choosing, or saying that they are two |
| How is this file read? | "Two strategies fit", "which account is it for?" | Choosing |
| [A correction lost its target](../database/history.md#when-a-reading-loses-a-target) | "Which payment was meant to be £50?" | Choose a new target or withdraw it |
| Something failed | "Monzo needs you to log in again" | Doing it |

A [longer list](../database/reconciliation.md#what-needs-a-person) says where each is found.

## How it works

- **A question has all that is needed to answer it,** with what each source says. Nobody has to open three pages first.
- **One answer settles as many as it can.** "Whose card is it?" is asked once, not for each of its 400 payments. So questions
  are grouped by their answer, and those that settle most come first.
- **It says what the answer will do** before it is given.
- **It can be left for later,** and nothing is lost: what is unanswered isn't counted, or is on Unidentified.
- **Saying no is an answer too.** The same question doesn't come back.
- **A question goes by itself** if another file answers it.
- **The same questions are shown where they belong,** on the account or the transaction.

**It isn't a list of everything that could be better.** What needs nothing done, such as what Koinly rounds differently, is
in [Checks](checks.md).

## To fill in

- The form of each kind of question.
- Which of them count towards the number on its icon.
- Answering many alike at once.
- Putting a question off, so that it doesn't show for a while.
