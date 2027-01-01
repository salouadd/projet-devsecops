package com.neobank.gateway.session;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import reactor.core.publisher.Mono;

/** Déconnexion : le jeton présenté est refusé ensuite, les autres sessions du même client restent ouvertes. */
class LogoutTests {

    private final Map<String, Duration> revoked = new HashMap<>();
    private final TokenRevocationStore store = new TokenRevocationStore() {
        @Override public Mono<Void> revoke(String id, Duration ttl) {
            return Mono.fromRunnable(() -> revoked.put(id, ttl));
        }
        @Override public Mono<Boolean> isRevoked(String id) {
            return Mono.fromSupplier(() -> revoked.containsKey(id));
        }
    };
    private final TokenRevocationStore redisDown = new TokenRevocationStore() {
        @Override public Mono<Void> revoke(String id, Duration ttl) {
            return Mono.error(new IllegalStateException("redis down"));
        }
        @Override public Mono<Boolean> isRevoked(String id) {
            return Mono.error(new IllegalStateException("redis down"));
        }
    };
    private final AtomicInteger passed = new AtomicInteger();

    private static JwtAuthenticationToken token(String jti, int issuedSecondsAgo) {
        Map<String, Object> claims = new HashMap<>(Map.of("sub", "a@b.c", "userId", "u-1"));
        if (jti != null) {
            claims.put("jti", jti);
        }
        Instant issued = Instant.now().minusSeconds(issuedSecondsAgo);
        return new JwtAuthenticationToken(new Jwt("t", issued, issued.plusSeconds(900), Map.of("alg", "RS256"), claims));
    }

    private MockServerWebExchange logout(TokenRevocationStore target, JwtAuthenticationToken token) {
        MockServerWebExchange exchange = exchange();
        new LogoutController(target).logout(token, exchange).block();
        return exchange;
    }

    private static MockServerWebExchange exchange() {
        return MockServerWebExchange.from(MockServerHttpRequest.get("/api/accounts/me").build());
    }

    private MockServerWebExchange call(TokenRevocationStore target, JwtAuthenticationToken token) {
        MockServerWebExchange exchange = exchange();
        var filtered = new RevokedTokenFilter(target, new SimpleMeterRegistry()).filter(exchange, e -> {
            passed.incrementAndGet();
            return Mono.empty();
        });
        (token == null ? filtered
                : filtered.contextWrite(ReactiveSecurityContextHolder.withAuthentication(token))).block();
        return exchange;
    }

    @Test
    void leJetonDeconnecteEstRefuseEtLesAutresPassent() {
        JwtAuthenticationToken phone = token("jti-phone", 60);
        call(store, phone);
        assertThat(passed).hasValue(1);

        assertThat(logout(store, phone).getResponse().getStatusCode().value()).isEqualTo(204);

        MockServerWebExchange refused = call(store, phone);
        assertThat(refused.getResponse().getStatusCode().value()).isEqualTo(401);
        assertThat(refused.getResponse().getBodyAsString().block()).contains("UNAUTHORIZED");
        assertThat(passed).hasValue(1);

        call(store, token("jti-web", 60));
        assertThat(passed).hasValue(2);
    }

    @Test
    void laRevocationDureAuMoinsJusquaLExpirationDuJeton() {
        logout(store, token("jti-1", 300));
        assertThat(revoked.get("jti-1")).isBetween(Duration.ofSeconds(660), Duration.ofSeconds(700));
    }

    @Test
    void unJetonSansJtiPeutAussiEtreRevoque() {
        JwtAuthenticationToken old = token(null, 60);
        logout(store, old);
        assertThat(call(store, old).getResponse().getStatusCode().value()).isEqualTo(401);
    }

    @Test
    void redisEnPanne_laDeconnexionEchoueFranchement_maisLesRequetesPassent() {
        JwtAuthenticationToken token = token("jti-1", 60);
        assertThat(logout(redisDown, token).getResponse().getStatusCode().value()).isEqualTo(503);
        call(redisDown, token);
        assertThat(passed).hasValue(1);
    }

    @Test
    void uneRequeteAnonymePasseSansInterrogerRedis() {
        call(redisDown, null);
        assertThat(passed).hasValue(1);
    }
}
