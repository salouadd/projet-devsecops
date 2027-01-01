package com.neobank.mobile.feature.coach

import java.math.BigDecimal

/** Version du texte de consentement affiché, la même que sur le site (frontend/src/features/coach/privacy.ts). */
const val PRIVACY_POLICY_VERSION = "2027-01"

/** Catégories connues du coach : code envoyé au serveur -> texte affiché. */
val EXPENSE_CATEGORIES = linkedMapOf(
    "LOGEMENT" to "Logement",
    "ALIMENTATION" to "Alimentation",
    "TRANSPORT" to "Transport",
    "LOISIRS" to "Loisirs",
    "RESTAURATION_LIVRAISONS" to "Restaurants et livraisons",
    "STREAMING_ABONNEMENTS" to "Streaming et abonnements",
    "SHOPPING" to "Shopping",
    "SANTE" to "Santé",
    "AUTRE" to "Autre",
)

/** Objectifs reconnus par le serveur (FinancialGoal.java) : seul le code est envoyé, jamais un texte libre. */
val FINANCIAL_GOALS = linkedMapOf(
    "EPARGNE_PRECAUTION" to "Constituer une épargne de précaution",
    "ACHAT_LOGEMENT" to "Acheter un logement",
    "REMBOURSEMENT_DETTE" to "Rembourser une dette plus vite",
    "VOYAGE" to "Financer un voyage",
    "ETUDES" to "Financer des études",
    "RETRAITE" to "Préparer la retraite",
)

private val AMOUNT = Regex("""\d{1,9}(?:[.,]\d{1,2})?""")

/** Montant saisi, virgule ou point, deux décimales au plus. Null si la saisie n'est pas un montant. */
fun parseAmount(text: String): BigDecimal? =
    text.trim().takeIf(AMOUNT::matches)?.replace(',', '.')?.toBigDecimal()

sealed interface ExpensesInput {
    data class Valid(val expenses: Map<String, BigDecimal>) : ExpensesInput
    data class Invalid(val message: String) : ExpensesInput
}

/** Dépenses saisies par le client. Un champ vide n'est pas envoyé ; un champ faux bloque l'envoi, avec son nom. */
fun parseExpenses(fields: Map<String, String>): ExpensesInput {
    val expenses = linkedMapOf<String, BigDecimal>()
    for ((category, text) in fields) {
        if (text.isBlank()) continue
        val amount = parseAmount(text)
        if (amount == null || amount > BigDecimal(1_000_000)) {
            return ExpensesInput.Invalid(
                "${EXPENSE_CATEGORIES[category] ?: category} : montant entre 0 et 1 000 000 MAD, deux décimales au plus."
            )
        }
        expenses[category] = amount
    }
    return if (expenses.values.any { it.signum() > 0 }) ExpensesInput.Valid(expenses)
    else ExpensesInput.Invalid("Saisissez au moins une dépense.")
}
