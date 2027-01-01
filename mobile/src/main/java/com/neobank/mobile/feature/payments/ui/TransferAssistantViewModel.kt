package com.neobank.mobile.feature.payments.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neobank.mobile.core.network.ApiException
import com.neobank.mobile.core.network.UserMessages
import com.neobank.mobile.core.security.TransferSigner
import com.neobank.mobile.feature.accounts.data.AccountDto
import com.neobank.mobile.feature.accounts.data.AccountsRepository
import com.neobank.mobile.feature.payments.data.BeneficiaryDto
import com.neobank.mobile.feature.payments.data.PaymentsRepository
import com.neobank.mobile.feature.payments.data.TransferDto
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.security.Signature
import java.util.UUID
import javax.inject.Inject

sealed interface TransferUiState {
    data object Loading : TransferUiState
    data class Form(
        val accounts: List<AccountDto>,
        val beneficiaries: List<BeneficiaryDto>,
        val transferType: String = "INTERNAL", // INTERNAL, SEPA, INSTANT
        val sourceAccount: AccountDto? = null,
        val destinationIban: String = "",
        val selectedBeneficiary: BeneficiaryDto? = null,
        val amountStr: String = "",
        val reference: String = "",
        val error: String? = null
    ) : TransferUiState
    data class Summary(
        val transferType: String,
        val sourceAccount: AccountDto,
        val destinationTitle: String,
        val destinationIdentifier: String,
        val beneficiaryId: String? = null,
        val destinationIban: String? = null,
        val amount: BigDecimal,
        val reference: String?,
        val idempotencyKey: String
    ) : TransferUiState
    data class Executing(val idempotencyKey: String) : TransferUiState
    data class Result(val transfer: TransferDto?, val error: String? = null) : TransferUiState
}

