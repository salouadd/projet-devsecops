package com.neobank.mobile.feature

import androidx.lifecycle.SavedStateHandle
import com.neobank.mobile.core.network.ApiError
import com.neobank.mobile.core.network.ApiException
import com.neobank.mobile.core.network.UserMessages
import com.neobank.mobile.core.security.NoSigner
import com.neobank.mobile.core.security.SessionManager
import com.neobank.mobile.feature.accounts.data.AccountsApiService
import com.neobank.mobile.feature.accounts.data.AccountsRepository
import com.neobank.mobile.feature.accounts.ui.*
import com.neobank.mobile.feature.auth.*
import com.neobank.mobile.feature.coach.*
import com.neobank.mobile.feature.kyc.*
import com.neobank.mobile.feature.notifications.*
import com.neobank.mobile.feature.payments.data.PaymentsApiService
import com.neobank.mobile.feature.payments.data.PaymentsRepository
import com.neobank.mobile.feature.payments.ui.*
import com.neobank.mobile.feature.security.TwoFactorViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Proxy
import java.net.SocketTimeoutException
import javax.net.ssl.SSLHandshakeException
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.resumeWithException

/** Chaque écran, avec une API qui échoue : c'est le texte réellement affiché qui est vérifié. */
@OptIn(ExperimentalCoroutinesApi::class)
class ScreensErrorMessageTest {

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    /** API dont tous les appels échouent avec cette erreur. */
    private inline fun <reified T> failing(error: Throwable): T = Proxy.newProxyInstance(
        T::class.java.classLoader, arrayOf(T::class.java)
    ) { _, _, args ->
        (args.last() as Continuation<*>).resumeWithException(error)
        COROUTINE_SUSPENDED
    } as T

    private fun auth(error: Throwable) = AuthRepository(failing<AuthApiService>(error), SessionManager(), NoSigner)

    private fun login(error: Throwable) = LoginViewModel(auth(error)).run {
        login("a@test.ma", "secret")
        (uiState.value as LoginUiState.Error).message
    }

    private fun messages(error: Throwable): Map<String, String?> {
        val accounts = AccountsRepository(failing<AccountsApiService>(error), SessionManager())
        val payments = PaymentsRepository(failing<PaymentsApiService>(error), SessionManager())
        val coach = CoachRepository(failing<CoachApiService>(error))
        val beneficiaries = BeneficiariesViewModel(payments).apply { addBeneficiary("Ali", "FR7630006000011234567890189", null) }
        return mapOf(
            "connexion" to login(error),
            "inscription" to RegisterViewModel(auth(error)).run {
                register("a@test.ma", "secret", "A", "B", null, null, null)
                (uiState.value as RegisterUiState.Error).message
            },
            "accueil" to (AccountsViewModel(accounts).uiState.value as AccountsUiState.Error).message,
            "compte" to (AccountDetailViewModel(accounts, SavedStateHandle(mapOf("accountId" to "a")))
                .uiState.value as AccountDetailUiState.Error).message,
            "beneficiaires" to (beneficiaries.uiState.value as BeneficiariesUiState.Error).message,
            "ajout beneficiaire" to (beneficiaries.addState.value as AddBeneficiaryState.Error).message,
            "historique" to (TransfersHistoryViewModel(payments).uiState.value as TransfersHistoryUiState.Error).message,
            "detail virement" to (TransferDetailViewModel(payments, SavedStateHandle(mapOf("transferId" to "t")))
                .uiState.value as TransferDetailUiState.Error).message,
            "virement" to (TransferAssistantViewModel(accounts, payments, NoSigner).uiState.value as TransferUiState.Form).error,
            "notifications" to (NotificationsViewModel(
                NotificationsRepository(failing<NotificationsApiService>(error)), failing<AuthApiService>(error)
            ).uiState.value as NotificationsUiState.Error).message,
            "coach" to (CoachViewModel(coach, accounts).uiState.value as? CoachUiState.Error)?.message,
            "double authentification" to TwoFactorViewModel(coach).uiState.value.error,
            "identite" to (KycViewModel(KycRepository(failing<KycApiService>(error))).uiState.value as KycUiState.Error).message,
        )
    }

    private fun assertEverywhere(expected: String, error: Throwable) =
        messages(error).let { shown -> assertEquals(shown.mapValues { expected }, shown) }

    @Test
    fun `erreur SSL - meme message sur tous les ecrans`() =
        assertEverywhere(UserMessages.INSECURE_CONNECTION, SSLHandshakeException("Trust anchor for certification path not found"))

    @Test
    fun `delai depasse - meme message sur tous les ecrans`() =
        assertEverywhere(UserMessages.NO_CONNECTION, SocketTimeoutException("timeout"))

    @Test
    fun `erreur inattendue - meme message sur tous les ecrans`() =
        assertEverywhere(UserMessages.GENERIC, IllegalStateException("Expected BEGIN_OBJECT at path $"))

    @Test
    fun `mot de passe faux - message utile, pas celui du serveur`() = assertEquals(
        "Adresse e-mail ou mot de passe incorrect.",
        login(ApiException(401, ApiError("UNAUTHORIZED", "Bad credentials")))
    )
}
