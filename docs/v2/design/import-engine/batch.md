# Import batch

Status: **for review**. Part of the [import engine design](README.md).

An `ImportBatch` is everything one source says, in a form that no longer depends on what kind of source it was.

| Source | One batch is |
|---|---|
| CSV, Excel, QIF, OFX, PDF | One file |
| API | One download |
| A person | One thing they entered |

A strategy gives a list, because one run can cover many files.

## The model

```mermaid
classDiagram
    direction LR
    ImportBatch "1" --> "*" ImportRecord
    ImportRecord "1" --> "1..*" ImportLine
    ImportLine --> AccountRecord
    ImportLine --> AssetRecord
    EntityRecord <|-- AccountRecord
    EntityRecord <|-- AssetRecord
    EntityRecord <|-- PersonRecord
    ImportBatch "1" --> "*" EntityRecord : lists
    ImportLine "1" --> "*" ImportSubLine
    ImportBatch "1" --> "*" OrderRecord
    ImportLine --> Place
    OrderRecord --> Place
    EntityRecord --> Fact
    Fact --> Place
```

```kotlin
/** Everything one source says. The engine makes the source's records match it exactly. */
class ImportBatch(
    val source: SourceKey,
    /** The program that this is a comparison source of, such as "Koinly". Null for our own sources. */
    val comparison: String? = null,
    val producedAt: Instant,
    /** Which strategy read it, whose files that strategy reads, and the account a person chose if the file doesn't say. */
    val reading: Reading,
    /** Absent means the strategy leaves the choice to the other source or the engine. */
    val matchingWindow: MatchingWindow? = null,
    val records: List<ImportRecord>,
    /** What an exchange was told to buy or sell. They move nothing. */
    val orders: List<OrderRecord> = emptyList(),
    /** Accounts, people and assets by themselves, as when an API lists them. */
    val entities: List<EntityRecord> = emptyList(),
    /** The rows or items that could not be read, and why. */
    val unread: List<Unread>,
)

data class MatchingWindow(val businessDays: Int)

/** One event, as the source reports it. */
class ImportRecord(
    /** Exact, or a date with no time of day. */
    val time: EventTime,
    val description: String,
    /** Ids the source gives this event and no other, such as "Wise transaction id" 1234. */
    val identifiers: Set<TransactionIdentifier>,
    /** Happened, or did not, with the reason (a declined payment). */
    val outcome: Outcome,
    /** Details for a person to read, by name. The engine only stores them. */
    val attributes: Map<String, String> = emptyMap(),
    /** In the order the money moved. */
    val lines: List<ImportLine>,
    /** What the source says is missing, for a person to supply. */
    val gaps: List<Gap> = emptyList(),
    /** The order that this trade filled, or part of it. At most one. */
    val fillOf: OrderNumber? = null,
    /** An identifier of the purchase that this refunds. */
    val refundOf: Set<TransactionIdentifier> = emptySet(),
    /** The balances among its lines are all that the account holds, and anything else is zero. */
    val allBalances: Boolean = false,
    /** The days that the record pays for, as a payslip states them. */
    val payPeriod: PayPeriod? = null,
)

/** One amount. */
class ImportLine(
    val standing: Standing,
    val account: LineAccount,
    val asset: AssetRecord,
    val amount: BigDecimal,
    /** Every file row that produced this line, even when the rule supplies the amount. */
    val rows: Set<SourceRow>,
    /** The cells or JSON fields used for this amount, including its sign. */
    val places: List<Place>,
    val subLines: List<ImportSubLine>,
    /** What a movement counts towards, if totals are stated for it. */
    val figure: Figure = Figure.None,
    /** One side of a trade. What a record exchanges doesn't have to add up to zero. Everything else does. */
    val exchanged: Boolean = false,
)

sealed interface Standing {
    /** About the account this source speaks for. */
    data object Own : Standing

    /** What it says about another account. */
    data object Claimed : Standing

    /** The account's balance, not a movement. */
    class StatedBalance(val at: Instant) : Standing

    /** What the account is worth, not a movement, and not what it holds. */
    class StatedWorth(val at: Instant) : Standing

    /** A total over a period, not a movement. */
    class StatedTotal(val figure: Figure.Of, val period: Period) : Standing
}

sealed interface Figure {
    data object None : Figure

    /** The income tax of one employment. */
    class Of(val subject: String, val name: String) : Figure
}

data class TransactionIdentifier(val type: String, val value: String)

/** "Binance order number" and its value. */
data class OrderNumber(val type: String, val value: String)

/** What the source says it leaves out: "Withdrawal fee". With a PART gap, a record may give its one own line alone. */
data class Gap(val name: String, val kind: GapKind)

/** Whether the answer is part of the record's own event, or an event of its own. */
enum class GapKind { PART, EVENT }

/** One order, as the source reports it. */
class OrderRecord(
    val number: OrderNumber,
    val account: AccountRecord,
    val placedAt: Instant,
    val side: OrderSide,
    val asset: AssetRecord,
    /** What it is paid in. */
    val against: AssetRecord,
    val state: OrderState,
    /** Of the asset, or of what it is paid in. At most one. */
    val quantity: OrderQuantity? = null,
    /** The worst price that is accepted. None if any is. */
    val limit: BigDecimal? = null,
    val attributes: Map<String, String> = emptyMap(),
    val places: List<Place>,
)

sealed interface EntityIdentifier

/** The engine puts each into one form. */
sealed interface AccountIdentifier : EntityIdentifier {
    class BankAccount(val country: String, val bankCode: String, val number: String) : AccountIdentifier

    class Iban(val value: String) : AccountIdentifier

    class CardLastFour(val digits: String) : AccountIdentifier

    /** A provider's own account id, a wallet address. */
    class Other(val type: String, val value: String, val shareable: Boolean = false) : AccountIdentifier
}

sealed interface LineAccount {
    /** What the source says about the line's account. */
    class Reported(val record: AccountRecord) : LineAccount

    /** The line is a fee that was charged to the account of another line, given by its place in the record. */
    class FeeOf(val line: Int) : LineAccount
}

/** What the source says about one account, person or asset. */
sealed interface EntityRecord {
    val names: List<Fact<String>>
    val identifiers: List<Fact<EntityIdentifier>>
}

/** Empty if the source says nothing about the account. */
class AccountRecord(
    override val names: List<Fact<String>>,
    override val identifiers: List<Fact<AccountIdentifier>>,
    /** The people the source says own it: the holder of a statement, or the friend who was paid. */
    val owners: List<Fact<PersonRecord>> = emptyList(),
    /** How others write that money goes through it to somebody else: 'PAYPAL \*(.+)'. */
    val through: List<Fact<String>> = emptyList(),
) : EntityRecord

class PersonRecord(
    override val names: List<Fact<String>>,
    override val identifiers: List<Fact<PersonIdentifier>> = emptyList(),
) : EntityRecord

/** Never empty: an amount is always of something. */
class AssetRecord(
    override val names: List<Fact<String>> = emptyList(),
    override val identifiers: List<Fact<AssetIdentifier>> = emptyList(),
    /** At most one of each. */
    val kind: Fact<AssetKind>? = null,
    val decimals: Fact<Int>? = null,
) : EntityRecord

enum class AssetKind { CURRENCY, CRYPTO, SECURITY, PROPERTY }


/** One thing a source says, and exactly where: cells, or JSON paths such as "$.transactions[3].counterparty.name". */
class Fact<out T>(
    val value: T,
    /** Several if it was put together, such as from a sort code and a number. None if it is not in the content. */
    val places: List<Place>,
)

data class SourceRow(val sheet: Int, val row: Int)

sealed interface Place {
    data class Cell(val sheet: Int, val row: Int, val column: Int) : Place

    data class JsonPath(val response: Int, val path: String) : Place
}

/** "Monzo user id" and its value. */
class PersonIdentifier(val type: String, val value: String) : EntityIdentifier

sealed interface AssetIdentifier : EntityIdentifier {
    /** The source says that it is a currency. */
    class CurrencyCode(val code: String) : AssetIdentifier

    /** The source says that it is a ticker. Other assets can have the same one. */
    class Ticker(val value: String) : AssetIdentifier

    /** "Kraken asset code". The source doesn't say what sort of code it is. Shareable if the provider gives an id as well. */
    class ProviderCode(val type: String, val code: String, val shareable: Boolean = false) : AssetIdentifier

    /** An ISIN, a contract address, a provider's id. */
    class Other(val type: String, val value: String) : AssetIdentifier
}
```

