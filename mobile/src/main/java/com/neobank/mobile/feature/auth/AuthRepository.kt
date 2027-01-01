package com.neobank.mobile.feature.auth

import com.neobank.mobile.core.security.SessionManager
import com.neobank.mobile.core.security.TransferSigner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthRepository @Inject constructor(
    private val authApiService: AuthApiService,
    private val sessionManager: SessionManager,
    private val transferSigner: TransferSigner
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun login(email: String, password: String): UserDto {
        val response = authApiService.login(LoginRequest(email, password))
        sessionManager.saveToken(response.accessToken, response.expiresIn)
        return authApiService.getMe().also { transferSigner.onLogin(it.id) }
    }

    suspend fun register(
        email: String,
        password: String,
        firstName: String,
        lastName: String,
        dateOfBirth: String?,
        address: String?,
        phoneNumber: String?
    ): UserDto {
        return authApiService.register(
            RegisterRequest(
                email = email,
                password = password,
                firstName = firstName,
                lastName = lastName,
                dateOfBirth = dateOfBirth.takeIf { !it.isNullOrBlank() },
                address = address.takeIf { !it.isNullOrBlank() },
                phoneNumber = phoneNumber.takeIf { !it.isNullOrBlank() }
            )
        )
    }

    suspend fun getMe(): UserDto {
        return authApiService.getMe()
    }

    /** Ferme la session tout de suite, puis révoque le jeton côté serveur sans faire attendre (même hors ligne). */
    fun logout() {
        val token = sessionManager.takeTokenAndClear()
        transferSigner.onLogout()
        if (token != null) scope.launch { runCatching { authApiService.logout("Bearer $token") } }
    }
}
