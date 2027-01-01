package com.neobank.mobile.feature.update

import com.neobank.mobile.feature.update.util.ApkIdentity
import com.neobank.mobile.feature.update.util.ApkIdentityReader
import com.neobank.mobile.feature.update.util.ApkVerifier
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class ApkVerifierTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var apk: File
    private lateinit var sha256: String

    private val installed = ApkIdentity("com.neobank.mobile", 107, setOf("aa11"))
    private val update = installed.copy(versionCode = 108)

    @Before
    fun setUp() {
        apk = folder.newFile("update.apk").apply { writeText("contenu de l'APK") }
        sha256 = MessageDigest.getInstance("SHA-256").digest(apk.readBytes()).joinToString("") { "%02x".format(it) }
    }

    private fun verifier(installedApp: () -> ApkIdentity? = { installed }, archive: () -> ApkIdentity?) =
        ApkVerifier(object : ApkIdentityReader {
            override fun installedApp() = installedApp()
            override fun archive(apkFile: File) = archive()
        })

    private fun assertRefused(
        reason: String,
        installedApp: ApkIdentity? = installed,
        expectedSha256: String? = sha256,
        header: String? = sha256,
        archive: () -> ApkIdentity? = { update },
    ) {
        val e = assertThrows(SecurityException::class.java) {
            verifier({ installedApp }, archive).verify(apk, expectedSha256, header)
        }
        assertTrue("Motif inattendu : ${e.message}", e.message!!.contains(reason))
        assertFalse("Le fichier refusé doit être supprimé", apk.exists())
    }

    @Test
    fun `APK valide - accepte et conserve`() {
        verifier { update }.verify(apk, sha256, sha256.uppercase())
        assertTrue(apk.exists())
    }

    @Test
    fun `mauvais package - refuse`() =
        assertRefused("n'est pas l'application") { update.copy(packageName = "com.pirate.tadbir") }

    @Test
    fun `mauvais certificat - refuse`() =
        assertRefused("certificat") { update.copy(signerSha256 = setOf("bb22")) }

    @Test
    fun `certificat supplementaire - refuse`() =
        assertRefused("certificat") { update.copy(signerSha256 = setOf("aa11", "bb22")) }

    @Test
    fun `version egale - refuse`() = assertRefused("non supérieure") { update.copy(versionCode = 107) }

    @Test
    fun `version inferieure - refuse`() = assertRefused("non supérieure") { update.copy(versionCode = 106) }

    @Test
    fun `APK corrompu, Android ne lit rien - refuse`() = assertRefused("illisible") { null }

    @Test
    fun `APK corrompu, la lecture echoue - refuse`() = assertRefused("illisible") { throw IOException("zip invalide") }

    @Test
    fun `package illisible des deux cotes - refuse`() =
        assertRefused("n'est pas l'application", installed.copy(packageName = null)) { update.copy(packageName = null) }

    @Test
    fun `certificats nuls des deux cotes - refuse`() =
        assertRefused("certificat", installed.copy(signerSha256 = null)) { update.copy(signerSha256 = null) }

    @Test
    fun `certificats vides des deux cotes - refuse`() =
        assertRefused("certificat", installed.copy(signerSha256 = emptySet())) { update.copy(signerSha256 = emptySet()) }

    @Test
    fun `version du fichier illisible - refuse`() =
        assertRefused("version du fichier illisible") { update.copy(versionCode = null) }

    @Test
    fun `version installee illisible - refuse`() =
        assertRefused("version installée illisible", installed.copy(versionCode = null))

    @Test
    fun `application installee illisible - refuse`() =
        assertRefused("application installée illisible", installedApp = null)

    @Test
    fun `SHA-256 different de la fiche - refuse`() =
        assertRefused("latest release record", expectedSha256 = "0".repeat(64))

    @Test
    fun `SHA-256 different de l'en-tete - refuse`() =
        assertRefused("X-Checksum-SHA256", header = "0".repeat(64))

    @Test
    fun `SHA-256 absent de la fiche - refuse`() = assertRefused("absente", expectedSha256 = null)

    @Test
    fun `SHA-256 absent de l'en-tete - refuse`() = assertRefused("absente", header = " ")
}
