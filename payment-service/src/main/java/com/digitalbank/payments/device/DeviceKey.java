package com.digitalbank.payments.device;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Téléphone enrôlé : sa clé publique, qui sert à vérifier les virements qu'il signe. Jamais supprimé, seulement révoqué. */
@Entity
@Table(name = "device_keys")
public class DeviceKey {
    @Id private UUID id = UUID.randomUUID();
    private UUID customerId;
    private String publicKey;   // X.509 (SubjectPublicKeyInfo) en Base64
    private String name;
    private Instant createdAt = Instant.now();
    private Instant revokedAt;

    protected DeviceKey() {}

    public DeviceKey(UUID customerId, String publicKey, String name) {
        this.customerId = customerId;
        this.publicKey = publicKey;
        this.name = name;
    }

    public void revoke() {
        if (revokedAt == null) {
            revokedAt = Instant.now();
        }
    }

    public UUID getId() { return id; }
    public UUID getCustomerId() { return customerId; }
    public String getPublicKey() { return publicKey; }
    public String getName() { return name; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getRevokedAt() { return revokedAt; }
}