@HiltViewModel
class TransferAssistantViewModel @Inject constructor(
    private val accountsRepository: AccountsRepository,
    private val paymentsRepository: PaymentsRepository,
    private val transferSigner: TransferSigner
) : ViewModel() {

    private val _uiState = MutableStateFlow<TransferUiState>(TransferUiState.Loading)
    val uiState: StateFlow<TransferUiState> = _uiState.asStateFlow()

    init {
        loadData()
    }

    fun loadData() {
        viewModelScope.launch {
            _uiState.value = TransferUiState.Loading
            try {
                val accounts = accountsRepository.getMyAccounts(false)
                val beneficiaries = paymentsRepository.getBeneficiaries(false)
                _uiState.value = TransferUiState.Form(
                    accounts = accounts,
                    beneficiaries = beneficiaries,
                    sourceAccount = accounts.firstOrNull()
                )
            } catch (e: Exception) {
                _uiState.value = TransferUiState.Form(
                    accounts = emptyList(),
                    beneficiaries = emptyList(),
                    error = UserMessages.of(e)
                )
            }
        }
    }

    fun updateForm(
        transferType: String? = null,
        sourceAccount: AccountDto? = null,
        destinationIban: String? = null,
        selectedBeneficiary: BeneficiaryDto? = null,
        amountStr: String? = null,
        reference: String? = null
    ) {
        val current = _uiState.value as? TransferUiState.Form ?: return
        _uiState.value = current.copy(
            transferType = transferType ?: current.transferType,
            sourceAccount = sourceAccount ?: current.sourceAccount,
            destinationIban = destinationIban ?: current.destinationIban,
            selectedBeneficiary = selectedBeneficiary ?: current.selectedBeneficiary,
            amountStr = amountStr ?: current.amountStr,
            reference = reference ?: current.reference,
            error = null
        )
    }

    fun proceedToSummary() {
        val current = _uiState.value as? TransferUiState.Form ?: return
        val source = current.sourceAccount
        if (source == null) {
            _uiState.value = current.copy(error = "Veuillez sélectionner un compte source.")
            return
        }
        val amount = current.amountStr.toBigDecimalOrNull()
        if (amount == null || amount <= BigDecimal.ZERO) {
            _uiState.value = current.copy(error = "Veuillez entrer un montant valide.")
            return
        }

        if (amount.scale() > 2) {
            _uiState.value = current.copy(error = "Deux décimales au plus pour le montant.")
            return
        }

        if (current.transferType == "SEPA" && amount > BigDecimal(10000)) {
            _uiState.value = current.copy(error = "Le montant pour un virement SEPA ne peut pas dépasser 10 000 €.")
            return
        }
        if (current.transferType == "INSTANT" && amount > BigDecimal(5000)) {
            _uiState.value = current.copy(error = "Le montant pour un virement instantané ne peut pas dépasser 5 000 €.")
            return
        }

        val destinationTitle: String
        val destinationIdentifier: String
        var beneficiaryId: String? = null
        var destIban: String? = null

        if (current.transferType == "INTERNAL") {
            if (current.destinationIban.isBlank()) {
                _uiState.value = current.copy(error = "Veuillez entrer l'IBAN de destination.")
                return
            }
            destinationTitle = "Compte interne"
            destinationIdentifier = current.destinationIban
            destIban = current.destinationIban
        } else {
            val ben = current.selectedBeneficiary
            if (ben == null) {
                _uiState.value = current.copy(error = "Veuillez sélectionner un bénéficiaire.")
                return
            }
            destinationTitle = ben.name
            destinationIdentifier = ben.iban
            beneficiaryId = ben.id
        }

        val idempotencyKey = UUID.randomUUID().toString()

        _uiState.value = TransferUiState.Summary(
            transferType = current.transferType,
            sourceAccount = source,
            destinationTitle = destinationTitle,
            destinationIdentifier = destinationIdentifier,
            beneficiaryId = beneficiaryId,
            destinationIban = destIban,
            amount = amount,
            reference = current.reference.ifBlank { null },
            idempotencyKey = idempotencyKey
        )
    }

    fun backToForm() {
        loadData()
    }

    /** À passer à la fenêtre d'empreinte, qui la débloque. */
    fun beginSignature(): Signature? = transferSigner.begin()

    /** @param authorized la signature débloquée par l'empreinte, si [beginSignature] en a donné une */
    fun executeTransfer(summary: TransferUiState.Summary, authorized: Signature? = null) {
        val sign = { payload: String -> transferSigner.sign(authorized, payload) }
        viewModelScope.launch {
            _uiState.value = TransferUiState.Executing(summary.idempotencyKey)
            try {
                val transfer = when (summary.transferType) {
                    "INTERNAL" -> paymentsRepository.createInternalTransfer(
                        idempotencyKey = summary.idempotencyKey,
                        sourceIban = summary.sourceAccount.accountNumber,
                        destinationIban = summary.destinationIban!!,
                        amount = summary.amount,
                        reference = summary.reference,
                        sign = sign
                    )
                    "SEPA" -> paymentsRepository.createSepaTransfer(
                        idempotencyKey = summary.idempotencyKey,
                        sourceIban = summary.sourceAccount.accountNumber,
                        beneficiaryId = summary.beneficiaryId!!,
                        amount = summary.amount,
                        reference = summary.reference,
                        sign = sign
                    )
                    "INSTANT" -> paymentsRepository.createInstantTransfer(
                        idempotencyKey = summary.idempotencyKey,
                        sourceIban = summary.sourceAccount.accountNumber,
                        beneficiaryId = summary.beneficiaryId!!,
                        amount = summary.amount,
                        reference = summary.reference,
                        sign = sign
                    )
                    else -> throw IllegalArgumentException("Type de virement inconnu")
                }
                _uiState.value = TransferUiState.Result(transfer = transfer)
            } catch (e: Exception) {
                if ((e as? ApiException)?.code == "DEVICE_SIGNATURE_INVALID") transferSigner.forget()
                val errMsg = if (summary.transferType != "INTERNAL" && (e as? ApiException)?.code == "BAD_REQUEST") {
                    "Virement refusé. Vérifiez le bénéficiaire et utilisez un compte source en euros."
                } else {
                    mapPaymentError(e)
                }
                _uiState.value = TransferUiState.Result(transfer = null, error = errMsg)
            }
        }
    }
}
