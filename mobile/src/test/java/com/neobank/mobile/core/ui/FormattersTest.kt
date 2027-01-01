package com.neobank.mobile.core.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.math.BigDecimal

class FormattersTest {

    /** Le séparateur de milliers français est une espace insécable, différente selon la version de Java. */
    private fun format(amount: String, currency: String?) =
        formatCurrency(BigDecimal(amount), currency).replace('\u00A0', ' ').replace('\u202F', ' ')

    @Test
    fun `une seule devise, celle du compte`() {
        assertEquals("10,00 MAD", format("10", "MAD"))
        assertEquals("10,00 EUR", format("10", "EUR"))
        assertEquals("10,00 USD", format("10", "USD"))
    }

    @Test
    fun `aucun symbole euro ajoute au code de la devise`() {
        listOf("MAD", "EUR", "USD").forEach { assertFalse(format("10.00", it).contains("€")) }
    }

    @Test
    fun `deux decimales et milliers separes`() {
        assertEquals("0,00 MAD", format("0", "MAD"))
        assertEquals("0,01 MAD", format("0.01", "MAD"))
        assertEquals("1 234,50 MAD", format("1234.5", "MAD"))
        assertEquals("1 234 567,89 EUR", format("1234567.89", "EUR"))
        assertEquals("-50,00 MAD", format("-50", "MAD"))
    }

    @Test
    fun `montant de 17 chiffres sans perte de precision`() {
        assertEquals("12 345 678 901 234 567,89 MAD", format("12345678901234567.89", "MAD"))
    }

    @Test
    fun `devise inconnue - le nombre seul, sans devise supposee`() {
        assertEquals("10,00", format("10", null))
        assertEquals("10,00", format("10", ""))
    }

    @Test
    fun `IBAN groupe par quatre`() {
        assertEquals("FR76 3000 6000 0112 3456 7890 189", formatIban("FR7630006000011234567890189"))
        assertEquals("FR76 3000 6000 0112 3456 7890 189", formatIban("fr76 30006000 011234567890189"))
        assertEquals("", formatIban(""))
    }

    @Test
    fun `types en francais, jamais le code brut`() {
        assertEquals(listOf("Interne", "SEPA", "Instantané", "Autre"),
            listOf("INTERNAL", "SEPA", "INSTANT", "NOUVEAU").map(::transferTypeLabel))
        assertEquals(listOf("Compte courant", "Compte épargne", "Compte"),
            listOf("CHECKING", "SAVINGS", "NOUVEAU").map(::accountTypeLabel))
        assertEquals(listOf("Dépôt", "Retrait", "Virement envoyé", "Virement reçu", "Opération"),
            listOf("DEPOSIT", "WITHDRAWAL", "TRANSFER_DEBIT", "TRANSFER_CREDIT", "NOUVEAU").map(::transactionTypeLabel))
    }
}
