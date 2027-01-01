package com.neobank.mobile.core.security

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SessionManager @Inject constructor() {
    private var token: String? = null
    private var tokenExpiresAt: Long = 0L

    private val _sessionExpired = MutableStateFlow(false)
    val sessionExpired: StateFlow<Boolean> = _sessionExpired.asStateFlow()

    /** Change à chaque ouverture ou fermeture de session. */
    @Volatile
    var sessionNumber = 0
        private set

    private val sessionChangeListeners = CopyOnWriteArrayList<() -> Unit>()

    /** Appelé à chaque ouverture ou fermeture de session, pour effacer les données du client précédent. */
    fun onSessionChange(listener: () -> Unit) {
        sessionChangeListeners += listener
    }

    private fun sessionChanged() {
        synchronized(this) { sessionNumber++ }
        sessionChangeListeners.forEach { it() }
    }

    private var onSessionExpiredListener: (() -> Unit)? = null

    fun setOnSessionExpiredListener(listener: () -> Unit) {
        onSessionExpiredListener = listener
    }

    fun saveToken(newToken: String, expiresInSeconds: Long) {
        sessionChanged()
        token = newToken
        tokenExpiresAt = System.currentTimeMillis() + (expiresInSeconds * 1000)
        _sessionExpired.value = false
    }

    fun getToken(): String? {
        if (isExpired()) {
            expireSession()
            return null
        }
        return token
    }

    fun isExpired(): Boolean {
        if (token == null) return true
        return System.currentTimeMillis() >= tokenExpiresAt
    }

    fun expireSession() {
        token = null
        tokenExpiresAt = 0L
        sessionChanged()
        _sessionExpired.value = true
        onSessionExpiredListener?.invoke()
    }

    /** Déconnexion demandée : rend le jeton encore valide (à révoquer), ou null, et ferme la session. */
    fun takeTokenAndClear(): String? {
        val current = token.takeUnless { isExpired() }
        clearSession()
        return current
    }

    fun clearSession() {
        token = null
        tokenExpiresAt = 0L
        sessionChanged()
        _sessionExpired.value = false
    }
}
