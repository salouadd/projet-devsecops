package com.neobank.gateway.session;

import java.time.Duration;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** Implémentation Redis : partagée par tous les réplicas du gateway, et nettoyée toute seule (TTL). */
@Component
public class RedisTokenRevocationStore implements TokenRevocationStore {

    private static final String PREFIX = "revoked-token:";

    private final ReactiveStringRedisTemplate redis;

    public RedisTokenRevocationStore(ReactiveStringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Mono<Void> revoke(String tokenId, Duration remainingLife) {
        return redis.opsForValue().set(PREFIX + tokenId, "1", remainingLife).then();
    }

    @Override
    public Mono<Boolean> isRevoked(String tokenId) {
        return redis.hasKey(PREFIX + tokenId);
    }
}
