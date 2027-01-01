package com.neobank.mobile.feature.update.util

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject

/** Identité d'un APK. Une valeur nulle ou vide signifie « illisible » et entraîne un refus. */
data class ApkIdentity(
    val packageName: String?,
    val versionCode: Long?,
    val signerSha256: Set<String>?,
)

/** Lecture des APK, séparée des règles pour pouvoir tester celles-ci sans Android. */
interface ApkIdentityReader {
    fun installedApp(): ApkIdentity?
    fun archive(apkFile: File): ApkIdentity?
}

class AndroidApkIdentityReader @Inject constructor(
    @ApplicationContext private val context: Context
) : ApkIdentityReader {

    override fun installedApp(): ApkIdentity? =
        context.packageManager.getPackageInfo(context.packageName, signatureFlags())?.toIdentity()

    override fun archive(apkFile: File): ApkIdentity? =
        context.packageManager.getPackageArchiveInfo(apkFile.path, signatureFlags())?.toIdentity()

    // API 28+ : GET_SIGNATURES est ajouté car, sur certaines versions d'Android, getPackageArchiveInfo ne lit
    // les certificats d'un fichier APK que si cet ancien drapeau est présent. Seul signingInfo est ensuite utilisé.
    @Suppress("DEPRECATION")
    private fun signatureFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        } else {
            PackageManager.GET_SIGNATURES
        }

    @Suppress("DEPRECATION")
    private fun PackageInfo.toIdentity(): ApkIdentity =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ApkIdentity(packageName, longVersionCode, signingInfo?.apkContentsSigners.toSha256())
        } else {
            ApkIdentity(packageName, versionCode.toLong(), signatures.toSha256())
        }

    private fun Array<Signature>?.toSha256(): Set<String>? =
        this?.map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).toHex() }?.toSet()
}

/**
 * Contrôles faits avant de proposer une mise à jour : SHA-256, puis même package, même certificat que
 * l'application installée et versionCode strictement supérieur. Le SHA-256 vient du même serveur que l'APK :
 * seul le certificat protège si ce serveur est compromis. Au moindre doute, refus et suppression du fichier.
 */
class ApkVerifier @Inject constructor(private val reader: ApkIdentityReader) {

    fun verify(apkFile: File, expectedSha256: String?, headerChecksum: String?) {
        try {
            checkSha256(apkFile, expectedSha256, headerChecksum)
            checkIdentity(apkFile)
        } catch (e: Exception) {
            apkFile.delete()
            throw e as? SecurityException
                ?: SecurityException("Mise à jour refusée : fichier APK illisible.", e)
        }
    }

    private fun checkSha256(apkFile: File, expectedSha256: String?, headerChecksum: String?) {
        if (expectedSha256.isNullOrBlank() || headerChecksum.isNullOrBlank()) {
            refuse("empreinte SHA-256 absente")
        }
        val computedHash = computeSha256(apkFile)
        if (!computedHash.equals(expectedSha256, ignoreCase = true)) {
            throw SecurityException("SHA-256 checksum mismatch with latest release record! Expected: $expectedSha256, Computed: $computedHash")
        }
        if (!computedHash.equals(headerChecksum, ignoreCase = true)) {
            throw SecurityException("SHA-256 checksum mismatch with X-Checksum-SHA256 header! Expected: $headerChecksum, Computed: $computedHash")
        }
    }

    private fun checkIdentity(apkFile: File) {
        val installed = reader.installedApp() ?: refuse("application installée illisible")
        val candidate = reader.archive(apkFile) ?: refuse("fichier APK illisible")

        val installedPackage = installed.packageName
        if (installedPackage.isNullOrBlank() || candidate.packageName != installedPackage) {
            refuse("ce fichier n'est pas l'application Tadbir")
        }

        val installedSigners = installed.signerSha256
        if (installedSigners.isNullOrEmpty() || candidate.signerSha256 != installedSigners) {
            refuse("certificat de signature différent ou illisible")
        }

        val installedVersion = installed.versionCode ?: refuse("version installée illisible")
        val candidateVersion = candidate.versionCode ?: refuse("version du fichier illisible")
        if (candidateVersion <= installedVersion) {
            refuse("version $candidateVersion non supérieure à la version installée ($installedVersion)")
        }
    }

    private fun refuse(reason: String): Nothing = throw SecurityException("Mise à jour refusée : $reason.")

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { fis ->
            val buffer = ByteArray(8192)
            var bytesRead: Int
            while (fis.read(buffer).also { bytesRead = it } != -1) {
                digest.update(buffer, 0, bytesRead)
            }
        }
        return digest.digest().toHex()
    }
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
