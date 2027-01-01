package com.neobank.mobile.feature.payments.data

import retrofit2.http.*

interface PaymentsApiService {

    @GET("api/payments/beneficiaries")
    suspend fun getBeneficiaries(): List<BeneficiaryDto>

    @POST("api/payments/beneficiaries")
    suspend fun createBeneficiary(
        @Body request: CreateBeneficiaryRequest
    ): BeneficiaryDto

    @POST("api/payments/transfers/internal")
    suspend fun createInternalTransfer(
        @Header("Idempotency-Key") idempotencyKey: String,
        @Body request: InternalTransferRequest,
        @Header("X-Device-Id") deviceId: String?,
        @Header("X-Device-Signature") signature: String?
    ): TransferDto

    @POST("api/payments/transfers/sepa")
    suspend fun createSepaTransfer(
        @Header("Idempotency-Key") idempotencyKey: String,
        @Body request: BeneficiaryTransferRequest,
        @Header("X-Device-Id") deviceId: String?,
        @Header("X-Device-Signature") signature: String?
    ): TransferDto

    @POST("api/payments/transfers/instant")
    suspend fun createInstantTransfer(
        @Header("Idempotency-Key") idempotencyKey: String,
        @Body request: BeneficiaryTransferRequest,
        @Header("X-Device-Id") deviceId: String?,
        @Header("X-Device-Signature") signature: String?
    ): TransferDto

    @GET("api/payments/transfers")
    suspend fun getTransfers(): List<TransferDto>

    @GET("api/payments/transfers/{id}")
    suspend fun getTransfer(
        @Path("id") id: String
    ): TransferDto

    /** Enregistre la clé publique de ce téléphone (connexion de moins de 5 minutes exigée). */
    @POST("api/payments/devices")
    suspend fun enrollDevice(@Body request: EnrollDeviceRequest): DeviceDto
}
