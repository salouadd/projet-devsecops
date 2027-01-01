package com.neobank.mobile.core.network

import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException

/**
 * Seul moyen de montrer une erreur au client. Le texte d'une exception ou d'une réponse du serveur n'est jamais
 * affiché : il est technique, souvent en anglais, et peut révéler des détails internes.
 */
object UserMessages {
    const val INSECURE_CONNECTION =
        "Connexion non sécurisée. Changez de réseau Wi-Fi ou désactivez votre VPN ou proxy, puis réessayez."
    const val NO_CONNECTION = "Connexion impossible. Vérifiez votre accès à Internet."
    const val GENERIC = "Une erreur est survenue. Réessayez plus tard."

    /** Textes écrits ici, choisis d'après le code de l'API (CONTRAT.md §8), jamais d'après son message. */
    private val BY_API_CODE = mapOf(
        "UNAUTHORIZED" to "Session expirée. Reconnectez-vous.",
        "FORBIDDEN" to "Vous n'avez pas accès à cette opération.",
        "NOT_FOUND" to "Élément introuvable.",
        "BAD_REQUEST" to "Demande refusée. Vérifiez les informations saisies.",
        "VALIDATION_ERROR" to "Demande refusée. Vérifiez les informations saisies.",
        "CONFLICT" to "Opération impossible : elle existe déjà ou n'est plus possible.",
        "EMAIL_ALREADY_EXISTS" to "Cette adresse e-mail est déjà utilisée.",
        "PAYLOAD_TOO_LARGE" to "Le fichier dépasse la taille maximale autorisée.",
        "UNSUPPORTED_MEDIA_TYPE" to "Le format du fichier n'est pas accepté.",
        "TOO_MANY_REQUESTS" to "Trop de tentatives. Réessayez dans une minute.",
        "SERVICE_UNAVAILABLE" to "Service momentanément indisponible. Réessayez plus tard.",
        "BAD_GATEWAY" to "Service momentanément indisponible. Réessayez plus tard.",
        "AI_CONSENT_REQUIRED" to "Votre consentement est nécessaire pour continuer.",
    )

    fun of(error: Throwable): String {
        if (error is ApiException) return BY_API_CODE[error.code] ?: GENERIC
        val chain = related(error)
        return when {
            // En premier : une connexion refusée pour raison de sécurité ne doit pas passer pour une simple coupure.
            chain.any { it is SSLException || it is CertificateException } -> INSECURE_CONNECTION
            chain.any { it is UnknownHostException || it is SocketException || it is InterruptedIOException } ->
                NO_CONNECTION
            else -> GENERIC
        }
    }

    /** L'erreur, ses causes, et les échecs des autres adresses essayées par OkHttp (suppressed). */
    private fun related(error: Throwable): Set<Throwable> {
        val seen = LinkedHashSet<Throwable>()
        fun visit(t: Throwable?) {
            if (t == null || !seen.add(t)) return
            visit(t.cause)
            t.suppressed.forEach(::visit)
        }
        visit(error)
        return seen
    }
}
