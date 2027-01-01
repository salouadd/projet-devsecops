package com.neobank.gateway.session;

import java.time.Duration;
import reactor.core.publisher.Mono;

/** Jetons révoqués par une déconnexion, gardés jusqu'à leur expiration naturelle. */
public interface TokenRevocationStore {

    Mono<Void> revoke(String tokenId, Duration remainingLife);

    Mono<Boolean> isRevoked(String tokenId);
}
