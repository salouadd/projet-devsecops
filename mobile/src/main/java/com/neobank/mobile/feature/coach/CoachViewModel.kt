package com.neobank.mobile.feature.coach

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neobank.mobile.core.network.ApiException
import com.neobank.mobile.core.network.UserMessages
import com.neobank.mobile.feature.accounts.data.AccountDto
import com.neobank.mobile.feature.accounts.data.AccountsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.math.BigDecimal
import javax.inject.Inject

sealed interface CoachUiState {
    data object Loading : CoachUiState
    data class Success(
        val profile: BudgetProfileDto? = null,
        val salaryProposal: SalaryProposalDto? = null,
        val recommendations: List<RecommendationDto> = emptyList(),
        val vaults: List<VaultDto> = emptyList(),
        val consent: ConsentStatusDto? = null,
        val aiConsentRequired: Boolean = false,
        val aiPlan: AiBudgetPlanDto? = null,
        val analyzing: Boolean = false,
        val analysisError: String? = null,
        val message: String? = null
    ) : CoachUiState
    data class Error(val message: String) : CoachUiState
}

/** LOCK : du compte vers le coffre. UNLOCK : du coffre vers le compte. */
enum class VaultOperation { LOCK, UNLOCK }

/** Ce que l'écran doit faire après une confirmation. */
enum class VaultStep {
    DONE,
    /** Code refusé : en demander un autre, même opération. */
    NEW_CODE,
    /** Résultat inconnu : renvoyer exactement la même demande. */
    RETRY_SAME,
    /** Opération terminée sans effet : repartir du montant. */
    START_AGAIN
}

data class VaultResult(val next: VaultStep, val message: String)

