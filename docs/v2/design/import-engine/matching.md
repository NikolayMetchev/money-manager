# Matching

Status: **for review**. Part of the [import engine design](README.md).

Matching decides which records are the same event. It sees records only, whatever source they came from, and it is the only
place where this is decided.

It looks at our own records, and those [adopted](../database/reconciliation.md#adopting-an-event) from a [comparison
source](../database/reconciliation.md#comparison-sources). Among the sources of one comparison, only steps 1 and 2 are used,
to recognise an event in overlapping exports. Comparing them with ours is [something
else](../database/reconciliation.md#comparing). [Stated figures](../database/reconciliation.md#stated-figures) take no part.

A wrong match hides a payment. A missed one counts a payment twice, or leaves it on Unidentified, where it can be seen. So
**the engine matches when the evidence is good, and asks when it is not.**

## What the evidence is

| Evidence | Strength |
|---|---|
| A person said so | Final |
| An identifier of the event, such as a bank's transaction id | Strong |
| Whose account each line is about | Strong, once accounts are [recognised](accounts.md) |
| The amount and asset | Needed by every step but the first, and weak alone |
| The time | Picks between candidates |
| The description | Never decides. Shown to a person who has to choose. |

Descriptions are left out on purpose. Two banks word the same payment differently, and one bank words two payments the same
way.

## Steps

Each step works on what the earlier ones left:

```mermaid
flowchart TD
    D["<b>Decisions</b><br/>A person said they are, or are not, one event"]
    S1["<b>1. Shared identifier</b>"]
    S2["<b>2. The same line twice</b><br/>Two sources about one account"]
    S3["<b>3. Each names the other</b>"]
    S4["<b>4. One names the other</b>"]
    S5["<b>5. Several lines add up to one</b>"]
    S6["<b>6. Amount and time alone</b>"]
    S7["<b>7. Two halves of an exchange</b>"]
    Q["<b>Suggestions</b><br/>for a person"]
    D --> S1 --> S2 --> S3 --> S4 --> S5 --> S6 --> S7 --> Q
```

| Step | Two records are one event if | Example |
|---|---|---|
| **1** | They share an identifier. | The rows of one trade. A £50.00 hold, later settled at £47.30. |
| **2** | They are from different sources, and their own lines have the same account, asset and amount. | Two bank files whose dates overlap |
| **3** | Each claims what the other's own line says. | Bank: "640 to Card". Card: "640 from Bank". |
| **4** | One claims what the other's own line says, and the other doesn't name somebody else. | Bank: "640 to Card". Card: "640 received". |
| **5** | Two to four claims of one source add up to the other's own line exactly, and no other set of them does. A refund among them counts against the rest. [Trades](#one-trade-or-several-fills) add up too. | Card: £21.58 and £0.27 to Uber. Uber: £21.85. Or card: £107.84 to Uber, and £0.03 back. Uber: £107.81. |
| **6** | The amounts are opposite, or one arrived as the other says, at least one doesn't say where its money went or came from, and only one account fits. | Bank: "1,000 to Jo Bloggs". Savings: "1,000 received". |
| **7** | Each is [one half of an exchange](#an-exchange-in-two-files), from the same institution, at most five seconds apart, and no other half fits. | One file: "Exchanged to EUR, −10 GBP". Another: "Exchanged to EUR, +11.50 EUR". |

In steps 2 to 6 the two have to be close enough in [time](#time): three business days, unless a strategy [sets another
window](#settings).

Two more conditions apply:

- **Step 2, on different days.** Two files may date one payment a day apart. They may also each have a £3 coffee, on different
  days. They are one line only if each file covers the other's day: if January's file ends on the 4th, and February's starts
  on the 5th, a coffee on each side is two coffees.
- **Records of one strategy.** A strategy reads an event the same way in every file it reads. Two of its records are the same
  event in step 2 only on the same day and with the same other side: when two card statements that overlap each list a £2.35
  purchase, on the 6th and the 8th, or one at Tesco and one at Pret, they are two purchases. They never add up to each other
  in step 5 either: a purchase it wrote whole in one file it wrote whole in the other. A strategy whose dates do move says so
  by [setting a window](#settings): Crypto.com's card lists a purchase at the time it was made, and in a later file at the time
  the shop charged it. Its records can then be one event on different days, if each file covers the other's.
- **Steps 4 and 6, naming somebody else.** If Savings says the money came from another bank, whose statement we also have,
  then it did not come from this one.
- **Step 6, both naming somebody.** One of the two has to say nothing about where its money went, or name the other. If Card
  says the money came from Savings, and the bank says it sent the same amount to Shop, they are two movements, even when we have
  neither statement. A claim about a person's account says where the money went even without their statement: if the bank
  received money from Jane Doe, it is not the money Savings sent to the bank.

- **Step 6, an account with no statement in that asset.** An account we have a statement of still says nothing about what that
  statement never lists. If a bank pays 200 pounds to a wallet whose export lists only coins, and the wallet's cash account
  received 200 pounds from nobody it names, they are one payment. That holds too if the bank calls the wallet's company a
  person, as the wallet is ours.
- **Steps 5 to 7, overlapping files.** What step 2 joined is one record of the payment for the later steps, so a payment that
  two statements list can be met like one that is listed once.

### Corrected values

A person can [correct](../database/history.md#correcting-a-value) the amount or the date of a record. **Two records then fit
if they do with what the source said, or with what the person said.**

- **With what the person said:** a scan was read as £649, and corrected to £640. The payee's record of £640 now fits.
- **With what the source said:** two files of one bank both list £50.00. If one is corrected to £47.30, they are still the
  same payment. Comparing only the corrected value would take them apart, and count it twice.

If both lead to a match, the corrected value's is preferred. An account or an asset that a person corrected is simply the one
that the line [is about](accounts.md#order).

## Choosing between candidates

Within a step, all candidates are found first. Then as many as possible are paired, one to one, and among the ways to do that
the nearest in time are preferred.

**As many as possible comes first**, because the nearest alone can leave a payment out. With a window of one day, Savings
received 5.00 on the 12th and the 13th, and the bank sent 5.00 on the 11th and the 12th. Pairing the two of the 12th looks
best, but then the 11th and the 13th are too far apart, and one payment counts as two. In order, both pair.

**A match uses up both sides.** When the bank's claim is met by Savings, then Savings' claim "from somewhere" is met by the
bank too. It can't go on to meet another payment of the same amount.

**A record that the other source lists exactly as well pairs only with that.** Exactly means the same day, description and
lines. If both list several such copies, as many each, they pair in order: the first with the first. Otherwise three statements
covering the same days, each listing two £350 cash deposits, could pair them crosswise (first with second, second with third,
third with first), and no group could take the third pair, so one deposit would count twice. Copies beyond what the other
source lists are free: if a card's workbook lists six charges alike, and its CSV words three of them as reversed refunds, those
three pairs are made too.

**Records of one strategy pair first.** Step 2 joins them before any other source's: one strategy's copies are the surest
pairs. Two card QIFs and a PDF statement, each listing two £30 and two £50 payments, would otherwise pair a QIF with the PDF
where the QIF's copy in the other QIF was the pair, and leave no group for the rest.

**At the same time, a pair whose other sides agree is preferred.** Two statements each list £7 from Ann, from Bob and from Cat
on one day: each payer pairs with itself, not with whoever is listed in the same place.

**When the times are equal too**, the order is the newest source first, then the source's own key (a file's checksum), then
the place in it. The choice doesn't change any balance, but it has to be the same every time.

**Step 6 is stricter.** With only an amount and a time, the nearest is a guess if the other end could be Savings or ISA. If
more than one account fits, nothing is matched and it becomes a [suggestion](#suggestions).

One record says more than that. If it says nothing of the other side, or names an account owned by the same person as its
own, which may only be another name for one of theirs, then a candidate that names its account, or is named by it, counts
before the rest. A bank says it paid Savings, Savings says the money came from an account number that nobody has yet joined
to the bank, and a wallet sent the same amount that day to nobody it names: the bank and Savings are one payment. A record
that names somebody else, such as a shop or an exchange, says where the money went, and no candidate is put before another
for it.

Of candidates at the same time, one that names the other is preferred too: a bank may list two payments of one amount on a
day, one saying whom it paid and one not.

## When a match is refused

Joining two records also joins everything each is already matched to. The whole group has to make sense, or the match isn't
made:

1. **A leg never has two lines from one source**, unless they share an identifier, or step 5 added them up. A statement that
   lists two coffees means two coffees.
2. **A leg is about one account.** A claim that names none can't join Savings' line and ISA's.
3. **Two sources that cover the same account and days agree line for line.** A group can't contain a payment that one of them
   lists and the other, covering that day, doesn't, unless it is part of a sum from step 5.
4. **Records whose identifiers of one kind are all different are two events**, when they are for the same account. A record
   can have several of a kind, and one in common is enough. The fills of one trade are excepted.
5. **No two records in it were separated by a person.**

A match from step 1, or made by a person, is never refused. If such a group doesn't make sense, it is [set
aside](../database/records.md#3-check) and reported.

## Time

**Two records can match if they are at most three business days apart.** A business day is one on which both accounts'
locations are open. Each location says which days of the week are its weekend; an account at no location has Saturday and
Sunday.

Three suits nearly every source, because a window only decides how far to look. The steps decide what counts, and the nearest
candidate wins. In the [trial](#tried-on-real-records), windows of two, three and five days gave almost the same matches. A
source that stamps its payments to the second doesn't need a narrower one, as its nearest candidate is seconds away.

A strategy can [set another window](#settings) for its sources.

Step 1 has no window. A hotel can settle weeks after it took the hold. Step 7 has one of its own, as both halves come from one
institution's clock.

If either record gives only a date, the distance is counted in days, not hours. Midnight is not a time that anyone gave.

## Settings

The steps are the same for every source, but a value in them can be made a setting. Each setting has a default that suits
nearly every source. A strategy's config may set another value, and the [batch](batch.md#the-model) carries only what was set.

| Setting | Default | When a source might need another | If both sources set it |
|---|---|---|---|
| `MatchingWindow` | 3 business days, and the same day for two files of one strategy | Cheques and foreign transfers take longer. A feed of many small equal payments may be safer with less. A card dates a payment again when it is charged. | The wider |

A match has two sources, so a setting needs a rule for combining them:

- **Neither sets it:** the default.
- **One does:** that value, whether it is more or less strict than the default.
- **Both do:** what the last column says. It must give the same answer from either side, so that it doesn't matter which
  source came first.

`MatchingWindow` is the only setting. Another can be added if it:

1. Adjusts a value in a step that every source goes through. It can't add, skip or reorder steps, or name another source.
2. Has a default, so that a strategy which says nothing works.
3. Has a rule for two sources that both set it.
4. Is needed by a real source. If most sources would need it, the default is wrong.

Settings are [stored with the source](../database/content.md#what-became-of-each-row), as later files are matched with it too.
If a strategy's config changes, the new values apply when its sources are read again, like any other change to a strategy.

## Worked examples

### A payment through other accounts

A card pays Uber, through Curve and then PayPal. Its statement calls that `CRV*PAYPAL *UBER`, which is [taken
apart](accounts.md#accounts-that-money-passes-through). Three sources each see a part, and PayPal's export lists the money
from the card and the payment to Uber as two records:

```mermaid
flowchart LR
    subgraph c["Card's record"]
        c1["<b>Card −21</b>"] --> c4["+21 through Curve<br/>and PayPal, to UBER"]
    end
    subgraph v["Curve's record"]
        v1["? −21"] --> v2["<b>Curve +21, −21</b>"] --> v4["+21 through PayPal,<br/>to Uber Trip"]
    end
    subgraph p["PayPal's records"]
        p1["? −21"] --> p2["<b>PayPal +21</b>"]
        p4["<b>PayPal −21</b>"] --> p3["Uber +21"]
    end
    c4 -. "step 4" .-> v2
    v4 -. "step 4" .-> p2
```

Own lines are in bold. There is no step for payments that pass through an account. A claim that names several can be met by
any of them, and the first that has an own line is taken. So Curve meets the card's claim, and PayPal meets Curve's. Curve's
record passes the money on, so it is matched as two halves: the card and Curve's money in, and Curve's money out and where
it went. Each half meets the others' records on its own, and what the two halves meet is one transaction. If Curve's file
isn't here, PayPal meets the card's, also when the card paid in two parts that [add up](#steps) to PayPal's one (step 5).
The card's, Curve's and PayPal's records of the money reaching PayPal become one transaction, and PayPal's payment to Uber
is another: PayPal's statement names the shop and the currency it was paid in.

### An amount that includes a fee

The bank says −101 and claims +100 for the payee and +1 for the fee. The payee says +100. That is step 3 or 4, with nothing
special about it.

If the bank says only "101 to Savings", and Savings says "100 received", the engine can't know whether £1 was a fee or these
are two payments. It becomes a suggestion, with the difference shown. When a person accepts, the £1 is kept as a record from
that person, so that the transaction adds up.

### A fee that nobody states

An exchange says it sent 1 BTC, and the wallet says that 0.9995 arrived.

- **If they share an identifier,** such as the blockchain's, it is one payment, and the rest can only have gone on the way.
  The [missing 0.0005 is taken to be a fee](../database/records.md#a-fee-that-nobody-states).
- **If they don't,** it is a suggestion, as above.

The same goes for a fee that has a row of its own. If it shares an identifier with the payment, they are one event. Otherwise
joining them is a suggestion.

### A payment in two currencies

A card in pounds pays a shop that takes dollars. The card's statement says `-80.00 GBP` and also `100.00 USD`.

| Record | Own line | Claim |
|---|---|---|
| Card | −80 GBP, exchanged | The shop received +100 USD, exchanged |
| Shop | +100 USD | |

The claim is in the shop's own currency, so steps 3 and 4 work as always. If the statement doesn't give the original amount,
the card only claims that the shop received 80 GBP. Nothing then matches by itself, and a person can accept it as a
suggestion. A rate of exchange is never guessed.

### One trade, or several fills

An exchange's API lists three fills. Its CSV has one trade, with their sum. Step 5 finds that too, between the own lines of
two sources about one account:

- **Both assets have to add up,** what was given and what was received. One of the two alone proves little.
- **Two to four fills** are tried. If all of them and the trade name the same [order](../database/orders.md), any number are.
- **Sources round differently,** so the sums are compared at the decimals that both give. That holds for a trade against a
  single fill as well.
- **A trade only ever matches a trade,** what one account gave and received in two own lines. In step 2 both of them have
  to agree, on the same day; in step 5 both sums do.

- **Of payments, the parts and the whole name one other side,** or one of them names nobody. What went to savings on three days
  can come to the amount of a later payment to somebody else.

They become one transaction. [The sum gives the amount](../database/records.md#2-work-out-the-legs), and each fill is still
there as a record. If the CSV is removed, there are three trades again.

### An exchange in two files

Some banks have a file for each currency. Pounds go out in one, and euros come in in the other. Each record is half of an
exchange: one own line marked as exchanged, and nothing on the other side. Step 7 joins two halves if:

- one gives and the other receives, in different assets,
- both files are from the same [institution](strategies.md#institution),
- they are at most five seconds apart, and neither fits a third.

If several fit, it is a suggestion. Until the other file is added, what was received is on
[Unidentified](../database/records.md#2-work-out-the-legs), so nothing looks finished that isn't.

A half can carry a fee of its own: the fee is paid to the account's fee account, and the half still waits for its other
side. Overlapping exports repeat a half; the repeats are one record of it, which step 7 pairs like any other. A half whose
other file never comes has a gap, "the other half", and a person answers it with where the money went (the half's own account,
for a bank's exchange), in which currency and how much: that line is the other half until a file states that account in
that currency, when the file's half takes over. An answer that names no account leaves what was received on
Unidentified, in the currency it names.

### A salary

A payslip claims £2,400 was paid, and doesn't say where. The bank received £2,400 from `ACME LTD`. If the payslip's employer
is recognised as Acme, or the bank's line names no account we have a statement for, step 6 joins them. A bank often names a
payer by a payment reference, or by a short name that it takes for a person's: both are such accounts. A line that names Acme or nobody comes first. If more than one line
fits, the payslip stays on its own.

### A refund

A refund is money coming back. It is an event of its own, not another record of the purchase. [Linking
it](../database/transactions.md#what-counts-as-one-transaction) to the purchase is a separate matter.

## Suggestions

These are shown to a person, and change nothing until they answer:

| Suggestion | Because |
|---|---|
| These could be one event | Step 6 found more than one account that fits |
| These could be one event, with a fee of £1 | One names the other, and the amounts are close |
| These could be one event, in two currencies | One names the other, and the amounts are in different assets |
| These could be the two halves of one exchange | Step 7 found several that fit |
| These lines could be one payment | More than one set of lines adds up to it |
| These accounts could be one | The same two names keep matching, or a name is nearly the same |

An answer is a [decision](../database/history.md#decisions), yes or no, so the same question isn't asked again.

Two accounts "keep matching" when records were matched as one event more than once, and each time one claims the first account
where the other's own line is the second, for the same amount, whether the event was set aside or the first was [taken to be
the second](../database/records.md#which-claims-count). A name is "nearly the same" when,
with only its letters and digits kept and case ignored, it is at least five long and one letter away from the other. Two
accounts that met in one transaction are never suggested, as they can't be merged.

### Kept with every change

Every change that can alter the suggestions [matches everything](README.md#matching-everything-or-only-what-changed), and so
finds them anyway. It keeps them, writing only what differs, in the same transaction as the rest of the change. Asking "are
these one?" then only reads them. They are a conclusion like a transaction is: always what matching everything again would
give, whatever the order in which things happened. Tests compare the two after every step of made-up histories.

```sql
-- "Are these one?", as the last change that matched the records left it.
CREATE TABLE suggestion (
    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
    kind TEXT NOT NULL CHECK (kind IN (
        -- Records that could be one event.
        'ONE_EVENT', 'ONE_EVENT_WITH_FEE', 'TWO_CURRENCIES', 'EXCHANGE_HALVES', 'LINES_ADD_UP',
        -- Two accounts that could be one.
        'KEEP_MATCHING', 'NEARLY_SAME_NAME'
    ))
);

-- The records it is about, or that made the app ask.
CREATE TABLE suggestion_record (
    suggestion_id INTEGER NOT NULL REFERENCES suggestion(id) ON DELETE CASCADE,
    position INTEGER NOT NULL CHECK (position >= 0),
    record_id INTEGER NOT NULL REFERENCES transaction_record(id) ON DELETE CASCADE,
    PRIMARY KEY (suggestion_id, position),
    UNIQUE (suggestion_id, record_id)
) WITHOUT ROWID;

CREATE INDEX idx_suggestion_record_record ON suggestion_record(record_id);

-- For a fee, the amount that one side has and the other hasn't.
CREATE TABLE suggestion_difference (
    suggestion_id INTEGER PRIMARY KEY NOT NULL REFERENCES suggestion(id) ON DELETE CASCADE,
    amount TEXT NOT NULL CHECK (length(amount) > 0 AND amount NOT GLOB '*[^0-9.]*')
);

-- The two accounts that could be one. The lower id comes first.
CREATE TABLE suggestion_accounts (
    suggestion_id INTEGER PRIMARY KEY NOT NULL REFERENCES suggestion(id) ON DELETE CASCADE,
    account_id INTEGER NOT NULL REFERENCES account(id) ON DELETE CASCADE,
    other_account_id INTEGER NOT NULL REFERENCES account(id) ON DELETE CASCADE,
    CHECK (account_id < other_account_id)
);

CREATE INDEX idx_suggestion_accounts_account ON suggestion_accounts(account_id);
CREATE INDEX idx_suggestion_accounts_other ON suggestion_accounts(other_account_id);

-- Has a row from when a location changed, and business days with it, until the records are matched again.
CREATE TABLE suggestions_outdated (
    id INTEGER PRIMARY KEY NOT NULL CHECK (id = 1)
);
```

- **A question that is still open keeps its id** when other things change.
- **They have no history.** The answers have one.
- **A changed location outdates them,** as it is saved without matching. Until the next change they are worked out each time
  they are asked for, which is slower and just as right.
- **They travel with the copy in the cloud,** so another device has nothing to work out.

## Tried on real records

A simple form of these steps was run on the records of a real database: about 70,000 of them, from some 30 kinds of source. It
was given none of the settings that those sources have today.

| Step | Share of matches |
|---|---|
| 1. Shared identifier | 6% |
| 2. The same line twice | 79% |
| 3. Each names the other | 3% |
| 4. One names the other | 8% |
| 6. Amount and time alone, nearest | 4% |

- **The result was the same in every order tried.** Before ties had a fixed order, it wasn't.
- **Step 6 is where the doubt is.** Of its matches, 28% were not ones the app makes today. When only one account was allowed
  to fit, that fell to 18%. This is why it asks.
- **It found 87% of the matches the app makes today.** Most of the rest were payments through another account, as the old
  records don't show that account's own lines. The next largest group named one account in two ways, which is why accounts are
  recognised first.

The full rules, with step 5 and the reasons to refuse, were then run on 10,000 made-up histories, where the right answer is
known: a few accounts with overlapping files, equal amounts close together, and sources that often don't name the other side.

- Every account's balance was right in all of them, and the order made no difference.
- The same was true when some sources [set their own window](#settings), from one to five days.
- None ended with fewer events than it really had, which is what happens when two payments are joined.
- In 3%, a payment was left in two parts for a person to join.

Three of the rules above came from what earlier versions got wrong: that a match uses up both sides, that a leg is about one
account, and that as many as possible are paired. Both programs were throwaway ones. The real engine needs the same two tests.

### Trial of the newer evidence

Five real Revolut exports contained 76 distinct completed exchange halves after identical overlapping rows were collapsed.
A replay requiring separate files, opposite signs, different assets, at most five seconds, and a unique partner in both
directions yielded 36 pairs and four unpaired halves. There were no ambiguous candidates. The result was the same with
either start time or completion time. All pairs agreed on the exchange wording. This sample supports using time and
uniqueness first, with wording held as independent evidence. It has no case where wording distinguishes candidates.

The same ledger had 1,899 trades with multiple observations, including 1,217 with at least three observations. These groups
find candidate evidence for the fills trial, but the number of observations also includes overlapping sources describing
the same fill. The existing ledger’s merges provide a baseline, with independent file or order evidence needed to confirm an outcome.

The follow-up on five original Revolut exports reproduced all 36 pairs and four unpaired halves. Saved Crypto.com
Exchange trade and order responses supplied independent expected totals for 16 multi-fill orders. Grouping by order ID
and deduplicating fill IDs reproduced all 16 cumulative base and quote amounts exactly. Three orders contained more
than four fills, supporting the separate limit for fills with a shared order identifier.

Across original Crypto.com and Koinly exports, 51 transaction hashes were shared. In ten unambiguous same-asset
comparisons with a quantity difference and a single candidate quantity on each side, the difference equalled a fee
that Koinly stated separately. The Crypto.com export had no separate fee column. Keep the shared identifier and inferred
amount, with the independently stated fee when available. A hash alone does not identify which legs agree when it
describes several movements.

The original exports and saved records have not yielded a labelled cross-currency card payment pair or a known
amount/date correction to check against the newest rule. Those two checks remain open.

## Alternatives rejected

**A score for each pair**, adding up the amount, time, name and wording. It is flexible. But nobody can say why two records
scored 0.83, and changing one weight moves matches everywhere. With steps, the answer to "why?" is one sentence.

**Let each source choose its matching rules**, such as which steps apply. It solves today's case. But a match is between two
sources, and their choices can contradict each other. [Settings](#settings) avoid this: each is one value, with a rule for
combining two.

**Match nothing without an identifier.** It would never be wrong. But banks rarely share identifiers with each other, so
nearly every transfer would be left to a person.
