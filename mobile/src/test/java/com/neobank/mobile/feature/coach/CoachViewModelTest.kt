package com.neobank.mobile.feature.coach

import com.neobank.mobile.core.security.SessionManager
import com.neobank.mobile.core.network.ApiError
import com.neobank.mobile.core.network.ApiException
import com.neobank.mobile.feature.accounts.data.AccountsApiService
import com.neobank.mobile.feature.accounts.data.AccountsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.lang.reflect.Proxy
import java.math.BigDecimal

@OptIn(ExperimentalCoroutinesApi::class)
class CoachViewModelTest {

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private inline fun <reified T> unused(): T = Proxy.newProxyInstance(
        T::class.java.classLoader, arrayOf(T::class.java)
    ) { _, method, _ -> error("Appel inattendu : ${method.name}") } as T

    private open class FakeCoach(base: CoachApiService) : CoachApiService by base {
        var history = emptyList<RecommendationDto>()
        var analysis: AiAnalysisRequest? = null
        override suspend fun getConsent() = ConsentStatusDto(true, PRIVACY_POLICY_VERSION)
        override suspend fun getRecommendations(page: Int, size: Int) = PageDto(history, 0, 10, history.size.toLong(), 1)
        override suspend fun analyzeBudget(request: AiAnalysisRequest): AiBudgetPlanDto {
            analysis = request
            history = listOf(RecommendationDto("r-1", "Résumé", BigDecimal.TEN, "[]", "2027-01-01T00:00:00Z"))
            return AiBudgetPlanDto("Résumé", emptyList(), emptyList(), BigDecimal.TEN)
        }
    }

    private fun viewModel(api: CoachApiService) =
        CoachViewModel(CoachRepository(api), AccountsRepository(unused<AccountsApiService>(), SessionManager()))

    @Test
    fun `analyse - les montants saisis partent et l'historique se met a jour`() {
        val api = FakeCoach(unused())
        val vm = viewModel(api)
        vm.analyzeBudget(mapOf("LOGEMENT" to BigDecimal("2500")), "VOYAGE")

        assertEquals(AiAnalysisRequest(mapOf("LOGEMENT" to BigDecimal("2500")), "VOYAGE"), api.analysis)
        assertEquals(listOf("r-1"), (vm.uiState.value as CoachUiState.Success).recommendations.map { it.id })
    }

    @Test
    fun `retrait - chaque erreur mene a la bonne etape`() {
        fun stepAfter(error: Exception): VaultStep {
            var step: VaultStep? = null
            viewModel(object : FakeCoach(unused()) {
                override suspend fun confirmUnlock(id: String, idempotencyKey: String, request: LockConfirmRequest) =
                    throw error
            }).confirmVaultOperation(VaultOperation.UNLOCK, "v", "i", "123456", "k") { step = it.next }
            return step!!
        }
        fun api(status: Int, code: String) = ApiException(status, ApiError(code, ""))

        assertEquals(VaultStep.RETRY_SAME, stepAfter(IOException("coupure")))
        assertEquals(VaultStep.RETRY_SAME, stepAfter(api(503, "SERVICE_UNAVAILABLE")))
        assertEquals(VaultStep.RETRY_SAME, stepAfter(api(409, "OPERATION_IN_PROGRESS")))
        assertEquals(VaultStep.NEW_CODE, stepAfter(api(403, "SCA_VERIFICATION_FAILED")))
        assertEquals(VaultStep.START_AGAIN, stepAfter(api(409, "INSUFFICIENT_FUNDS")))
    }

    /** Le serveur envoie des pourcentages entiers : 50, pas 0,50 (l'écran affichait 5000 %). */
    @Test
    fun `profil - les ratios sont des pourcentages entiers`() {
        val json = """{"profileId":"p","userId":"u","netMonthlyIncome":8000.00,"needsRatio":50,"wantsRatio":30,"savingsRatio":20}"""
        val profile = Json { ignoreUnknownKeys = true }.decodeFromString<BudgetProfileDto>(json)
        assertEquals(listOf(50, 30, 20), listOf(profile.needsRatio, profile.wantsRatio, profile.savingsRatio))
    }
}
