package com.neobank.mobile.feature.coach

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import com.neobank.mobile.core.ui.components.Button
import com.neobank.mobile.core.ui.components.OutlinedButton
import com.neobank.mobile.core.ui.components.TopAppBar
import com.neobank.mobile.core.ui.components.BrandTitle
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.navigation.compose.hiltViewModel
import com.neobank.mobile.core.ui.FlagSecureEffect

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CoachScreen(
    viewModel: CoachViewModel = hiltViewModel()
) {
    FlagSecureEffect()
    val uiState by viewModel.uiState.collectAsState()

    var showCreateVaultDialog by remember { mutableStateOf(false) }
    var moneyDialog by remember { mutableStateOf<Pair<VaultDto, VaultOperation>?>(null) }
    var vaultNameInput by remember { mutableStateOf("") }
    var vaultTargetInput by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(title = { BrandTitle("Financial Coach") })
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
        ) {
            when (val state = uiState) {
                is CoachUiState.Loading -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                is CoachUiState.Error -> {
                    Text(
                        text = state.message,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
                is CoachUiState.Success -> {
                    if (state.aiConsentRequired) {
                        // AI Consent Screen
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "Consentement IA requis",
                                style = MaterialTheme.typography.titleLarge
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            AiConsentText()
                            Spacer(modifier = Modifier.height(24.dp))
                            Button(
                                onClick = { viewModel.updateConsent(true) }
                            ) {
                                Text("Donner mon consentement IA")
                            }
                            if (state.message != null) {
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(state.message, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            // Profile Section
                            item {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                                ) {
                                    Column(modifier = Modifier.padding(16.dp)) {
                                        Text("Profil Budgétaire", style = MaterialTheme.typography.titleMedium)
                                        Spacer(modifier = Modifier.height(8.dp))
                                        val profile = state.profile
                                        if (profile != null) {
                                            Text("Revenu net mensuel : ${profile.netMonthlyIncome} MAD")
                                            Text("Répartition — Besoins: ${profile.needsRatio}% | Envies: ${profile.wantsRatio}% | Épargne: ${profile.savingsRatio}%")
                                        } else {
                                            Text("Aucun profil configuré.")
                                        }
                                    }
                                }
                            }

                            // Salary Detection Section
                            item {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                                ) {
                                    Column(modifier = Modifier.padding(16.dp)) {
                                        Text("Détection de Salaire", style = MaterialTheme.typography.titleMedium)
                                        Spacer(modifier = Modifier.height(8.dp))
                                        val salaryProp = state.salaryProposal
                                        if (salaryProp != null) {
                                            Text(salaryProp.message)
                                            if (salaryProp.salaryDetected && salaryProp.detectedSalary != null) {
                                                val sal = salaryProp.detectedSalary
                                                Text("Employeur / Source : ${sal.employerOrSource}")
                                                Text("Salaire estimé : ${sal.estimatedSalary} MAD")
                                                Text("Dernier versement : ${sal.lastPaymentDate}")
                                            }
                                        } else {
                                            Text("Aucune détection disponible.")
                                        }
                                    }
                                }
                            }

                            // Vaults Section
                            item {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Coffres Intelligents", style = MaterialTheme.typography.titleMedium)
                                    Button(onClick = { showCreateVaultDialog = true }) {
                                        Text("+ Créer")
                                    }
                                }
                            }

                            items(state.vaults) { vault ->
                                Card(
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(16.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(vault.vaultName, style = MaterialTheme.typography.titleSmall)
                                            Text(vault.vaultType, style = MaterialTheme.typography.labelSmall)
                                        }
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text("Solde actuel : ${vault.currentBalance} MAD")
                                        if (vault.targetAmount != null) {
                                            Text("Objectif : ${vault.targetAmount} MAD")
                                        }
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Button(onClick = { moneyDialog = vault to VaultOperation.LOCK }) {
                                                Text("Ajouter")
                                            }
                                            OutlinedButton(
                                                enabled = vault.currentBalance.signum() > 0,
                                                onClick = { moneyDialog = vault to VaultOperation.UNLOCK }
                                            ) {
                                                Text("Retirer")
                                            }
                                            OutlinedButton(onClick = { viewModel.deleteVault(vault.id) }) {
                                                Text("Supprimer")
                                            }
                                        }
                                    }
                                }
                            }

                            // Recommendations Section
                            item {
                                Text("Recommandations Budgétaires", style = MaterialTheme.typography.titleMedium)
                            }

                            items(state.recommendations) { rec ->
                                Card(
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(16.dp)) {
                                        Text(rec.summary, style = MaterialTheme.typography.bodyMedium)
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text("Économies potentielles : ${rec.potentialMonthlySavings} MAD/mois", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }

                            // AI Budget Analysis Section
                            item {
                                AiAnalysisSection(
                                    state = state,
                                    onAnalyze = viewModel::analyzeBudget,
                                    onAcceptPolicy = { viewModel.updateConsent(true) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Dialog for Creating Vault
        if (showCreateVaultDialog) {
            AlertDialog(
                onDismissRequest = { showCreateVaultDialog = false },
                title = { Text("Créer un coffre intelligent") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = vaultNameInput,
                            onValueChange = { vaultNameInput = it },
                            label = { Text("Nom du coffre") }
                        )
                        OutlinedTextField(
                            value = vaultTargetInput,
                            onValueChange = { vaultTargetInput = it },
                            label = { Text("Objectif en MAD (facultatif)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        )
                    }
                },
                confirmButton = {
                    val target = parseAmount(vaultTargetInput)?.takeIf { it.signum() > 0 }
                    TextButton(enabled = vaultTargetInput.isBlank() || target != null, onClick = {
                        if (vaultNameInput.isNotBlank()) {
                            viewModel.createVault(vaultNameInput.trim(), if (target == null) "SAVINGS" else "GOAL", target, null)
                            vaultNameInput = ""
                            vaultTargetInput = ""
                            showCreateVaultDialog = false
                        }
                    }) {
                        Text("Créer")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showCreateVaultDialog = false }) {
                        Text("Annuler")
                    }
                }
            )
        }

        moneyDialog?.let { (vault, operation) ->
            VaultMoneyDialog(vault, operation, viewModel, onClose = { moneyDialog = null })
        }
    }
}
