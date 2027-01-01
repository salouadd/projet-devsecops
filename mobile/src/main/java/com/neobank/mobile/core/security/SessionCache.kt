package com.neobank.mobile.core.security

/**
 * Donnée d'un client gardée en mémoire, le temps de sa session seulement. Elle est effacée dès que la session
 * se ferme (déconnexion, expiration, verrouillage) : le client suivant sur le même téléphone ne la voit jamais.
 */
class SessionCache<T : Any>(private val session: SessionManager) {
    private var value: T? = null

    init {
        session.onSessionChange(::clear)
    }

    @Synchronized
    fun get(): T? = value

    @Synchronized
    fun clear() {
        value = null
    }

    /** Charge et garde la valeur, sauf si la session a changé pendant l'appel : elle est à l'ancien client. */
    suspend fun load(fetch: suspend () -> T): T {
        val startedIn = session.sessionNumber
        val loaded = fetch()
        synchronized(this) { if (session.sessionNumber == startedIn) value = loaded }
        return loaded
    }
}
