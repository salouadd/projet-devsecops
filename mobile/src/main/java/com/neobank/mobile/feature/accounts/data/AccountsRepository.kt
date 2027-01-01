package com.neobank.mobile.feature.accounts.data

import com.neobank.mobile.core.security.SessionCache
import com.neobank.mobile.core.security.SessionManager
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AccountsRepository @Inject constructor(
    private val accountsApiService: AccountsApiService,
    session: SessionManager
) {
    private val mutex = Mutex()
    private val accounts = SessionCache<List<AccountDto>>(session)
    private val dashboards = SessionCache<Map<String, DashboardDto>>(session)
    private val lastSync = SessionCache<Long>(session)
    val lastSyncTimestamp: Long? get() = lastSync.get()

    suspend fun getMyAccounts(forceRefresh: Boolean = false): List<AccountDto> = mutex.withLock {
        accounts.get()?.takeUnless { forceRefresh }?.let { return it }
        try {
            accounts.load { accountsApiService.getMyAccounts() }.also { synced() }
        } catch (e: Exception) {
            accounts.get() ?: throw e
        }
    }

    suspend fun getBalance(accountId: String): BalanceDto {
        return accountsApiService.getBalance(accountId)
    }

    suspend fun getDashboard(accountId: String, forceRefresh: Boolean = false): DashboardDto = mutex.withLock {
        dashboards.get()?.get(accountId)?.takeUnless { forceRefresh }?.let { return it }
        try {
            dashboards.load {
                val known = dashboards.get().orEmpty()
                known + (accountId to accountsApiService.getDashboard(accountId))
            }.getValue(accountId).also { synced() }
        } catch (e: Exception) {
            dashboards.get()?.get(accountId) ?: throw e
        }
    }

    private suspend fun synced() {
        lastSync.load { System.currentTimeMillis() }
    }

    suspend fun getTransactions(
        accountId: String,
        page: Int,
        size: Int,
        type: String? = null,
        from: String? = null,
        to: String? = null
    ): SpringPageDto<TransactionDto> {
        return accountsApiService.getTransactions(accountId, page, size, type, from, to)
    }

    /** Les soldes viennent de changer : la prochaine lecture repart du serveur. */
    fun clearCache() {
        accounts.clear()
        dashboards.clear()
        lastSync.clear()
    }
}
