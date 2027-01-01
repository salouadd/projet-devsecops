package com.neobank.gateway.session;

import org.springframework.security.oauth2.jwt.Jwt;

/** Identifiant d'un jeton pour la révocation. */
final class TokenIds {

    private TokenIds() {
    }

    /**
     * Le claim "jti" posé par Identity. Sans lui (jeton émis avant cette version), utilisateur + date d'émission.
     * Jamais le texte du jeton ni son empreinte : la fin d'une signature en Base64 peut s'écrire de plusieurs façons,
     * un jeton révoqué pourrait donc être réécrit en un texte différent et toujours valide.
     */
    static String of(Jwt jwt) {
        if (jwt.getId() != null && !jwt.getId().isBlank()) {
            return jwt.getId();
        }
        return jwt.getClaimAsString("userId") + ":" + (jwt.getIssuedAt() == null ? 0 : jwt.getIssuedAt().getEpochSecond());
    }
}
