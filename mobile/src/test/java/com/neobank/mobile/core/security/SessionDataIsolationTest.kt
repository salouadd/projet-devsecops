package com.neobank.mobile.core.security

import com.neobank.mobile.feature.accounts.data.AccountDto
import com.neobank.mobile.feature.accounts.data.AccountsApiService
import com.neobank.mobile.feature.accounts.data.AccountsRepository
import com.neobank.mobile.feature.accounts.data.DashboardDto
import com.neobank.mobile.feature.payments.data.BeneficiaryDto
import com.neobank.mobile.feature.payments.data.PaymentsApiService
import com.neobank.mobile.feature.payments.data.PaymentsRepository
import com.neobank.mobile.feature.payments.data.TransferDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.lang.reflect.Proxy

/** Deux clients sur le même téléphone : le second ne voit jamais les données du premier. */
class SessionDataIsolationTest {
    private val session = SessionManager().apply { saveToken("jwt-alice", 900) }
    private var offline = false
    private fun <T> answer(value: T): T = if (offline) throw IOException("hors ligne") else value

    private inline fun <reified T> unused(): T = Proxy.newProxyInstance(
        T::class.java.classLoader, arrayOf(T::class.java)
    ) { _, method, _ -> error("Appel inattendu : ${method.name}") } as T

    private val aliceAccounts = emptyList<AccountDto>()
    private val dashboard = DashboardDto("a-1")
    private val accountsApi = object : AccountsApiService by unused<AccountsApiService>() {
        override suspend fun getMyAccounts() = answer(aliceAccounts)
        override suspend fun getDashboard(accountId: String) = answer(dashboard)
    }
    private val paymentsApi = object : PaymentsApiService by unused<PaymentsApiService>() {
        override suspend fun getBeneficiaries() = answer(emptyList<BeneficiaryDto>())
        override suspend fun getTransfers() = answer(emptyList<TransferDto>())
    }

    private fun closedBy(close: () -> Unit) = runBlocking {
        val accounts = AccountsRepository(accountsApi, session)
        val payments = PaymentsRepository(paymentsApi, session)
        val reads = listOf<suspend () -> Any>(
            { accounts.getMyAccounts() }, { accounts.getDashboard("a-1") },
            { payments.getBeneficiaries() }, { payments.getTransfers() })
        reads.forEach { it() }
        offline = true
        reads.forEach { it() }   // même session : les données restent lisibles hors ligne

        close()
        assertNull(accounts.lastSyncTimestamp)
        session.saveToken("jwt-bob", 900)

        reads.forEach { assertTrue(runCatching { it() }.exceptionOrNull() is IOException) }
    }

    @Test
    fun `deconnexion - tout est efface`() = closedBy { session.takeTokenAndClear() }

    @Test
    fun `expiration ou verrouillage - tout est efface`() = closedBy { session.expireSession() }

    @Test
    fun `reponse arrivee apres la deconnexion - pas gardee pour le client suivant`() = runBlocking {
        val cache = SessionCache<String>(session)
        val network = CompletableDeferred<String>()
        val slow = async { cache.load { network.await() } }
        yield()
        session.takeTokenAndClear()
        session.saveToken("jwt-bob", 900)
        network.complete("comptes d'Alice")
        assertEquals("comptes d'Alice", slow.await())
        assertNull(cache.get())
    }

    @Test
    fun `meme session - la valeur est gardee`() = runBlocking {
        val cache = SessionCache<Any>(session)
        val value = Any()
        cache.load { value }
        assertSame(value, cache.get())
    }
}
