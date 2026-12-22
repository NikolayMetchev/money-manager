package com.moneymanager.ui.screens.csvstrategy.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.moneymanager.domain.model.Category
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.model.csvstrategy.AccountFromRulesMapping
import com.moneymanager.domain.model.csvstrategy.AmountMode
import com.moneymanager.domain.model.csvstrategy.AmountParsingMapping
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.CurrencyLookupMapping
import com.moneymanager.domain.model.csvstrategy.DateTimeParsingMapping
import com.moneymanager.domain.model.csvstrategy.DirectColumnMapping
import com.moneymanager.domain.model.csvstrategy.FILE_NAME_COLUMN
import com.moneymanager.domain.model.csvstrategy.FieldMapping
import com.moneymanager.domain.model.csvstrategy.HardCodedAccountMapping
import com.moneymanager.domain.model.csvstrategy.HardCodedCurrencyMapping
import com.moneymanager.domain.model.csvstrategy.HardCodedTimezoneMapping
import com.moneymanager.domain.model.csvstrategy.TimezoneLookupMapping
import com.moneymanager.domain.model.csvstrategy.TransferField
import com.moneymanager.domain.model.rules.AccountSide
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.model.rules.SettlementWindow
import com.moneymanager.domain.model.rules.StrategyRule
import com.moneymanager.domain.model.rules.isComplete
import com.moneymanager.ui.components.rules.isComplete
import kotlinx.datetime.TimeZoneContext

/**
 * Tabs of the CSV strategy editor screen.
 */
internal enum class EditorTab(
    val title: String,
) {
    GENERAL("General"),
    ACCOUNTS("Accounts"),
    AMOUNT_DATE("Amount & Date"),
    RULES("Rules"),
    ADVANCED("Advanced"),
}

/**
 * Holds the full mutable editing state of the CSV strategy editor across tab switches.
 *
 * Seeded straight from [strategy] when editing, or from defaults when creating; column references
 * that no longer exist in [availableColumnNames] are dropped as they are read, so stale ones never
 * survive a load and get persisted again on save. [availableColumnNames] also supplies the
 * create-mode identification-column default (all but [FILE_NAME_COLUMN], which no file has as a header). [buildStrategyFromEditorState] maps
 * the state back to a [CsvImportStrategy] on save.
 */
