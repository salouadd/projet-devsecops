package com.neobank.mobile.feature.auth

import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST

interface AuthApiService {
    @POST("api/users/login")
    suspend fun login(@Body request: LoginRequest): LoginResponse

    @POST("api/users/register")
    suspend fun register(@Body request: RegisterRequest): UserDto

    /** Révoque ce jeton côté serveur. Passé explicitement : la session locale est déjà effacée. */
    @POST("api/users/logout")
    suspend fun logout(@Header("Authorization") bearer: String)

    @GET("api/users/me")
    suspend fun getMe(): UserDto
}
