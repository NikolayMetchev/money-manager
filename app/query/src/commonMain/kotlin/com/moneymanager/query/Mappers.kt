package com.moneymanager.query

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.sql.read.entities.EntityAttributes
import com.moneymanager.database.sql.read.entities.TransactionAttributes
import com.moneymanager.database.sql.read.ledger.ChangeEntities
import com.moneymanager.database.sql.read.ledger.ComparisonAccountsOfAccount
import com.moneymanager.database.sql.read.ledger.CoverageStatements
import com.moneymanager.database.sql.read.ledger.EveryIdentifier
import com.moneymanager.database.sql.read.ledger.EveryPerson
import com.moneymanager.database.sql.read.ledger.FactSources
import com.moneymanager.database.sql.read.ledger.InstitutionNamesOfAccount
import com.moneymanager.database.sql.read.ledger.ItemEntities
import com.moneymanager.database.sql.read.ledger.LinesOfTransaction
import com.moneymanager.database.sql.read.ledger.MergesIntoAccount
import com.moneymanager.database.sql.read.ledger.PatternsOfAccount
import com.moneymanager.database.sql.read.ledger.RecordIdentifiers
import com.moneymanager.database.sql.read.ledger.RowEntities
import com.moneymanager.database.sql.read.ledger.SetAsideOfAccount
import com.moneymanager.database.sql.read.ledger.SourceHistory
import com.moneymanager.database.sql.read.ledger.SourcePlaces
import com.moneymanager.database.sql.read.ledger.TransactionChanges
import com.moneymanager.database.sql.read.ledger.WaitingFolderFiles
import com.moneymanager.database.sql.read.sources.ConnectionProblems
import com.moneymanager.database.sql.read.sources.OrderAttributes
import com.moneymanager.database.sql.read.sources.WaitingAccountFiles
import com.moneymanager.database.sql.schema.entities.Category
import com.moneymanager.domain.model.accounts.Identifier
import com.moneymanager.domain.model.accounts.PersonName
import kotlinx.datetime.LocalDate
import tech.mappie.api.ObjectMappie

// The rows that only need copying or converting. Columns are named after the fields, so most say nothing more.
// A mapper with a conversion function has to write out map(): on Wasm, the one Mappie 2.5.0 generates for it is invalid.

internal object AboutPatternMapper : ObjectMappie<PatternsOfAccount, AboutPattern>()

internal object AboutInstitutionNameMapper : ObjectMappie<InstitutionNamesOfAccount, AboutInstitutionName>()

internal object AboutMergeMapper : ObjectMappie<MergesIntoAccount, AboutMerge>()

internal object AboutComparisonMapper : ObjectMappie<ComparisonAccountsOfAccount, AboutComparison>()

internal object GiverMapper : ObjectMappie<FactSources, Giver>()

// Written out: in Kotlin/Wasm, Mappie cannot map between two types of other modules.
internal object EntityAttributeMapper {
    fun map(from: EntityAttributes): Identifier = Identifier(from.type, from.value_)
}

internal object TransactionAttributeMapper {
    fun map(from: TransactionAttributes): Identifier = Identifier(from.type, from.value_)
}

internal object OrderAttributeMapper {
    fun map(from: OrderAttributes): Identifier = Identifier(from.type, from.value_)
}

internal object EveryIdentifierMapper {
    fun map(from: EveryIdentifier): Identifier = Identifier(from.type, from.value_)
}

internal object PersonNameMapper {
    fun map(from: EveryPerson): PersonName = PersonName(from.id, from.name)
}

internal object CategoryNameMapper : ObjectMappie<Category, CategoryName>()

internal object TransactionChangeMapper : ObjectMappie<TransactionChanges, TransactionChange>()

internal object EntityChangeMapper : ObjectMappie<ChangeEntities, EntityChange>() {
    override fun map(from: ChangeEntities): EntityChange =
        mapping {
            EntityChange::added fromProperty ChangeEntities::action transform { it == "ADDED" }
        }
}

internal object SupportingLineMapper : ObjectMappie<LinesOfTransaction, SupportingLine>() {
    override fun map(from: LinesOfTransaction): SupportingLine =
        mapping {
            SupportingLine::own fromProperty LinesOfTransaction::standing transform { it == "OWN" }
        }
}

internal object SourceEventMapper : ObjectMappie<SourceHistory, SourceEvent>()

internal object SourcePlacingMapper : ObjectMappie<SourcePlaces, SourcePlacing>()

internal object WaitingFolderFileMapper : ObjectMappie<WaitingFolderFiles, WaitingFolderFile>()

internal object RowEntityMapper : ObjectMappie<RowEntities, FateEntity>()

internal object ItemEntityMapper : ObjectMappie<ItemEntities, FateEntity>()

// These three write map() only because a generated one with a conversion function is invalid Wasm: remove the three
// overrides once a Mappie release has Mr-Mappie/mappie#472.
internal object StatementDaysMapper : ObjectMappie<CoverageStatements, StatementDays>() {
    override fun map(from: CoverageStatements): StatementDays = mapping()

    fun day(text: String): LocalDate = LocalDate.parse(text)
}

internal object UncountedRecordMapper : ObjectMappie<SetAsideOfAccount, UncountedRecord>() {
    override fun map(from: SetAsideOfAccount): UncountedRecord = mapping()

    fun amount(text: String): BigDecimal = BigDecimal(text)
}

internal object ProviderCodeRefMapper : ObjectMappie<RecordIdentifiers, ProviderCodeRef>() {
    override fun map(from: RecordIdentifiers): ProviderCodeRef = mapping()

    fun shareable(flag: Long): Boolean = flag == 1L
}

internal object ConnectionFailedMapper : ObjectMappie<ConnectionProblems, QuestionSubject.ConnectionFailed>()

internal object FileAccountMapper : ObjectMappie<WaitingAccountFiles, QuestionSubject.FileAccount>()