@HiltViewModel
class CoachViewModel @Inject constructor(
    private val coachRepository: CoachRepository,
    private val accountsRepository: AccountsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow<CoachUiState>(CoachUiState.Loading)
    val uiState: StateFlow<CoachUiState> = _uiState.asStateFlow()

    init {
        loadCoachData()
    }

    fun loadCoachData() {
        viewModelScope.launch {
            _uiState.update { CoachUiState.Loading }
            try {
                // Seule une réponse d'erreur de l'API est tolérée ici : une connexion coupée ou non sécurisée doit être
                // signalée, pas affichée comme un consentement manquant.
                val consent = try { coachRepository.getConsent() } catch (_: ApiException) { null }
                val profile = try { coachRepository.getProfile() } catch (_: Exception) { null }
                val salary = try { coachRepository.detectSalary() } catch (_: Exception) { null }
                val recs = try { coachRepository.getRecommendations(0, 10).content } catch (_: Exception) { emptyList() }
                val vaults = try { coachRepository.getVaults() } catch (_: Exception) { emptyList() }

                _uiState.update {
                    CoachUiState.Success(
                        profile = profile,
                        salaryProposal = salary,
                        recommendations = recs,
                        vaults = vaults,
                        consent = consent,
                        aiConsentRequired = consent?.consented != true
                    )
                }
            } catch (e: Exception) {
                val apiEx = e as? ApiException
                if (apiEx?.status == 403 || apiEx?.apiError?.code == "AI_CONSENT_REQUIRED") {
                    _uiState.update {
                        CoachUiState.Success(aiConsentRequired = true, message = "Consentement IA requis pour accéder aux fonctionnalités du coach.")
                    }
                } else {
                    val msg = UserMessages.of(e)
                    _uiState.update { CoachUiState.Error(msg) }
                }
            }
        }
    }

    fun updateConsent(consented: Boolean, policyVersion: String = PRIVACY_POLICY_VERSION) {
        viewModelScope.launch {
            try {
                val newConsent = coachRepository.updateConsent(UpdateConsentRequest(consented, policyVersion))
                val currentState = _uiState.value
                if (currentState is CoachUiState.Success) {
                    _uiState.update { currentState.copy(consent = newConsent, aiConsentRequired = !newConsent.consented) }
                }
                loadCoachData()
            } catch (e: Exception) {
                val msg = UserMessages.of(e)
                _uiState.update { CoachUiState.Error(msg) }
            }
        }
    }

    fun saveProfile(income: BigDecimal, needs: Int, wants: Int, savings: Int) {
        viewModelScope.launch {
            try {
                coachRepository.updateProfile(UpsertProfileRequest(income, needs, wants, savings))
                loadCoachData()
            } catch (e: Exception) {
                val msg = UserMessages.of(e)
                _uiState.update { CoachUiState.Error(msg) }
            }
        }
    }

    fun createVault(name: String, type: String, targetAmount: BigDecimal?, autoTransferDate: Int?) {
        viewModelScope.launch {
            try {
                coachRepository.createVault(CreateVaultRequest(name, type, targetAmount, autoTransferDate))
                loadCoachData()
            } catch (e: Exception) {
                val msg = UserMessages.of(e)
                _uiState.update { CoachUiState.Error(msg) }
            }
        }
    }

    fun renameVault(id: String, newName: String) {
        viewModelScope.launch {
            try {
                coachRepository.renameVault(id, RenameVaultRequest(newName))
                loadCoachData()
            } catch (e: Exception) {
                val msg = UserMessages.of(e)
                _uiState.update { CoachUiState.Error(msg) }
            }
        }
    }

    fun deleteVault(id: String) {
        viewModelScope.launch {
            try {
                coachRepository.deleteVault(id)
                loadCoachData()
            } catch (e: Exception) {
                val msg = UserMessages.of(e)
                _uiState.update { CoachUiState.Error(msg) }
            }
        }
    }

    /** Comptes utilisables avec un coffre : en MAD et actifs. Soldes relus, car ils viennent peut-être de changer. */
    fun loadVaultAccounts(onResult: (List<AccountDto>, String?) -> Unit) {
        viewModelScope.launch {
            try {
                onResult(accountsRepository.getMyAccounts(true).filter { it.currency == "MAD" && it.status == "ACTIVE" }, null)
            } catch (e: Exception) {
                onResult(emptyList(), UserMessages.of(e))
            }
        }
    }

    /** Étape 1 : crée l'intention (valable 5 min), à confirmer avec le code de l'application d'authentification. */
    fun requestVaultOperation(
        operation: VaultOperation,
        vaultId: String,
        amount: BigDecimal,
        accountNumber: String,
        onResult: (LockIntentResponse?, String?) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val request = LockIntentRequest(amount, accountNumber)
                onResult(
                    if (operation == VaultOperation.LOCK) coachRepository.createLockIntent(vaultId, request)
                    else coachRepository.createUnlockIntent(vaultId, request),
                    null
                )
            } catch (e: Exception) {
                onResult(null, vaultError(e).message)
            }
        }
    }

    /**
     * Étape 2 : confirme avec le code. idempotencyKey est créée une fois par intention et réutilisée si l'utilisateur
     * réessaie, pour ne jamais déplacer l'argent deux fois.
     */
    fun confirmVaultOperation(
        operation: VaultOperation,
        vaultId: String,
        intentId: String,
        scaCode: String,
        idempotencyKey: String,
        onResult: (VaultResult) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val request = LockConfirmRequest(intentId, scaCode.trim())
                val message = if (operation == VaultOperation.LOCK) {
                    val done = coachRepository.confirmLock(vaultId, idempotencyKey, request)
                    "${done.transferredAmount} MAD ajoutés au coffre."
                } else {
                    val done = coachRepository.confirmUnlock(vaultId, idempotencyKey, request)
                    "${done.transferredAmount} MAD rendus à votre compte."
                }
                accountsRepository.clearCache()   // le solde du compte a changé
                loadCoachData()
                onResult(VaultResult(VaultStep.DONE, message))
            } catch (e: Exception) {
                onResult(vaultError(e))
            }
        }
    }

    private fun vaultError(e: Exception): VaultResult = when ((e as? ApiException)?.code) {
        "SCA_VERIFICATION_FAILED" -> VaultResult(VaultStep.NEW_CODE,
            "Code incorrect ou déjà utilisé. Saisissez le code actuel de votre application.")
        "SCA_LOCKED" -> VaultResult(VaultStep.NEW_CODE, "Trop de codes erronés : validation bloquée pendant 15 minutes.")
        "SCA_ATTEMPTS_EXCEEDED" -> VaultResult(VaultStep.START_AGAIN, "Trop d'essais : recommencez l'opération.")
        "SCA_CHALLENGE_EXPIRED" -> VaultResult(VaultStep.START_AGAIN, "Délai dépassé : recommencez l'opération.")
        "SCA_ENROLLMENT_REQUIRED" -> VaultResult(VaultStep.START_AGAIN,
            "Activez d'abord la double authentification : Profil › Double authentification.")
        "INSUFFICIENT_FUNDS" -> VaultResult(VaultStep.START_AGAIN, "Solde insuffisant.")
        "ACCOUNT_NOT_ACTIVE" -> VaultResult(VaultStep.START_AGAIN, "Ce compte n'est pas actif.")
        "CURRENCY_MISMATCH" -> VaultResult(VaultStep.START_AGAIN, "Un coffre n'accepte qu'un compte en MAD.")
        "OPERATION_IN_PROGRESS" -> VaultResult(VaultStep.RETRY_SAME,
            "Opération en cours. Réessayez dans quelques secondes.")
        "SERVICE_UNAVAILABLE", "BAD_GATEWAY" -> VaultResult(VaultStep.RETRY_SAME,
            "Service momentanément indisponible. Réessayez : l'argent ne sera pas déplacé deux fois.")
        null -> VaultResult(VaultStep.RETRY_SAME, UserMessages.of(e))   // connexion coupée : résultat inconnu
        else -> VaultResult(VaultStep.START_AGAIN, UserMessages.of(e))
    }

    fun analyzeBudget(expenses: Map<String, BigDecimal>, goal: String?) {
        updateSuccess { it.copy(analyzing = true, analysisError = null) }
        viewModelScope.launch {
            try {
                val plan = coachRepository.analyzeBudget(AiAnalysisRequest(expenses, goal))
                updateSuccess { it.copy(aiPlan = plan, analyzing = false) }
                // Le serveur vient d'ajouter ce conseil à l'historique
                val history = try { coachRepository.getRecommendations(0, 10).content } catch (_: Exception) { null }
                if (history != null) updateSuccess { it.copy(recommendations = history) }
            } catch (e: Exception) {
                val consentMissing = (e as? ApiException)?.code == "AI_CONSENT_REQUIRED"
                updateSuccess {
                    it.copy(
                        analyzing = false,
                        aiConsentRequired = it.aiConsentRequired || consentMissing,
                        analysisError = UserMessages.of(e)
                    )
                }
            }
        }
    }

    private fun updateSuccess(change: (CoachUiState.Success) -> CoachUiState.Success) =
        _uiState.update { if (it is CoachUiState.Success) change(it) else it }
}
