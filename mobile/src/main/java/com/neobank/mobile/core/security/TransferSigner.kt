package com.neobank.mobile.core.security

import java.math.BigDecimal
import java.math.RoundingMode
import java.security.Signature

/** En-têtes X-Device-Id et X-Device-Signature d'un virement. */
data class DeviceSignature(val deviceId: String, val signature: String)

/**
 * Signature des virements par ce téléphone. Sans elle, l'empreinte ne serait vérifiée que par l'application, et un
 * programme appelant l'API directement s'en passerait. Ici, c'est le serveur qui vérifie.
 */
interface TransferSigner {
    /** Après une connexion réussie : enregistre la clé publique de ce téléphone si ce n'est pas déjà fait. */
    fun onLogin(userId: String)

    fun onLogout()

    /** Signature à faire débloquer par l'empreinte (Android 11+), ou null si elle se fait juste après (ou jamais). */
    fun begin(): Signature?

    /**
     * Signe après l'authentification. Null si ce téléphone n'est pas enregistré ou si sa clé est inutilisable :
     * le virement part alors non signé, et c'est le serveur qui applique son plafond.
     */
    fun sign(authorized: Signature?, payload: String): DeviceSignature?

    /** Le serveur ne reconnaît plus ce téléphone : il sera enregistré à nouveau à la prochaine connexion. */
    fun forget()
}

/**
 * Texte exact signé. Le serveur reconstruit le même (TransferSignature.java, payment-service) à partir du virement
 * reçu : toute différence, même d'un centime, rend la signature invalide.
 *
 * @param destination IBAN du destinataire (virement interne) ou identifiant du bénéficiaire (SEPA, instantané)
 */
fun transferPayload(
    type: String, idempotencyKey: String, sourceIban: String, destination: String, amount: BigDecimal, reference: String?
): String = listOf(
    "v1", type, idempotencyKey, normalizeIban(sourceIban),
    if (type == "INTERNAL") normalizeIban(destination) else destination,
    amount.setScale(2, RoundingMode.UNNECESSARY).toPlainString(),
    reference.orEmpty()
).joinToString("\n")

private fun normalizeIban(iban: String) = iban.replace("\\s".toRegex(), "").uppercase()
