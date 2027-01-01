package com.neobank.mobile.feature.payments

import com.neobank.mobile.core.network.ApiError
import com.neobank.mobile.core.network.ApiException
import com.neobank.mobile.feature.payments.ui.isValidIban
import com.neobank.mobile.feature.payments.ui.mapPaymentError
import org.junit.Assert.*
import org.junit.Test

class PaymentUtilsTest {

    private fun apiError(code: String) = ApiException(409, ApiError(code, "raw server text"))

    @Test
    fun testIsValidIban() {
        assertTrue(isValidIban("FR76300020001234567890123"))
        assertTrue(isValidIban("ma640111112222333344445555"))
        assertFalse(isValidIban("INVALID"))
        assertFalse(isValidIban("12345"))
    }

    @Test
    fun testMapPaymentError() {
        assertEquals("Fonds insuffisants sur le compte source pour effectuer ce virement.", mapPaymentError(apiError("INSUFFICIENT_FUNDS")))
        assertEquals("Le compte source ou le destinataire n'est pas actif.", mapPaymentError(apiError("ACCOUNT_NOT_ACTIVE")))
        assertEquals("Incompatibilité de devises entre les comptes.", mapPaymentError(apiError("CURRENCY_MISMATCH")))
        assertEquals("Règle métier non respectée (montant max dépassé: SEPA ≤ 10 000 €, Instantané ≤ 5 000 €).", mapPaymentError(apiError("BUSINESS_RULE")))
    }
}
