package com.neobank.coachservice.service;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * Objectifs que l'analyse IA sait prendre en compte. Le client envoie un code ; c'est le texte écrit ICI qui part au
 * modèle, jamais le sien. Un texte libre pourrait contenir des instructions pour le modèle (injection) ou des données
 * personnelles que le client n'a pas accepté d'envoyer.
 */
enum FinancialGoal {
    EPARGNE_PRECAUTION("constituer une épargne de précaution"),
    ACHAT_LOGEMENT("épargner pour acheter un logement"),
    REMBOURSEMENT_DETTE("rembourser une dette plus vite"),
    VOYAGE("financer un voyage"),
    ETUDES("financer des études"),
    RETRAITE("préparer la retraite");

    /** Première version de la politique de confidentialité qui annonce l'envoi de l'objectif (front : privacy.ts). */
    static final String FIRST_POLICY_VERSION = "2027-01";

    private final String description;

    FinancialGoal(String description) {
        this.description = description;
    }

    String description() {
        return description;
    }

    /** Vide si rien n'est demandé, ou si la valeur n'est pas un des codes connus. */
    static Optional<FinancialGoal> fromCode(String code) {
        if (code == null) {
            return Optional.empty();
        }
        String normalized = code.trim().toUpperCase(Locale.ROOT);
        return Arrays.stream(values()).filter(goal -> goal.name().equals(normalized)).findFirst();
    }

    /** Le client a-t-il accepté une version du texte qui annonce cet envoi ? Format AAAA-MM, sinon non. */
    static boolean coveredBy(String policyVersion) {
        return policyVersion != null && policyVersion.matches("\\d{4}-\\d{2}")
                && policyVersion.compareTo(FIRST_POLICY_VERSION) >= 0;
    }
}
