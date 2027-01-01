package com.neobank.mobile.core.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.neobank.mobile.feature.payments.data.EnrollDeviceRequest
import com.neobank.mobile.feature.payments.data.PaymentsApiService
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Clé privée créée DANS l'Android Keystore : elle n'en sort jamais, et ne sert qu'après l'empreinte, le visage ou le
 * code du téléphone. Une clé par client, car plusieurs personnes peuvent utiliser le même téléphone.
 */
@Singleton
class DeviceSigner @Inject constructor(
    @ApplicationContext context: Context,
    private val payments: PaymentsApiService
) : TransferSigner {

    private val prefs = context.getSharedPreferences("device_signer", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var userId: String? = null

    override fun onLogin(userId: String) {
        this.userId = userId
        // En arrière-plan : un échec (hors ligne, pas de verrouillage d'écran) ne doit pas gêner la connexion
        scope.launch {
            runCatching {
                if (prefs.getString(userId, null) != null && privateKey(userId) != null) return@launch
                val name = "${Build.MANUFACTURER} ${Build.MODEL}".take(80)
                val device = payments.enrollDevice(EnrollDeviceRequest(createKey(userId), name))
                prefs.edit().putString(userId, device.id).apply()
            }
        }
    }

    override fun onLogout() {
        userId = null
    }

    override fun begin(): Signature? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null   // clé débloquée 10 s après l'authentification
        return usable { newSignature(it) }
    }

    override fun sign(authorized: Signature?, payload: String): DeviceSignature? = usable { user ->
        val signature = authorized ?: newSignature(user)
        signature?.let {
            it.update(payload.toByteArray(Charsets.UTF_8))
            DeviceSignature(prefs.getString(user, null)!!, Base64.encodeToString(it.sign(), Base64.NO_WRAP))
        }
    }

    override fun forget() {
        userId?.let(::forget)
    }

    /** Null si le téléphone n'est pas enregistré, ou si la clé est devenue inutilisable (verrouillage d'écran retiré). */
    private fun <T> usable(action: (String) -> T?): T? {
        val user = userId ?: return null
        if (prefs.getString(user, null) == null) return null
        return try {
            action(user)
        } catch (_: android.security.keystore.KeyPermanentlyInvalidatedException) {
            forget(user)
            null
        } catch (_: java.security.GeneralSecurityException) {
            null
        }
    }

    private fun forget(user: String) {
        prefs.edit().remove(user).apply()
        runCatching { keyStore().deleteEntry(alias(user)) }
    }

    private fun newSignature(user: String): Signature? = privateKey(user)?.let { key ->
        Signature.getInstance("SHA256withECDSA").apply { initSign(key) }
    }

    private fun createKey(user: String): String {
        val spec = KeyGenParameterSpec.Builder(alias(user), KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setUserAuthenticationRequired(true)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    // 0 seconde : une authentification pour CHAQUE signature
                    setUserAuthenticationParameters(
                        0, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL
                    )
                } else {
                    @Suppress("DEPRECATION")
                    setUserAuthenticationValidityDurationSeconds(10)
                }
            }
            .build()
        val keys = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE)
            .apply { initialize(spec) }
            .generateKeyPair()
        return Base64.encodeToString(keys.public.encoded, Base64.NO_WRAP)
    }

    private fun privateKey(user: String) = keyStore().getKey(alias(user), null) as? PrivateKey

    private fun keyStore() = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun alias(user: String) = "transfer-signing-$user"

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
    }
}

@Module
@InstallIn(SingletonComponent::class)
object TransferSignerModule {
    @Provides
    fun provideTransferSigner(signer: DeviceSigner): TransferSigner = signer
}
