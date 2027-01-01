package com.neobank.mobile.feature.accounts.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neobank.mobile.core.network.ApiException
import com.neobank.mobile.core.network.UserMessages
import com.neobank.mobile.feature.accounts.data.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface AccountDetailUiState {
    data object Loading : AccountDetailUiState
    data class Success(
        val dashboard: DashboardDto,
        val transactions: List<TransactionDto>,
        val page: Int,
        val totalPages: Int,
        val currency: String?,
        val selectedType: String? = null,
        val dateFrom: String? = null,
        val dateTo: String? = null
    ) : AccountDetailUiState
    data class Error(val message: String, val code: String) : AccountDetailUiState
}

@HiltViewModel
class AccountDetailViewModel @Inject constructor(
    private val accountsRepository: AccountsRepository,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val accountId: String = checkNotNull(savedStateHandle["accountId"])

    private val _uiState = MutableStateFlow<AccountDetailUiState>(AccountDetailUiState.Loading)
    val uiState: StateFlow<AccountDetailUiState> = _uiState.asStateFlow()

    init {
        loadData()
    }

    fun loadData(
        type: String? = null,
        from: String? = null,
        to: String? = null,
        page: Int = 0
    ) {
        viewModelScope.launch {
            if (_uiState.value !is AccountDetailUiState.Success || page == 0) {
                _uiState.value = AccountDetailUiState.Loading
            }
            try {
                val dashboard = accountsRepository.getDashboard(accountId)
                val txPage = accountsRepository.getTransactions(
                    accountId = accountId,
                    page = page,
                    size = 10,
                    type = type,
                    from = from,
                    to = to
                )
                
                val currentTransactions = if (page == 0) {
                    txPage.content
                } else {
                    val currentState = _uiState.value
                    if (currentState is AccountDetailUiState.Success) {
                        currentState.transactions + txPage.content
                    } else {
                        txPage.content
                    }
                }

                _uiState.value = AccountDetailUiState.Success(
                    dashboard = dashboard,
                    transactions = currentTransactions,
                    page = txPage.number,
                    totalPages = txPage.totalPages,
                    currency = dashboard.balance?.currency ?: accountCurrency(),
                    selectedType = type,
                    dateFrom = from,
                    dateTo = to
                )
            } catch (e: Exception) {
                _uiState.value = AccountDetailUiState.Error(
                    message = UserMessages.of(e),
                    code = (e as? ApiException)?.code ?: "ERROR"
                )
            }
        }
    }

    /** Solde indisponible (tableau de bord dégradé) : la devise vient de la liste des comptes. */
    private suspend fun accountCurrency(): String? = try {
        accountsRepository.getMyAccounts().find { it.id == accountId }?.currency
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    fun loadMore(type: String? = null, from: String? = null, to: String? = null) {
        val currentState = _uiState.value
        if (currentState is AccountDetailUiState.Success && currentState.page + 1 < currentState.totalPages) {
            loadData(type = type, from = from, to = to, page = currentState.page + 1)
        }
    }
}
