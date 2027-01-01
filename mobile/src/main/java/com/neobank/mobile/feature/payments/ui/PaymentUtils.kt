package com.neobank.mobile.feature.payments.ui

import com.neobank.mobile.core.network.ApiException
import com.neobank.mobile.core.network.UserMessages

fun isValidIban(iban: String): Boolean {
    val cleaned = iban.replace("\\s".toRegex(), "").uppercase()
    val ibanRegex = "^[A-Z]{2}\\d{2}[A-Za-z0-9]{1,30}$".toRegex()
    return cleaned.matches(ibanRegex)
}

fun mapPaymentError(error: Throwable): String {
    return when ((error as? ApiException)?.code) {
        "INSUFFICIENT_FUNDS" -> "Fonds insuffisants sur le compte source pour effectuer ce virement."
        "ACCOUNT_NOT_ACTIVE" -> "Le compte source ou le destinataire n'est pas actif."
        "CURRENCY_MISMATCH" -> "Incompatibilité de devises entre les comptes."
        "BUSINESS_RULE" -> "Règle métier non respectée (montant max dépassé: SEPA ≤ 10 000 €, Instantané ≤ 5 000 €)."
        "IDEMPOTENCY_CONFLICT" -> "Conflit d'idempotence : ce virement a déjà été soumis."
        "DEVICE_SIGNATURE_INVALID" -> "Ce téléphone n'est plus reconnu : déconnectez-vous puis reconnectez-vous."
        "DEVICE_SIGNATURE_REQUIRED" ->
            "Plafond atteint pour les virements sans signature. Activez un verrouillage d'écran, puis reconnectez-vous."
        else -> UserMessages.of(error)
    }
}
