package com.neobank.mobile.feature.coach

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.neobank.mobile.core.ui.components.Button
import java.math.BigDecimal

/** Ce que l'IA reçoit et ne reçoit jamais : même contenu que sur le site. */
@Composable
fun AiConsentText() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "L'IA reçoit : le montant de vos dépenses par catégorie, arrondi et en MAD, et l'objectif que vous " +
                "choisissez dans la liste, si vous en choisissez un.",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            "Elle ne reçoit jamais : votre nom, votre e-mail, votre téléphone, vos IBAN, ni le détail de vos opérations.",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            "L'analyse est faite par un modèle d'IA externe (Groq). Le résultat est conservé un an dans votre historique. " +
                "Vous pouvez retirer votre accord à tout moment (politique version $PRIVACY_POLICY_VERSION).",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiAnalysisSection(
    state: CoachUiState.Success,
    onAnalyze: (Map<String, BigDecimal>, String?) -> Unit,
    onAcceptPolicy: () -> Unit
) {
    val amounts = remember { mutableStateMapOf<String, String>() }
    var goal by remember { mutableStateOf<String?>(null) }
    var goalsOpen by remember { mutableStateOf(false) }
    var inputError by remember { mutableStateOf<String?>(null) }
    // Un accord donné sur un ancien texte n'autorise pas l'envoi de l'objectif
    val goalAllowed = state.consent?.policyVersion == PRIVACY_POLICY_VERSION

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Analyse IA du budget", style = MaterialTheme.typography.titleMedium)
        Text("Vos dépenses du mois, en MAD. Laissez vide ce qui ne vous concerne pas.",
            style = MaterialTheme.typography.bodyMedium)
        EXPENSE_CATEGORIES.forEach { (code, label) ->
            OutlinedTextField(
                value = amounts[code].orEmpty(),
                onValueChange = { amounts[code] = it },
                label = { Text(label) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (goalAllowed) {
            ExposedDropdownMenuBox(expanded = goalsOpen, onExpandedChange = { goalsOpen = !goalsOpen }) {
                OutlinedTextField(
                    value = FINANCIAL_GOALS[goal] ?: "Aucun objectif",
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Objectif financier (facultatif)") },
                    modifier = Modifier.fillMaxWidth().menuAnchor()
                )
                ExposedDropdownMenu(expanded = goalsOpen, onDismissRequest = { goalsOpen = false }) {
                    DropdownMenuItem(text = { Text("Aucun objectif") }, onClick = { goal = null; goalsOpen = false })
                    FINANCIAL_GOALS.forEach { (code, label) ->
                        DropdownMenuItem(text = { Text(label) }, onClick = { goal = code; goalsOpen = false })
                    }
                }
            }
        } else {
            AiConsentText()
            TextButton(onClick = onAcceptPolicy) { Text("Accepter la nouvelle politique pour choisir un objectif") }
        }
        (inputError ?: state.analysisError)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(
            enabled = !state.analyzing,
            onClick = {
                when (val input = parseExpenses(amounts.toMap())) {
                    is ExpensesInput.Invalid -> inputError = input.message
                    is ExpensesInput.Valid -> {
                        inputError = null
                        onAnalyze(input.expenses, goal.takeIf { goalAllowed })
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (state.analyzing) "Analyse en cours…" else "Analyser mon budget")
        }
        state.aiPlan?.let { PlanCard(it) }
    }
}

@Composable
private fun PlanCard(plan: AiBudgetPlanDto) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Résumé Coach IA", style = MaterialTheme.typography.titleSmall)
            Text(plan.coachSummary)
            Text("Économies mensuelles potentielles : ${plan.potentialMonthlySavings} MAD")
            plan.verifiedAdvices.forEach { advice ->
                HorizontalDivider()
                Text(EXPENSE_CATEGORIES[advice.category] ?: advice.category, style = MaterialTheme.typography.titleSmall)
                Text(advice.actionableTip)
                Text(
                    "Dépense : ${advice.currentSpending} MAD · économie suggérée : ${advice.potentialSavings} MAD",
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}
