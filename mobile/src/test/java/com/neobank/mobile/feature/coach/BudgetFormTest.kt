package com.neobank.mobile.feature.coach

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class BudgetFormTest {

    @Test
    fun `seuls les montants saisis par le client sont envoyes`() = assertEquals(
        ExpensesInput.Valid(mapOf("LOGEMENT" to BigDecimal("2500"), "TRANSPORT" to BigDecimal("310.50"))),
        parseExpenses(mapOf("LOGEMENT" to "2500", "ALIMENTATION" to "", "TRANSPORT" to " 310,50 "))
    )

    @Test
    fun `saisie fausse - refusee avec le nom de la categorie`() {
        for (wrong in listOf("abc", "-5", "1.234", "1e5", "1000000.01")) {
            val result = parseExpenses(mapOf("SANTE" to wrong))
            assertTrue(wrong, (result as ExpensesInput.Invalid).message.startsWith("Santé"))
        }
    }

    @Test
    fun `rien ou seulement des zeros - refuse`() {
        assertTrue(parseExpenses(emptyMap()) is ExpensesInput.Invalid)
        assertTrue(parseExpenses(mapOf("LOGEMENT" to "0")) is ExpensesInput.Invalid)
    }

    @Test
    fun `montant - virgule ou point, deux decimales au plus`() {
        assertEquals(BigDecimal("12.5"), parseAmount("12,5"))
        assertNull(parseAmount("12,555"))
        assertNull(parseAmount(""))
    }
}
