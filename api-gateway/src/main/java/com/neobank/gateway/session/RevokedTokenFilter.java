package com.neobank.gateway.session;

import com.neobank.gateway.web.ErrorResponses;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Refuse (401) un jeton révoqué par une déconnexion, même s'il n'est pas encore expiré. S'exécute juste après
 * Spring Security (-100) : la signature est déjà vérifiée, et toutes les routes protégées passent par ici.
 *
 * <p>Redis en panne : le jeton est accepté (fail-open, comme la limite de débit). Sinon une panne de Redis couperait
 * toute la banque ; le risque reste borné par la durée de vie du jeton (15 min).
 */
@Component
public class RevokedTokenFilter implements WebFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(RevokedTokenFilter.class);

    private final TokenRevocationStore store;
    private final MeterRegistry meters;

    public RevokedTokenFilter(TokenRevocationStore store, MeterRegistry meters) {
        this.store = store;
        this.meters = meters;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        return ReactiveSecurityContextHolder.getContext()
                .flatMap(context -> Mono.justOrEmpty(context.getAuthentication()))
                .filter(JwtAuthenticationToken.class::isInstance)
                .map(authentication -> Optional.of(TokenIds.of(((JwtAuthenticationToken) authentication).getToken())))
                .defaultIfEmpty(Optional.empty())
                .flatMap(id -> id.isPresent() ? revoked(id.get()) : Mono.just(false))
                .flatMap(revoked -> revoked ? refuse(exchange) : chain.filter(exchange));
    }

    private Mono<Boolean> revoked(String tokenId) {
        return store.isRevoked(tokenId).defaultIfEmpty(false).onErrorResume(error -> {
            log.warn("Vérification de la révocation impossible, jeton accepté (fail-open) : {}", error.toString());
            meters.counter("gateway.token.revocation.unavailable").increment();
            return Mono.just(false);
        });
    }

    private static Mono<Void> refuse(ServerWebExchange exchange) {
        exchange.getResponse().getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        return ErrorResponses.write(exchange, 401, "UNAUTHORIZED", "Session fermée, reconnectez-vous");
    }

    @Override
    public int getOrder() {
        return -95;   // après la sécurité (-100), avant la limite par utilisateur (-90)
    }
}
