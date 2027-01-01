package com.neobank.mobile.feature.payments.data

import com.neobank.mobile.core.security.DeviceSignature
import com.neobank.mobile.core.security.SessionCache
import com.neobank.mobile.core.security.SessionManager
import com.neobank.mobile.core.security.transferPayload
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.math.BigDecimal
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PaymentsRepository @Inject constructor(
    private val apiService: PaymentsApiService,
    session: SessionManager
) {
    private val mutex = Mutex()
    private val beneficiaries = SessionCache<List<BeneficiaryDto>>(session)
    private val transfers = SessionCache<List<TransferDto>>(session)

    suspend fun getBeneficiaries(forceRefresh: Boolean = false): List<BeneficiaryDto> = mutex.withLock {
        beneficiaries.get()?.takeUnless { forceRefresh }?.let { return it }
        try {
            beneficiaries.load { apiService.getBeneficiaries() }
        } catch (e: Exception) {
            beneficiaries.get() ?: throw e
        }
    }

    suspend fun createBeneficiary(name: String, iban: String, bic: String?): BeneficiaryDto = mutex.withLock {
        val created = apiService.createBeneficiary(CreateBeneficiaryRequest(name, iban, bic))
        beneficiaries.clear()
        created
    }

    suspend fun createInternalTransfer(
        idempotencyKey: String,
        sourceIban: String,
        destinationIban: String,
        amount: BigDecimal,
        reference: String?,
        sign: (String) -> DeviceSignature? = { null }
    ): TransferDto {
        val req = InternalTransferRequest(sourceIban, destinationIban, amount, reference)
        val signed = sign(transferPayload("INTERNAL", idempotencyKey, sourceIban, destinationIban, amount, reference))
        val transfer = apiService.createInternalTransfer(idempotencyKey, req, signed?.deviceId, signed?.signature)
        transfers.clear()
        return transfer
    }

    suspend fun createSepaTransfer(
        idempotencyKey: String,
        sourceIban: String,
        beneficiaryId: String,
        amount: BigDecimal,
        reference: String?,
        sign: (String) -> DeviceSignature? = { null }
    ): TransferDto {
        val req = BeneficiaryTransferRequest(sourceIban, beneficiaryId, amount, reference)
        val signed = sign(transferPayload("SEPA", idempotencyKey, sourceIban, beneficiaryId, amount, reference))
        val transfer = apiService.createSepaTransfer(idempotencyKey, req, signed?.deviceId, signed?.signature)
        transfers.clear()
        return transfer
    }

    suspend fun createInstantTransfer(
        idempotencyKey: String,
        sourceIban: String,
        beneficiaryId: String,
        amount: BigDecimal,
        reference: String?,
        sign: (String) -> DeviceSignature? = { null }
    ): TransferDto {
        val req = BeneficiaryTransferRequest(sourceIban, beneficiaryId, amount, reference)
        val signed = sign(transferPayload("INSTANT", idempotencyKey, sourceIban, beneficiaryId, amount, reference))
        val transfer = apiService.createInstantTransfer(idempotencyKey, req, signed?.deviceId, signed?.signature)
        transfers.clear()
        return transfer
    }

    suspend fun getTransfers(forceRefresh: Boolean = false): List<TransferDto> = mutex.withLock {
        transfers.get()?.takeUnless { forceRefresh }?.let { return it }
        try {
            transfers.load { apiService.getTransfers() }
        } catch (e: Exception) {
            transfers.get() ?: throw e
        }
    }

    suspend fun getTransfer(id: String): TransferDto {
        return apiService.getTransfer(id)
    }
}
