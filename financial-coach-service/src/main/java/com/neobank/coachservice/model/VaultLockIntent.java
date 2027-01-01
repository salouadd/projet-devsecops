package com.neobank.coachservice.model;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "vault_lock_intents")
public class VaultLockIntent {

    public enum IntentStatus {
        PENDING,
        /** Code SCA accepté, virement demandé à Core Banking, résultat pas encore connu. */
        PROCESSING,
        CONFIRMED, EXPIRED, FAILED
    }

    public enum Operation {
        /** Du compte du client vers le coffre. */
        LOCK,
        /** Du coffre vers le compte du client. */
        UNLOCK
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "vault_id", nullable = false)
    private UUID vaultId;

    @Column(name = "amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(name = "sca_challenge", nullable = false, length = 256)
    private String scaChallenge;

    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private IntentStatus status = IntentStatus.PENDING;

    @Enumerated(EnumType.STRING)
    @Column(name = "operation", nullable = false, length = 16)
    private Operation operation = Operation.LOCK;

    /** Compte bancaire débité (LOCK) ou crédité (UNLOCK). Absent des intentions d'avant la V9. */
    @Column(name = "account_number", length = 42)
    private String accountNumber;

    @Column(name = "idempotency_key", length = 128)
    private String idempotencyKey;

    /** Un appel à Core Banking est en cours jusqu'à cette date. */
    @Column(name = "claimed_until")
    private Instant claimedUntil;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public VaultLockIntent() {
    }

    public VaultLockIntent(Operation operation, UUID userId, UUID vaultId, BigDecimal amount, String accountNumber,
                           String scaChallenge, Instant expiresAt) {
        this.operation = operation;
        this.accountNumber = accountNumber;
        this.userId = userId;
        this.vaultId = vaultId;
        this.amount = amount;
        this.scaChallenge = scaChallenge;
        this.expiresAt = expiresAt;
        this.status = IntentStatus.PENDING;
        this.createdAt = Instant.now();
    }

    public boolean isExpired() {
        return !Instant.now().isBefore(expiresAt);
    }

    /** Code SCA accepté : l'opération appartient désormais à cette clé d'idempotence. */
    public void markProcessing(String key, Duration claim) {
        this.status = IntentStatus.PROCESSING;
        this.idempotencyKey = key;
        claim(claim);
    }

    public void claim(Duration duration) {
        this.claimedUntil = Instant.now().plus(duration);
    }

    public boolean isClaimed() {
        return claimedUntil != null && Instant.now().isBefore(claimedUntil);
    }

    public void markConfirmed() {
        this.status = IntentStatus.CONFIRMED;
    }

    public void incrementFailedAttempts() {
        this.failedAttempts++;
    }

    public void markExpired() {
        this.status = IntentStatus.EXPIRED;
    }

    public void markFailed() {
        this.status = IntentStatus.FAILED;
    }

    public void setScaChallenge(String scaChallenge) {
        this.scaChallenge = scaChallenge;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public Operation getOperation() {
        return operation;
    }

    public String getAccountNumber() {
        return accountNumber;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public Instant getClaimedUntil() {
        return claimedUntil;
    }

    public UUID getVaultId() {
        return vaultId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getScaChallenge() {
        return scaChallenge;
    }

    public IntentStatus getStatus() {
        return status;
    }

    public int getFailedAttempts() {
        return failedAttempts;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}