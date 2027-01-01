package com.neobank.mobile.feature.coach

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.neobank.mobile.core.ui.formatCurrency
import com.neobank.mobile.feature.accounts.data.AccountDto
import java.util.UUID

/**
 * Ajouter au coffre ou en retirer, en deux étapes : 1. compte et montant -> intention ; 2. code de l'application
 * d'authentification. Le même virement réessayé garde sa clé d'idempotence : l'argent ne bouge jamais deux fois.
 */
@Composable
fun VaultMoneyDialog(vault: VaultDto, operation: VaultOperation, viewModel: CoachViewModel, onClose: () -> Unit) {
    val adding = operation == VaultOperation.LOCK
    var accounts by remember { mutableStateOf<List<AccountDto>?>(null) }
    var account by remember { mutableStateOf<AccountDto?>(null) }
    var amountText by remember { mutableStateOf("") }
    var intent by remember { mutableStateOf<LockIntentResponse?>(null) }
    var idempotencyKey by remember { mutableStateOf("") }
    var scaCode by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        viewModel.loadVaultAccounts { found, error ->
            accounts = found
            account = found.firstOrNull()
            message = error ?: "Il faut un compte en MAD actif pour utiliser un coffre.".takeIf { found.isEmpty() }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("${if (adding) "Ajouter au coffre" else "Retirer du coffre"} : ${vault.vaultName}") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                val current = intent
                when {
                    done -> Unit
                    current == null -> {
                        Text(if (adding) "Compte à débiter" else "Compte à créditer")
                        if (accounts == null) CircularProgressIndicator()
                        accounts?.forEach { item ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = item == account, onClick = { account = item })
                                Text("…${item.accountNumber.takeLast(4)} (${formatCurrency(item.balance, item.currency)})")
                            }
                        }
                        OutlinedTextField(
                            value = amountText,
                            onValueChange = { amountText = it },
                            label = { Text("Montant (MAD)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        )
                    }
                    else -> {
                        Text(
                            "Pour ${if (adding) "ajouter" else "retirer"} ${current.amount.toPlainString()} MAD, saisissez le " +
                                "code à 6 chiffres affiché dans votre application d'authentification (dans les 5 minutes).",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        OutlinedTextField(
                            value = scaCode,
                            onValueChange = { v -> scaCode = v.filter { it.isDigit() }.take(6) },
                            label = { Text("Code de l'application (6 chiffres)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        )
                    }
                }
                message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (done) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            val current = intent
            when {
                done -> TextButton(onClick = onClose) { Text("Terminé") }
                current == null -> TextButton(
                    enabled = !busy && account != null && parseAmount(amountText)?.let { it.signum() > 0 } == true,
                    onClick = {
                        busy = true
                        message = null
                        viewModel.requestVaultOperation(
                            operation, vault.id, parseAmount(amountText)!!, account!!.accountNumber
                        ) { created, error ->
                            busy = false
                            intent = created
                            message = error
                            idempotencyKey = UUID.randomUUID().toString()
                        }
                    }
                ) { Text(if (busy) "Préparation…" else "Continuer") }
                else -> TextButton(
                    enabled = !busy && scaCode.length == 6,
                    onClick = {
                        busy = true
                        message = null
                        viewModel.confirmVaultOperation(
                            operation, vault.id, current.intentId, scaCode, idempotencyKey
                        ) { result ->
                            busy = false
                            message = result.message
                            when (result.next) {
                                VaultStep.DONE -> done = true
                                VaultStep.NEW_CODE -> scaCode = ""
                                VaultStep.RETRY_SAME -> Unit   // même code, même clé : bouton « Confirmer » à nouveau
                                VaultStep.START_AGAIN -> {
                                    intent = null
                                    scaCode = ""
                                }
                            }
                        }
                    }
                ) { Text(if (busy) "Vérification…" else "Confirmer") }
            }
        },
        dismissButton = {
            if (!done) TextButton(enabled = !busy, onClick = onClose) { Text("Annuler") }
        }
    )
}
