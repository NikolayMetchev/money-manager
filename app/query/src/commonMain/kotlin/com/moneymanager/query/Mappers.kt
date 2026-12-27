package com.moneymanager.query

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.sql.Category
import com.moneymanager.database.sql.ChangeEntities
import com.moneymanager.database.sql.ComparisonAccountsOfAccount
import com.moneymanager.database.sql.ConnectionProblems
import com.moneymanager.database.sql.CoverageStatements
import com.moneymanager.database.sql.EntityAttributes
import com.moneymanager.database.sql.EveryIdentifier
import com.moneymanager.database.sql.EveryPerson
import com.moneymanager.database.sql.FactSources
import com.moneymanager.database.sql.InstitutionNamesOfAccount
import com.moneymanager.database.sql.ItemEntities
import com.moneymanager.database.sql.LinesOfTransaction
import com.moneymanager.database.sql.MergesIntoAccount
import com.moneymanager.database.sql.OrderAttributes
import com.moneymanager.database.sql.PatternsOfAccount
import com.moneymanager.database.sql.RecordIdentifiers
import com.moneymanager.database.sql.RowEntities
import com.moneymanager.database.sql.SetAsideOfAccount
import com.moneymanager.database.sql.SourceHistory
import com.moneymanager.database.sql.SourcePlaces
import com.moneymanager.database.sql.TransactionAttributes
import com.moneymanager.database.sql.TransactionChanges
import com.moneymanager.database.sql.WaitingAccountFiles
import com.moneymanager.database.sql.WaitingFolderFiles
import kotlinx.datetime.LocalDate
import tech.mappie.api.ObjectMappie

// The rows that only need copying or converting. Columns are named after the fields, so most say nothing more.
// A mapper with a conversion function has to write out map(): on Wasm, the one Mappie 2.5.0 generates for it is invalid.

internal object AboutPatternMapper : ObjectMappie<PatternsOfAccount, AboutPattern>()

internal object AboutInstitutionNameMapper : ObjectMappie<InstitutionNamesOfAccount, AboutInstitutionName>()

internal object AboutMergeMapper : ObjectMappie<MergesIntoAccount, AboutMerge>()

internal object AboutComparisonMapper : ObjectMappie<ComparisonAccountsOfAccount, AboutComparison>()

internal object GiverMapper : ObjectMappie<FactSources, Giver>()

internal object EntityAttributeMapper : ObjectMappie<EntityAttributes, Identifier>()

internal object TransactionAttributeMapper : ObjectMappie<TransactionAttributes, Identifier>()

internal object OrderAttributeMapper : ObjectMappie<OrderAttributes, Identifier>()

internal object EveryIdentifierMapper : ObjectMappie<EveryIdentifier, Identifier>()

internal object PersonNameMapper : ObjectMappie<EveryPerson, PersonName>()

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
