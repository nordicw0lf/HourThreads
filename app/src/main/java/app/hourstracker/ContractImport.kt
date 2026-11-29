package app.hourstracker

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException

@Composable
internal fun ContractImportAction(
    currencyCode: String,
    enabled: Boolean,
    onApply: (List<ContractSuggestion>) -> Unit,
    autoOpen: Boolean = false,
    onOpened: () -> Unit = {},
) {
    val resolver = LocalContext.current.contentResolver
    var pendingUri by remember { mutableStateOf<Uri?>(null) }
    var suggestions by remember { mutableStateOf<List<ContractSuggestion>?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }
    var showPrivacyNotice by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        pendingUri = uri
    }
    val startImport = {
        if (supportsContractImport()) showPrivacyNotice = true
        else error = R.string.contract_android_version
    }
    LaunchedEffect(autoOpen) {
        if (autoOpen) {
            startImport()
            onOpened()
        }
    }
    LaunchedEffect(pendingUri) {
        val uri = pendingUri ?: return@LaunchedEffect
        try {
            suggestions = readContractPdf(resolver, uri)
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: ContractImportException) {
            error = failure.messageId
        } catch (_: Exception) {
            error = R.string.contract_pdf_unreadable
        }
        pendingUri = null
    }

    SecondaryAction(
        stringResource(R.string.contract_import),
        enabled && pendingUri == null,
        startImport,
    )
    if (showPrivacyNotice) {
        AlertDialog(
            onDismissRequest = { showPrivacyNotice = false },
            title = { Text(stringResource(R.string.contract_import)) },
            text = { Text(stringResource(R.string.contract_privacy_notice)) },
            confirmButton = {
                TextButton(onClick = {
                    showPrivacyNotice = false
                    picker.launch("application/pdf")
                }) { Text(stringResource(R.string.contract_choose_pdf)) }
            },
            dismissButton = {
                TextButton(onClick = { showPrivacyNotice = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    if (pendingUri != null) {
        AlertDialog(
            onDismissRequest = { pendingUri = null },
            title = { Text(stringResource(R.string.contract_reading)) },
            confirmButton = {
                TextButton(onClick = { pendingUri = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    error?.let { message ->
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text(stringResource(R.string.contract_import)) },
            text = { Text(stringResource(message)) },
            confirmButton = {
                TextButton(onClick = { error = null }) { Text(stringResource(android.R.string.ok)) }
            },
        )
    }
    suggestions?.let { found ->
        ContractReview(
            found, currencyCode,
            onDismiss = { suggestions = null },
            onApply = {
                suggestions = null
                onApply(it)
            },
        )
    }
}

@Composable
private fun ContractReview(
    suggestions: List<ContractSuggestion>,
    currencyCode: String,
    onDismiss: () -> Unit,
    onApply: (List<ContractSuggestion>) -> Unit,
) {
    val travelFields = setOf(ContractField.DailyTravel, ContractField.MonthlyFuel)
    val offeredFields = suggestions.map { it.field }.toSet()
    val chooseTravel = offeredFields.containsAll(travelFields)
    var selected by remember(suggestions) {
        mutableStateOf(if (chooseTravel) offeredFields - travelFields else offeredFields)
    }
    val selectedCurrency = suggestions.firstOrNull { it.field == ContractField.Currency && it.field in selected }
    val formCurrency = selectedCurrency?.value ?: currencyCode
    val eligible = suggestions.filter { suggestion ->
        when (suggestion.field) {
            ContractField.EmployeePension, ContractField.EmployeeTraining -> formCurrency == ILS
            else -> suggestion.currencyCode == null || suggestion.currencyCode == formCurrency
        }
    }
    val applying = eligible.filter { it.field in selected }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.contract_review_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.contract_review_description))
                if (chooseTravel) Text(stringResource(R.string.contract_choose_travel))
                for (suggestion in suggestions) {
                    val checked = suggestion in applying
                    val available = suggestion in eligible
                    Row(
                        Modifier.fillMaxWidth().toggleable(
                            value = checked,
                            enabled = available,
                            role = Role.Checkbox,
                            onValueChange = { select ->
                                selected = when {
                                    !select -> selected - suggestion.field
                                    suggestion.field in travelFields -> selected - travelFields + suggestion.field
                                    else -> selected + suggestion.field
                                }
                            },
                        ).padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked, onCheckedChange = null, enabled = available)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(contractFieldLabel(suggestion, formCurrency), style = MaterialTheme.typography.labelLarge)
                            Text(contractValue(suggestion), style = MaterialTheme.typography.titleMedium)
                            Text(
                                stringResource(R.string.contract_source_page, suggestion.page),
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Text(
                                suggestion.excerpt,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                            )
                        }
                    }
                }
                if (eligible.size < suggestions.size) Text(stringResource(R.string.contract_currency_required))
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(applying) }, enabled = applying.isNotEmpty()) {
                Text(stringResource(R.string.contract_use_selected))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun contractFieldLabel(suggestion: ContractSuggestion, currencyCode: String) =
    when (suggestion.field) {
        ContractField.Employer -> stringResource(R.string.job_name)
        ContractField.Currency -> stringResource(R.string.currency)
        ContractField.HourlyRate -> stringResource(R.string.hourly_rate, suggestion.currencyCode ?: currencyCode)
        ContractField.UnpaidBreak -> stringResource(R.string.default_break)
        ContractField.DailyTravel -> stringResource(R.string.payroll_travel_daily)
        ContractField.MonthlyFuel -> stringResource(R.string.payroll_fuel_monthly)
        ContractField.EmployeePension -> stringResource(R.string.payroll_pension)
        ContractField.EmployeeTraining -> stringResource(R.string.payroll_training)
    }

@Composable
private fun contractValue(suggestion: ContractSuggestion): String {
    val locale = displayLocale()
    return when (suggestion.field) {
        ContractField.HourlyRate, ContractField.DailyTravel, ContractField.MonthlyFuel ->
            stringResource(R.string.payroll_field_unit, suggestion.value.localizedPayrollValue(locale), suggestion.currencyCode!!)
        ContractField.EmployeePension, ContractField.EmployeeTraining ->
            stringResource(R.string.payroll_field_unit, suggestion.value.localizedPayrollValue(locale), "%")
        else -> suggestion.value
    }
}
