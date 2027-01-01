package com.neobank.mobile.core.ui

/** Libellés affichés à la place des codes de l'API. Les codes eux-mêmes restent inchangés dans les requêtes. */

fun transferTypeLabel(type: String): String = when (type) {
    "INTERNAL" -> "Interne"
    "SEPA" -> "SEPA"
    "INSTANT" -> "Instantané"
    else -> "Autre"
}

fun accountTypeLabel(type: String): String = when (type) {
    "CHECKING" -> "Compte courant"
    "SAVINGS" -> "Compte épargne"
    else -> "Compte"
}

fun transactionTypeLabel(type: String): String = when (type) {
    "DEPOSIT" -> "Dépôt"
    "WITHDRAWAL" -> "Retrait"
    "TRANSFER_DEBIT" -> "Virement envoyé"
    "TRANSFER_CREDIT" -> "Virement reçu"
    else -> "Opération"
}
