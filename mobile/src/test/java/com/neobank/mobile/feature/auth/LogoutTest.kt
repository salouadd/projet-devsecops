package com.neobank.mobile.feature.auth

import com.neobank.mobile.core.security.NoSigner
import com.neobank.mobile.core.security.SessionManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class LogoutTest {
    @Test
    fun `deconnexion - session fermee tout de suite et jeton revoque par le serveur`() {
        val revoked = CompletableFuture<String>()
        val base = Proxy.newProxyInstance(
            AuthApiService::class.java.classLoader, arrayOf(AuthApiService::class.java)
        ) { _, method, _ -> error("Appel inattendu : ${method.name}") } as AuthApiService
        val api = object : AuthApiService by base {
            override suspend fun logout(bearer: String) { revoked.complete(bearer) }
        }
        val session = SessionManager().apply { saveToken("jwt-1", 900) }

        AuthRepository(api, session, NoSigner).logout()

        assertTrue(session.isExpired())
        assertFalse(session.sessionExpired.value)   // demandée par le client : pas de message « session expirée »
        assertEquals("Bearer jwt-1", revoked.get(5, TimeUnit.SECONDS))
    }
}
