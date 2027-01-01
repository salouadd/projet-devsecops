package com.neobank.mobile.feature.accounts

import com.neobank.mobile.core.security.SessionManager
import androidx.lifecycle.SavedStateHandle
import com.neobank.mobile.feature.accounts.data.*
import com.neobank.mobile.feature.accounts.ui.AccountDetailUiState
import com.neobank.mobile.feature.accounts.ui.AccountDetailViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.math.BigDecimal

/** L'API ne donne pas la devise des opérations : l'historique d'un compte EUR ne doit pas afficher MAD. */
@OptIn(ExperimentalCoroutinesApi::class)
class AccountDetailCurrencyTest {

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    /** Réponse telle que Core Banking la produit (TransactionResponse), sans champ « currency ». */
    private val operation = Json.decodeFromString<TransactionDto>(
        """{"id":"t","accountId":"a-1","transactionType":"DEPOSIT","amount":10.00,"createdAt":"2026-01-01T00:00:00Z"}"""
    )

    private fun currencyShown(balance: BalanceDto?): String? {
        val api = object : AccountsApiService {
            override suspend fun getMyAccounts() = listOf(
                AccountDto("a-1", "FR76", "c", "CHECKING", BigDecimal.TEN, "EUR", "ACTIVE", "2026-01-01T00:00:00Z")
            )
            override suspend fun getBalance(id: String): BalanceDto = error("non utilisé")
            override suspend fun getDashboard(id: String) = DashboardDto(id, balance)
            override suspend fun getTransactions(
                id: String, page: Int, size: Int, type: String?, from: String?, to: String?
            ) = SpringPageDto(listOf(operation), 0, 10, 1, 1, first = true, last = true)
        }
        val vm = AccountDetailViewModel(AccountsRepository(api, SessionManager()), SavedStateHandle(mapOf("accountId" to "a-1")))
        return (vm.uiState.value as AccountDetailUiState.Success).currency
    }

    @Test
    fun `aucune devise inventee quand l'API n'en donne pas`() = assertNull(operation.currency)

    @Test
    fun `devise du solde du compte`() =
        assertEquals("EUR", currencyShown(BalanceDto("a-1", BigDecimal.TEN, "EUR")))

    @Test
    fun `solde indisponible - devise de la liste des comptes`() = assertEquals("EUR", currencyShown(null))
}
