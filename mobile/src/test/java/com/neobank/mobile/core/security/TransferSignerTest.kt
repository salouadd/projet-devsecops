package com.neobank.mobile.core.security

import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigDecimal
import java.security.Signature

/** Téléphone non enregistré : tous les virements partent sans signature. */
object NoSigner : TransferSigner {
    override fun onLogin(userId: String) = Unit
    override fun onLogout() = Unit
    override fun begin(): Signature? = null
    override fun sign(authorized: Signature?, payload: String): DeviceSignature? = null
    override fun forget() = Unit
}

class TransferSignerTest {

    /** Même texte que DeviceServiceTest (payment-service) : les deux côtés doivent rester identiques. */
    @Test
    fun `texte signe - format exact attendu par le serveur`() = assertEquals(
        "v1\nINTERNAL\nk1\nFR7630006000\nDE893704\n25.00\nloyer",
        transferPayload("INTERNAL", "k1", "FR76 3000 6000", "de89 3704", BigDecimal("25"), "loyer")
    )

    @Test
    fun `beneficiaire - son identifiant est signe tel quel, motif absent = vide`() = assertEquals(
        "v1\nSEPA\nk1\nFR76\n0b1c-aa\n10.50\n",
        transferPayload("SEPA", "k1", "FR76", "0b1c-aa", BigDecimal("10.5"), null)
    )
}
