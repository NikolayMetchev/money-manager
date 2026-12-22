# Database: differences from `main`

Status: **for review**. The design is [here](../../design/database/README.md).

| Page | Covers |
|---|---|
| [Transactions, legs and sub-legs](transactions.md) | What replaces `transfer`, `trade` and most relationships |
| [Sources, records and history](records.md) | What replaces staged files, observations, provenance, overrides and audit tables |
| [Accounts and people](accounts.md) | What replaces mappings, aliases, merges and the audit of accounts |
| [Assets](assets.md) | What replaces currencies, coins, their aliases and the asset list |
| [Attributes](attributes.md) | What replaces attributes, and the facts that were kept as one |
| [Strategies](../import-engine/strategies.md) | What replaces the three kinds of strategy and their audit |
| [Reconciliation](reconciliation.md) | What replaces manual entries, hidden reconciliation accounts, card last-4 and reported balances |

In short: `main` keeps a transaction as two ends, then links and excludes transactions until the balances come out right. v2
keeps a transaction as any number of legs. `main` also stores its conclusions alongside their own history and origin, where
v2 stores only what it was given, what people decided, and what changed.

## What must not change

For every built-in strategy, importing the same files into `main` and v2 must give **the same balance for every account
and asset**, except:

- `Payroll: …` accounts and conversion intermediaries, which no longer exist and net to zero where everything matched.
- Accounts `main` made from the wording of a statement that didn't name the other side. What they held is on Unidentified.
- Accounts that only held money in transit between a trade and a transfer. Their final balance is the same, but not the
  steps on the way.
- Accounts touched by a payslip that was misread, which v2 refuses until it is corrected.
- A payment reported by overlapping statements that the old database counted twice. v2 matches the reports and counts the
  payment once, including when one export uses different spacing in the description.
- The accounts `main`'s PayPal API kept for each currency (`PayPal GBP`, and its fee account `PayPal GBP Fees`), which are
  the one [PayPal account](../import-engine/strategies.md#paypal-settled) and its fee account in v2, and the fees PayPal's
  activity download states, which `main` left out of the PayPal account, and `PayPal Bank Transfers`, the placeholder a withdrawal
  that no bank record met was booked against, which waits on Unidentified in v2.
- Curve's placeholders for the cards it names (`Curve card 7721`), whose money waits on Unidentified in v2 until the
  card's statement or a person names the card, and Curve Cash, a balance of [`CPT` rather than
  `CURVECASH`](../import-engine/strategies.md#curve-settled).
- The placeholders `main` booked a Celsius transfer in or withdrawal against (`Celsius Deposits`, `Celsius Withdrawals`),
  which [wait on Unidentified](../import-engine/strategies.md#celsius-settled) in v2.
- The placeholders `main` booked a Freetrade top-up or withdrawal against (`Freetrade Top Ups`, `Freetrade Withdrawals`)
  when no bank record met it, which [wait on Unidentified](../import-engine/strategies.md#freetrade-settled) in v2.
- The placeholders `main` booked a Crypto.com top-up, deposit or withdrawal against when nothing met it, which
  [wait on Unidentified](../import-engine/strategies.md#cryptocom-settled) in v2.
- The destination of a withdrawal whose included fee a person entered by hand, which is
  [corrected](transactions.md#manual-entries-settled).

The number of transactions will differ. Comparing balances gives a test that can be written before the new importer is.

The *steps* to a balance can differ where an account's own statement dates a payment differently from the other account's. On
`main` both use one date.

### All sources together

With every file and download in one database, balances also differ for these reasons:

- **A person had merged or mapped accounts on `main`.** A new database hasn't been told that two names are one account, such
  as a bank's name and its savings account, or one shop under two names. v2 keeps them apart until a person merges them. The
  same goes for a payee whose name two accounts with different details have: a record that gives only the name waits on
  Unidentified.
- **More than one account fits.** A bank pays a wallet whose statement names nobody, and another account received the same
  amount in the same days. `main` took the nearest. v2 [asks](../../design/import-engine/matching.md#suggestions), and until
  then the payment and the receipt are two events: the bank's statement and the wallet's are right, and the account that
  the bank named holds the difference.
- **`main` counted a payment twice,** when overlapping statements or a card's two exports list it under other words or on
  another day, or booked it to an account other than the one its text names.
- **A foreign purchase on a card** is one event in v2. `main` kept an exchange, a fee and a purchase, in the other
  currency, on the card.
- **Payslips.** v2 books the deductions of some that `main` left out or misread, and leaves out those it can't read.

## Existing databases

**Nothing is converted.** A person starts a new database and adds their files again. What that means:

| In the old database | In the new one |
|---|---|
| What files say | The same, once the files are added again |
| What APIs said | Downloaded again, as far back as the provider still goes. **Some only go back a few months** |
| Payments, names, owners, merges and corrections that a person typed | Typed again |
| Categories of accounts | Not used: a category [belongs to a payment](../../design/database/categories.md) |
| Strategies | Installed again, in their new form |

The old database isn't touched. The version of the app that made it can still open it, to look things up or to export.

Before anybody switches, the [balances have to be the same](#what-must-not-change), for all accounts whose sources are still
there.
