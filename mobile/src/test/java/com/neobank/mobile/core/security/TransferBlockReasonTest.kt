package com.neobank.mobile.core.security

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferBlockReasonTest {

    private val rooted = setOf(IntegrityFinding.SU_BINARY)

    @Test
    fun `appareil sain et verrouille - pas d'avertissement`() {
        assertNull(transferBlockReason(IntegrityReport(emptySet(), enforce = true), hasScreenLock = true))
    }

    @Test
    fun `appareil roote - averti meme avec un verrouillage`() {
        val reason = transferBlockReason(IntegrityReport(rooted, enforce = true), hasScreenLock = true)
        assertTrue(reason!!.contains("rooté"))
    }

    @Test
    fun `pas de verrouillage d'ecran - averti`() {
        val reason = transferBlockReason(IntegrityReport.CLEAN, hasScreenLock = false)
        assertTrue(reason!!.contains("verrouillage d'écran"))
    }

    @Test
    fun `version debug sur emulateur - pas bloquee, comme le controle a la confirmation`() {
        assertNull(transferBlockReason(IntegrityReport(rooted, enforce = false), hasScreenLock = true))
    }
}