internal class CsvStrategyEditorState(
    strategy: CsvImportStrategy?,
    availableColumnNames: Set<String>,
    // A new strategy over a PDF import starts as a PDF strategy, with no line rules yet.
    pdf: Boolean = false,
) {
    var selectedTab by mutableStateOf(EditorTab.GENERAL)
    var isSaving by mutableStateOf(false)
    var errorMessage by mutableStateOf<String?>(null)

    private val config = strategy?.config

    var name by mutableStateOf(strategy?.name.orEmpty())
    var identificationColumns by
        mutableStateOf(
            (config?.identificationColumns?.filter { it in availableColumnNames }?.toSet() ?: availableColumnNames) -
                FILE_NAME_COLUMN,
        )

    // Kept whole, including columns the sample file lacks (a later export's columns, saved against an older file).
    var optionalColumns by mutableStateOf(config?.optionalColumns.orEmpty())

    private val timestampMapping = config?.fieldMappings?.get(TransferField.TIMESTAMP) as? DateTimeParsingMapping
    var dateColumnName by mutableStateOf(timestampMapping?.dateColumnName.takeIfPresentIn(availableColumnNames))
    var dateFormat by mutableStateOf(timestampMapping?.dateFormat ?: "dd/MM/yyyy")
    var timeColumnName by mutableStateOf(timestampMapping?.timeColumnName.takeIfPresentIn(availableColumnNames))
    var timeFormat by mutableStateOf(timestampMapping?.timeFormat ?: "HH:mm:ss")

    // The time stamped onto date-only rows. No widget yet, so it is carried verbatim: rebuilding it
    // from the model default would shift every timestamp of a source that chose another midpoint.
    var defaultTime by mutableStateOf(timestampMapping?.defaultTime ?: DateTimeParsingMapping.DEFAULT_TIME)

    // Where a date with no year takes its year from (a statement date). No widget yet either, so it is carried verbatim.
    val yearFrom = timestampMapping?.yearFrom

    // Keep the combined format only while its date column still exists.
    var dateTimeFormat by mutableStateOf(timestampMapping?.dateTimeFormat?.takeIf { dateColumnName != null }.orEmpty())

    /**
     * When true, a single column holds both the date and time ([dateTimeFormat] drives parsing);
     * when false, the date (and optional time) live in separate columns. Seeded from whether the
     * loaded strategy had a combined format.
     */
    var dateTimeInOneColumn by mutableStateOf(dateTimeFormat.isNotBlank())

    // Whether the user has hand-edited a format field. While false, the editor auto-fills the format
    // from the selected column's sample values (see AmountDateTab). Editing an existing strategy
    // starts "touched" so a saved format is never silently overwritten.
    var combinedFormatTouched by mutableStateOf(strategy != null)
    var dateFormatTouched by mutableStateOf(strategy != null)
    var timeFormatTouched by mutableStateOf(strategy != null)

    // The description's cleanup regex has no widget yet, so it is carried verbatim rather than
    // reconstructed — dropping it would silently import raw, untrimmed descriptions.
    private val descriptionMapping = config?.fieldMappings?.get(TransferField.DESCRIPTION) as? DirectColumnMapping
    var descriptionColumnName by mutableStateOf(descriptionMapping?.value?.primaryPath.takeIfPresentIn(availableColumnNames))
    var descriptionFallbackColumns by
        mutableStateOf(
            descriptionMapping
                ?.value
                ?.paths
                .orEmpty()
                .drop(1)
                // A column the strategy lists as optional stays, though the sample file may be an older export without it.
                .filter { it in availableColumnNames || it in config?.optionalColumns.orEmpty() },
        )
    var descriptionExtraction by mutableStateOf(descriptionMapping?.value?.extraction)

    private val amountMapping = config?.fieldMappings?.get(TransferField.AMOUNT) as? AmountParsingMapping
    var amountMode by mutableStateOf(amountMapping?.mode ?: AmountMode.SINGLE_COLUMN)
    var amountColumnName by mutableStateOf(amountMapping?.amountColumnName.takeIfPresentIn(availableColumnNames))
    var creditColumnName by mutableStateOf(amountMapping?.creditColumnName.takeIfPresentIn(availableColumnNames))
    var debitColumnName by mutableStateOf(amountMapping?.debitColumnName.takeIfPresentIn(availableColumnNames))

    private val sourceMapping = config?.fieldMappings?.get(TransferField.SOURCE_ACCOUNT)

    // The credited-leg mappings that turn a row into a trade (TO_AMOUNT/TO_CURRENCY) have no widget
    // either; carried through so saving an edited strategy keeps its trade detection.
    val tradeCreditMappings: Map<TransferField, FieldMapping> =
        config?.fieldMappings.orEmpty().filterKeys { it == TransferField.TO_AMOUNT || it == TransferField.TO_CURRENCY }
    private val sourceRulesMapping = sourceMapping as? AccountFromRulesMapping
    var sourceAccountMode by
        mutableStateOf(if (sourceRulesMapping != null) SourceAccountMode.RULES else SourceAccountMode.FIXED_ACCOUNT)
    var selectedAccountId by mutableStateOf((sourceMapping as? HardCodedAccountMapping)?.accountId)

    // The category given to accounts the mapping has to create. No widget yet, so it is carried
    // verbatim; rebuilding it as UNCATEGORIZED would quietly re-file every account a future import creates.
    var sourceDefaultCategoryId by mutableStateOf(sourceRulesMapping?.defaultCategoryId ?: Category.UNCATEGORIZED_ID)

    private val targetRulesMapping = config?.fieldMappings?.get(TransferField.TARGET_ACCOUNT) as? AccountFromRulesMapping

    /** See [sourceDefaultCategoryId]. */
    var targetDefaultCategoryId by mutableStateOf(targetRulesMapping?.defaultCategoryId ?: Category.UNCATEGORIZED_ID)

    private val currencyMapping = config?.fieldMappings?.get(TransferField.CURRENCY)
    var currencyMode by
        mutableStateOf(if (currencyMapping is CurrencyLookupMapping) CurrencyMode.FROM_COLUMN else CurrencyMode.HARDCODED)
    var selectedCurrencyId by mutableStateOf((currencyMapping as? HardCodedCurrencyMapping)?.currencyId)
    var currencyColumnName by mutableStateOf(
        (currencyMapping as? CurrencyLookupMapping)?.value?.primaryPath.takeIfPresentIn(availableColumnNames),
    )

    private val timezoneMapping = config?.fieldMappings?.get(TransferField.TIMEZONE)
    var timezoneMode by
        mutableStateOf(if (timezoneMapping is TimezoneLookupMapping) TimezoneMode.FROM_COLUMN else TimezoneMode.HARDCODED)
    var selectedTimezone by
        mutableStateOf((timezoneMapping as? HardCodedTimezoneMapping)?.timezoneId ?: TimeZoneContext.System.currentTimeZone().id)
    var timezoneColumnName by mutableStateOf((timezoneMapping as? TimezoneLookupMapping)?.columnName.takeIfPresentIn(availableColumnNames))
    var timezoneAliasesText by mutableStateOf(formatAliases((timezoneMapping as? TimezoneLookupMapping)?.aliases.orEmpty()))

    // Carried through verbatim, like the leg groups: a rule may test or read a column the uploaded sample
    // lacks, and dropping it would silently change what the strategy imports.
    var rules by mutableStateOf(config?.rules.orEmpty())

    var sqliteQuery by mutableStateOf(config?.sqliteQuery.orEmpty())
    var fileNamePattern by mutableStateOf(config?.fileNamePattern.orEmpty())

    // Set only on Excel strategies, which target a worksheet instead of a file. Carried verbatim:
    // clearing it would turn an .xlsx strategy into a plain-CSV one that no longer matches anything.
    var worksheetName by mutableStateOf(strategy?.worksheetName)

    // Funding reconciliation: match a CSV column value against an account attribute's regex tokens to
    // resolve the hidden funding account (e.g. Curve's last-4 -> the underlying card). Edited as two
    // fields and reassembled into an [AttributeAccountMatch] on save; the attribute type defaults to
    // `card-last4` but a match is only saved when a column is chosen.
    var fundingMatchColumn by mutableStateOf(config?.fundingAttributeMatch?.column)
    var fundingMatchAttributeTypeName by
        mutableStateOf(config?.fundingAttributeMatch?.attributeTypeName ?: WellKnownIds.ACCOUNT_CARD_LAST4_ATTR_TYPE_NAME)

    var contentMatchRules by mutableStateOf(config?.contentMatchRules.orEmpty())
    var crossSourceReconcileWindow by mutableStateOf(config?.crossSourceReconcileWindow)
    var placeholderReconcileWindow by mutableStateOf(config?.placeholderReconcileWindow)

    // The typed text is kept apart from the parsed value, so a half-typed or invalid entry blocks saving instead of
    // silently becoming "blank" (which means the 3-day default).
    var duplicateDateToleranceText by mutableStateOf(
        config
            ?.duplicateDateTolerance
            ?.seconds
            ?.toString()
            .orEmpty(),
    )

    val duplicateDateTolerance: SettlementWindow.Elapsed?
        get() =
            duplicateDateToleranceText
                .trim()
                .toLongOrNull()
                ?.takeIf { it >= 0 }
                ?.let { SettlementWindow.Elapsed(it) }

    val duplicateDateToleranceValid: Boolean
        get() = duplicateDateToleranceText.isBlank() || duplicateDateTolerance != null

    // Carried through verbatim (like content-match rules): its column references may name
    // columns absent from the uploaded sample, but dropping them would corrupt the strategy.
    // Edited via LegGroupsEditor (Advanced tab).
    var legGroups by mutableStateOf(config?.legGroups.orEmpty())

    // Null for a strategy over a CSV, QIF or Excel file; a PDF strategy's rules over its text lines.
    var pdfLineRules by mutableStateOf(config?.pdfLines?.rules ?: emptyList<StrategyRule>().takeIf { pdf })

    // Blank = an ordinary strategy; non-blank = a reconciliation source importing into shadow accounts.
    var reconciliationSourceName by mutableStateOf(config?.reconciliation?.sourceName.orEmpty())
    var reconciliationLinkablePrefix by mutableStateOf(config?.reconciliation?.linkableAccountPrefix.orEmpty())

    // No editors of their own yet (set by built-in strategies); carried through so saving an edited
    // strategy doesn't silently drop them.
    val currencyExtraction = (currencyMapping as? CurrencyLookupMapping)?.value?.extraction
    val currencyFallbackColumns =
        (currencyMapping as? CurrencyLookupMapping)
            ?.value
            ?.paths
            ?.drop(1)
            ?.filter { it in availableColumnNames }
            .orEmpty()
    val assetSuffixesToStrip = config?.assetCodes?.stripSuffixes.orEmpty()

    // Initial primary column, used to avoid clobbering saved fallbacks on edit-mode load.
    val initialDescriptionColumnName: String? = descriptionColumnName

    private fun rulesName(side: AccountSide): Boolean =
        rules.any { rule -> rule.actions.any { it is RuleAction.Account && it.side == side } }

    // The target account always comes from the rules, so some rule must name it.
    private val targetAccountValid: Boolean
        get() = rulesName(AccountSide.TARGET)

    /**
     * Whether the strategy being edited sets its source account. It has to keep doing so (the engine refuses a version
     * that stops: see [CsvImportStrategy.keepsImportSettingsOf]), so a fixed account must then be picked.
     */
    val sourceAccountRequired: Boolean = sourceMapping != null

    private val sourceAccountValid: Boolean
        get() =
            when (sourceAccountMode) {
                SourceAccountMode.RULES -> rulesName(AccountSide.SOURCE)
                SourceAccountMode.FIXED_ACCOUNT -> !sourceAccountRequired || selectedAccountId != null
            }

    private val rulesValid: Boolean
        get() = rules.isComplete() && pdfLineRules?.isComplete() != false

    /** Whether the columns the chosen [amountMode] requires have all been picked. */
    private val amountValid: Boolean
        get() =
            when (amountMode) {
                AmountMode.SINGLE_COLUMN -> amountColumnName != null
                AmountMode.CREDIT_DEBIT_COLUMNS -> creditColumnName != null && debitColumnName != null
            }

    // A funding match is opt-in: valid when no column is chosen, otherwise its attribute type must be set.
    private val fundingMatchValid: Boolean
        get() = fundingMatchColumn.isNullOrBlank() || fundingMatchAttributeTypeName.isNotBlank()

    private val contentMatchValid: Boolean
        get() = contentMatchRules.all { it.isComplete() }

    // Rules find a group by name, so two groups sharing one would leave a leg's group ambiguous.
    private val legGroupsValid: Boolean
        get() = legGroups.all { it.isComplete() } && legGroups.map { it.name.trim() }.let { it.size == it.toSet().size }

    private val currencyValid: Boolean
        get() =
            when (currencyMode) {
                CurrencyMode.HARDCODED -> selectedCurrencyId != null
                CurrencyMode.FROM_COLUMN -> currencyColumnName != null
            }

    private val timezoneValid: Boolean
        get() =
            when (timezoneMode) {
                TimezoneMode.HARDCODED -> true

                // Always valid, defaults to system timezone
                TimezoneMode.FROM_COLUMN -> timezoneColumnName != null
            }

    /** Whether the General tab has an unsatisfied required field. */
    val generalHasError: Boolean
        get() = name.isBlank() || identificationColumns.isEmpty() || descriptionColumnName == null

    /** Whether the Accounts tab has an unsatisfied required field. */
    val accountsHasError: Boolean
        get() = !sourceAccountValid

    /** Whether the Rules tab has an unsatisfied required field: an incomplete rule, or no rule naming the target. */
    val rulesHaveError: Boolean
        get() = !rulesValid || !targetAccountValid

    private val dateTimeFormatValid: Boolean
        get() = if (dateTimeInOneColumn) dateTimeFormat.isNotBlank() else dateFormat.isNotBlank()

    /** Whether the Amount & Date tab has an unsatisfied required field. */
    val amountDateHasError: Boolean
        get() =
            !amountValid ||
                dateColumnName == null ||
                !dateTimeFormatValid ||
                !currencyValid ||
                !timezoneValid

    /** Whether the Advanced tab has an unsatisfied required field. */
    val advancedHasError: Boolean
        get() =
            !fundingMatchValid ||
                !contentMatchValid ||
                !legGroupsValid

    fun tabHasError(tab: EditorTab): Boolean =
        when (tab) {
            EditorTab.GENERAL -> generalHasError
            EditorTab.ACCOUNTS -> accountsHasError
            EditorTab.AMOUNT_DATE -> amountDateHasError
            EditorTab.RULES -> rulesHaveError
            EditorTab.ADVANCED -> advancedHasError
        }

    /** Whether the whole form is valid and may be saved. */
    val isValid: Boolean
        get() =
            name.isNotBlank() &&
                (sqliteQuery.isBlank() || reconciliationSourceName.isNotBlank()) &&
                identificationColumns.isNotEmpty() &&
                targetAccountValid &&
                sourceAccountValid &&
                dateColumnName != null &&
                dateTimeFormatValid &&
                descriptionColumnName != null &&
                amountValid &&
                rulesValid &&
                fundingMatchValid &&
                contentMatchValid &&
                legGroupsValid &&
                duplicateDateToleranceValid &&
                currencyValid &&
                timezoneValid
}

/**
 * Remembers a [CsvStrategyEditorState], keyed on [editKey] so it survives recompositions and tab
 * switches but is rebuilt when the edited strategy changes.
 */
@Composable
internal fun rememberCsvStrategyEditorState(
    editKey: String,
    strategy: CsvImportStrategy?,
    availableColumnNames: Set<String>,
    pdf: Boolean = false,
): CsvStrategyEditorState = remember(editKey) { CsvStrategyEditorState(strategy, availableColumnNames, pdf) }