**One place type for lines, order records and entity facts.** A file place names a non-empty cell, including for a
[PDF or SQLite query](../database/content.md#cells). A response place names a JSON path. Both are relative to the
source, so a strategy needs no database ids. Keep every input used to compute an amount, even when several cells
contribute. A literal supplied by a rule adds no place, but the line still names its originating file rows.
The [links](../database/content.md#from-content-to-legs)
let Why show the inputs without running today's strategy on yesterday's file.

**At most one means an optional value.** A trade can't name two orders and a batch can't set two matching windows.
The database still stores an optional fact as [a separate row](../database/README.md#principles).

An import record corresponds to a [stored record](../database/records.md#the-model). Strategies can repeat an account and an
asset record on every line. The engine stores those that say the same [once](../database/entities.md#records), with the first
places.

### An example

A bank's CSV has the row `05/01/2026, CARD PAYMENT, 20-00-00 12345678, -640.00`:

| | Standing | Account | Amount |
|---|---|---|---|
| Line 1 | Own | Sort code 10-00-00, account 87654321 *(from the top of the file)* | −640.00 GBP |
| Line 2 | Claimed | Sort code 20-00-00, account 12345678 | +640.00 GBP |

The file never mentions pounds. The strategy supplies that, as a currency code without a place. It doesn't know that the
second account is a credit card, or that its statement is already in the database. It says what the file says.

## What a batch never contains

| Not in a batch | Why |
|---|---|
| Ids from the database | A strategy never sees the database |
| "Create this account" | The engine decides whether an account is new |
| How to match | The engine's rules are the same for every source. Only a [setting](matching.md#settings) can adjust them |
| Links to other sources' records | Found by matching |
| An "other account" the source didn't give | A claim can have an empty account record. Nothing is made up to fill it. |
| Changes to accounts, settings or strategies | Those are [edits](README.md#ways-in) |

## What a strategy must get right

The engine trusts these. Each can be checked for a strategy alone, with its own sample files.

- **Every own line says which account it is about.** If the file doesn't say, a person is asked before a batch is made.
- **An identifier belongs to one event.** A bank's transaction id does. A payment reference that a person reuses every month
  doesn't, and goes in the description. A blockchain transaction can pay many people, so its hash is only an identifier
  together with the address it paid.
- **Rows that are one event share an identifier or are one record.** The rows of a trade are joined into one record, or have
  one trade id.
- **The number of an order isn't an identifier of a trade.** Several trades can fill one order. It goes in `fillOf`.
- **A payment in another currency has both amounts,** if the source gives them: what left the account, and what the shop
  [received](matching.md#a-payment-in-two-currencies).
- **What the source leaves out is a gap, not a guess.** A withdrawal "with the fee included" has no line for the fee, and no
  claim that the whole amount arrived. It has a [gap](../database/reconciliation.md#gaps) named "Withdrawal fee".
- **Balances and totals are stated, not moved.** A P60's figures are [stated
  totals](../database/reconciliation.md#stated-figures).
- **Attributes are named for people, without the source's name.** It is ["Bank's
  category"](../database/attributes.md#names), not "Wise category". Anything the engine should act on is not an attribute.
- **A code is passed on as whose code it is.** Only a source that says so gives a currency code or a ticker. Anything else is
  the provider's own: `XBT` in a Kraken file is a [Kraken asset code](../database/assets.md#identifiers). If it gives an id
  too, both are passed on.
- **Every name, code and other fact says where it was read.** Only the strategy knows which columns or paths it used. One
  that the strategy supplies itself has no place.
- **A wording that isn't a name isn't passed as one.** "FASTER PAYMENT RECEIVED" names nobody.
- **The holder's own name isn't the name of an account.** "Transfer from Jo Bloggs", on Jo's own statement, says the money
  came from another account of Jo's, but not which. The engine [treats it so](accounts.md#people), as it knows who owns what.
- **Lines follow the money.** For Curve's own record of a payment: card, Curve in, Curve out, shop. The engine uses the order
  to see [whom to believe](../database/records.md#which-claims-count).
- **Both sides of a trade say that they are exchanged.** Otherwise a trade with a fee left out would look like any other. A
  sweep of small balances into one coin is one trade, with a line for each coin.
- **A name that mentions two accounts is passed on whole.** `PAYPAL *UBER` is what the card's statement says. The engine
  [takes it apart](accounts.md#accounts-that-money-passes-through).

## Importing the same file again

**A batch always replaces everything its source said before.** There is no separate re-import. Whether a source is new, its
strategy was corrected, or someone pressed the button twice, the engine does the same:

```mermaid
flowchart LR
    Old["<b>Stored records</b><br/>of this source"] --> P{"Pair them up"}
    New["<b>The batch</b>"] --> P
    P -- "in both, equal" --> S["Nothing to do"]
    P -- "in both, different" --> C["Update the record,<br/>which keeps its id"]
    P -- "only in the batch" --> A["Add a record"]
    P -- "only stored" --> D["Remove the record"]
```

Then everything those records were evidence for is matched and built again. So a transaction that only this file supported
goes when its record goes. One that another file also supports stays, with what the other file says.

**Coordinates belong to the content, independently of the strategy run.** Reapplying a strategy to the same
sheet layout or stored API response keeps its coordinates. Fixing a CSV description therefore preserves a
correction to an unchanged amount cell. A changed row layout invalidates the coordinates. For a PDF, also
require the same [`pdf_reading`](../database/content.md#pdf-text). New OCR can move a payment into a different row.

**Records are paired in this order**, and each pairs once:

1. **Place.** Compare the originating rows or JSON items of the own lines where coordinates remain valid.
   Ignore column or field changes at this step. An empty set of coordinates proves nothing.
2. **Identifier** for the records left over, including when a PDF was read again and its lines moved.
3. **Date, account and amount**, in the order they appear. Leave tied records with decisions unpaired.

Only take unique pairs in steps 1 and 2. At each step skip pairs with disjoint identifiers of the same kind.
For a decision about a line, also pair the line within the record. Require the same standing and unique
supporting places with valid coordinates, never the line's position alone.
Inserting a fee before a payment mustn't move an amount correction to the fee. If the target is ambiguous,
[keep the decision for review](../database/history.md#when-a-reading-loses-a-target).

A record with no own line, such as a payslip, uses the places of all its lines.

A record keeps its id so that [decisions](../database/history.md#decisions) about it still apply. If a decision's record is
gone, the decision is kept and reported.

| Case | What happens |
|---|---|
| The same batch again | Nothing is written |
| A corrected strategy | The records that read differently are updated |
| A batch with no records | The source says nothing now. All its records go, and it is still in use. |
| Account and person records | Replaced by the batch's. Nothing else points at them |
| A row that can't be read any more | Its record goes, and the report says so |
| Removing the file | Its last reading and records stay, [out of use](../database/history.md#removing-and-erasing), so restoring needs no parser |

Because a faulty strategy could empty a good file, `preview` shows what would go before anything does.

## Which source is it?

| Source | It is the same one if |
|---|---|
| File | Its bytes are the same (the checksum), whatever it is called and wherever it was found |
| API download | It is the same download. Reading it again uses the responses already stored. |
| A person's entry | It is the same entry, being edited |

**A newer version of a file is a different source.** A statement downloaded again in March holds January's rows too. Both can
be kept, as their rows [match](matching.md). An [import folder](../database/folders.md#when-a-file-is-replaced) can
replace one with the other in a single change.

**A download speaks only for itself.** If a new download doesn't mention an old payment, that means nothing, as it may have
asked only for recent ones. If it does mention it with a different amount, the payment's identifier links the two and [the
newest wins](../database/records.md#when-records-disagree).

## Alternatives rejected

**Batches that only add.** Rows could never go away, so correcting a strategy would leave behind what it got wrong.

**A batch for each account or each event.** Then "everything this file says" is not in one place, and the engine can't tell a
row that disappeared from one that is still to come.

**The strategy gives the differences.** It would have to read the database to know them, and every strategy would do it in its
own way.
