package com.neobank.mobile.feature.payments

import com.neobank.mobile.core.security.SessionManager
import com.neobank.mobile.core.security.DeviceSignature
import com.neobank.mobile.core.security.NoSigner
import com.neobank.mobile.core.security.TransferSigner
import com.neobank.mobile.feature.accounts.data.*
import com.neobank.mobile.feature.payments.data.*
import com.neobank.mobile.feature.payments.ui.TransferAssistantViewModel
import com.neobank.mobile.feature.payments.ui.TransferUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.math.BigDecimal
import java.security.Signature

@OptIn(ExperimentalCoroutinesApi::class)
class TransferAssistantViewModelTest {

    private val source = "FR7630006000011234567890189"
    private val destination = "FR7610107001011234567890129"

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `la cle masquee est toujours envoyee et les IBAN partent sans espaces`() {
        var sentKey: String? = null
        var sentSignature: Pair<String?, String?>? = null
        var signedPayload: String? = null
        val signer = object : TransferSigner by NoSigner {
            override fun sign(authorized: Signature?, payload: String): DeviceSignature {
                signedPayload = payload
                return DeviceSignature("device-1", "sig")
            }
        }
        var sent: InternalTransferRequest? = null
        val payments = object : PaymentsApiService by unused() {
            override suspend fun getBeneficiaries() = emptyList<BeneficiaryDto>()
            override suspend fun createInternalTransfer(
                idempotencyKey: String, request: InternalTransferRequest, deviceId: String?, signature: String?
            ): TransferDto {
                sentKey = idempotencyKey
                sentSignature = deviceId to signature
                sent = request
                return TransferDto("t-1", "COMPLETED", "INTERNAL", source, destination,
                    request.amount, "MAD", createdAt = "2026-01-01T00:00:00Z")
            }
        }
        val accounts = object : AccountsApiService by unused() {
            override suspend fun getMyAccounts() = listOf(
                AccountDto("a-1", source, "c-1", "CHECKING", BigDecimal("100"), "MAD", "ACTIVE", "2026-01-01T00:00:00Z")
            )
        }
        val vm = TransferAssistantViewModel(AccountsRepository(accounts, SessionManager()), PaymentsRepository(payments, SessionManager()), signer)
        vm.updateForm(destinationIban = destination, amountStr = "10")
        vm.proceedToSummary()

        val summary = vm.uiState.value as TransferUiState.Summary
        assertEquals("MAD", summary.sourceAccount.currency)
        assertTrue(summary.idempotencyKey.isNotBlank())
        vm.executeTransfer(summary)

        assertEquals(summary.idempotencyKey, sentKey)
        assertEquals("device-1" to "sig", sentSignature)
        assertEquals("v1\nINTERNAL\n${summary.idempotencyKey}\n$source\n$destination\n10.00\n", signedPayload)
        assertEquals(InternalTransferRequest(source, destination, BigDecimal("10"), null), sent)
        assertTrue(vm.uiState.value is TransferUiState.Result)
    }
}

/** Implémentation d'interface dont tout appel non redéfini fait échouer le test. */
private inline fun <reified T> unused(): T = java.lang.reflect.Proxy.newProxyInstance(
    T::class.java.classLoader, arrayOf(T::class.java)
) { _, method, _ -> error("Appel inattendu : ${method.name}") } as T
