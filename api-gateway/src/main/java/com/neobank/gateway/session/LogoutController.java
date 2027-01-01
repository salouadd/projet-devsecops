package com.neobank.gateway.session;

import com.neobank.gateway.web.ErrorResponses;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Déconnexion côté serveur (CONTRAT.md §4.1). Le gateway est le seul point d'entrée publié et le seul relié à Redis :
 * il révoque lui-même le jeton présenté, sans passer par Identity.
 */
@RestController
public class LogoutController {

    private static final Logger log = LoggerFactory.getLogger(LogoutController.class);

    /** Les validateurs JWT tolèrent 60 s de décalage d'horloge : la révocation doit durer au moins autant. */
    private static final Duration CLOCK_SKEW = Duration.ofSeconds(90);

    private final TokenRevocationStore store;

    public LogoutController(TokenRevocationStore store) {
        this.store = store;
    }

    @PostMapping("/api/users/logout")
    public Mono<Void> logout(JwtAuthenticationToken authentication, ServerWebExchange exchange) {
        Jwt jwt = authentication.getToken();
        Instant expiresAt = jwt.getExpiresAt() == null ? Instant.now() : jwt.getExpiresAt();
        Duration remaining = Duration.between(Instant.now(), expiresAt);
        Duration ttl = (remaining.isNegative() ? Duration.ZERO : remaining).plus(CLOCK_SKEW);
        return store.revoke(TokenIds.of(jwt), ttl)
                .then(Mono.defer(() -> {
                    exchange.getResponse().setStatusCode(HttpStatus.NO_CONTENT);
                    return exchange.getResponse().setComplete();
                }))
                .onErrorResume(error -> {
                    // Dire la vérité au client : le jeton n'a pas été révoqué
                    log.error("Déconnexion impossible, Redis injoignable : {}", error.toString());
                    return ErrorResponses.write(exchange, 503, "SERVICE_UNAVAILABLE",
                            "Déconnexion impossible pour le moment, réessayez");
                });
    }
}
