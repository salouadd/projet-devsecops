package com.neobank.coachservice.service;

import com.neobank.coachservice.client.CoreBankingVaultClient;
import com.neobank.coachservice.client.CoreBankingVaultClient.CoreAccount;
import com.neobank.coachservice.dto.VaultLockDTOs.LockConfirmRequest;
import com.neobank.coachservice.dto.VaultLockDTOs.LockConfirmResponse;
import com.neobank.coachservice.dto.VaultLockDTOs.LockIntentRequest;
import com.neobank.coachservice.dto.VaultLockDTOs.LockIntentResponse;
import com.neobank.coachservice.exception.IdempotencyKeyConflictException;
import com.neobank.coachservice.exception.ScaAttemptsExceededException;
import com.neobank.coachservice.exception.ScaChallengeExpiredException;
import com.neobank.coachservice.exception.ScaVerificationFailedException;
import com.neobank.coachservice.exception.VaultOperationPendingException;
import com.neobank.coachservice.exception.VaultTransferRefusedException;
import com.neobank.coachservice.model.AuditLog;
import com.neobank.coachservice.model.SmartVault;
import com.neobank.coachservice.model.VaultLedgerEntry;
import com.neobank.coachservice.model.VaultLockIntent;
import com.neobank.coachservice.model.VaultLockIntent.IntentStatus;
import com.neobank.coachservice.model.VaultLockIntent.Operation;
import com.neobank.coachservice.repository.AuditLogRepository;
import com.neobank.coachservice.repository.SmartVaultRepository;
import com.neobank.coachservice.repository.VaultLedgerEntryRepository;
import com.neobank.coachservice.repository.VaultLockIntentRepository;
import com.neobank.coachservice.sca.ScaProvider;
import jakarta.persistence.EntityNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Ajout (LOCK) et retrait (UNLOCK) d'argent d'un coffre, chacun confirmé par un code SCA.
 *
 * <p>L'argent est déplacé par Core Banking, hors de toute transaction de base du Coach. L'opération avance donc en
 * trois temps, chacun validé en base avant le suivant :
 * <ol>
 *   <li>code SCA accepté : l'intention passe à PROCESSING (pour un retrait, le montant est réservé dans le coffre) ;</li>
 *   <li>virement Core Banking avec une clé d'idempotence propre à l'intention : jamais deux mouvements ;</li>
 *   <li>succès : coffre et grand livre mis à jour, CONFIRMED. Refus certain : FAILED, réservation rendue.
 *       Résultat inconnu : reste PROCESSING, le client peut réessayer, et {@link #reconcileUnknownOutcomes} tranche.</li>
 * </ol>
 */
@Service
public class VaultLockService {

    private static final Logger log = LoggerFactory.getLogger(VaultLockService.class);

    private static final int MAX_SCA_ATTEMPTS = 5;
    private static final String VAULT_CURRENCY = "MAD";
    /** Plus long que les délais du client HTTP (2 s + 5 s) : un seul appel à Core Banking à la fois par opération. */
    private static final Duration CLAIM = Duration.ofSeconds(10);
    /** Après ce délai sans appel en cours, l'absence de virement dans Core Banking est définitive. */
    private static final Duration SETTLED_AFTER = Duration.ofMinutes(2);

    private final SmartVaultRepository vaultRepository;
    private final VaultLockIntentRepository intentRepository;
    private final VaultLedgerEntryRepository ledgerRepository;
    private final AuditLogRepository auditLogRepository;
    private final ScaProvider scaProvider;
    private final CoreBankingVaultClient coreBanking;
    private final TransactionOperations transactions;

    public VaultLockService(
            SmartVaultRepository vaultRepository,
            VaultLockIntentRepository intentRepository,
            VaultLedgerEntryRepository ledgerRepository,
            AuditLogRepository auditLogRepository,
            ScaProvider scaProvider,
            CoreBankingVaultClient coreBanking,
            TransactionOperations transactions) {
        this.vaultRepository = vaultRepository;
        this.intentRepository = intentRepository;
        this.ledgerRepository = ledgerRepository;
        this.auditLogRepository = auditLogRepository;
        this.scaProvider = scaProvider;
        this.coreBanking = coreBanking;
        this.transactions = transactions;
    }

    // ------------------------------------------------------------------ étape 1 : intention

    public LockIntentResponse createLockIntent(UUID userId, UUID vaultId, LockIntentRequest req, String clientIp,
                                               String userToken) {
        return createIntent(Operation.LOCK, userId, vaultId, req, clientIp, userToken);
    }

    public LockIntentResponse createUnlockIntent(UUID userId, UUID vaultId, LockIntentRequest req, String clientIp,
                                                 String userToken) {
        return createIntent(Operation.UNLOCK, userId, vaultId, req, clientIp, userToken);
    }

    private LockIntentResponse createIntent(Operation operation, UUID userId, UUID vaultId, LockIntentRequest req,
                                            String clientIp, String userToken) {
        // Anti-IDOR : vérification d'appartenance
        SmartVault vault = vaultRepository.findByIdAndUserId(vaultId, userId)
                .orElseThrow(() -> new EntityNotFoundException("Coffre introuvable ou non autorisé."));

        // Règle de plafond unitaire (ex. max 50 000 MAD par opération)
        if (req.amount().compareTo(new BigDecimal("50000.00")) > 0) {
            throw new IllegalArgumentException("Le plafond par opération de verrouillage est de 50 000.00 MAD");
        }
        if (!coreBanking.isConfigured()) {
            throw new RestClientException("COACH_SERVICE_PASSWORD absent : mouvements de coffre impossibles");
        }
        if (operation == Operation.UNLOCK && vault.getCurrentBalance().compareTo(req.amount()) < 0) {
            throw new VaultTransferRefusedException("INSUFFICIENT_FUNDS");
        }
        String accountNumber = ownAccount(userId, req.accountNumber(), userToken);

        return transactions.execute(status -> {
            Instant expiresAt = Instant.now().plus(5, ChronoUnit.MINUTES);
            VaultLockIntent saved = intentRepository.save(new VaultLockIntent(
                    operation, userId, vaultId, req.amount(), accountNumber, "PENDING", expiresAt));
            String challengeId = scaProvider.issueChallenge(new ScaProvider.ChallengeRequest(
                    userId, saved.getId(), vaultId, req.amount(), expiresAt));
            saved.setScaChallenge(challengeId);
            intentRepository.save(saved);

            auditLogRepository.save(new AuditLog(
                    userId, operation + "_INTENT_CREATED", "SMART_VAULT", vaultId.toString(),
                    String.format("{\"intentId\":\"%s\",\"amount\":%s}", saved.getId(), req.amount()),
                    clientIp));

            return new LockIntentResponse(saved.getId(), vaultId, req.amount(), "PROVIDER_OTP", expiresAt);
        });
    }

    /** Le compte choisi doit être au client, actif et en MAD. Même réponse 404 s'il n'existe pas ou n'est pas à lui. */
    private String ownAccount(UUID userId, String requested, String userToken) {
        String normalized = requested.replaceAll("\\s", "").toUpperCase(Locale.ROOT);
        CoreAccount account = coreBanking.findAccount(normalized, userToken)
                .filter(found -> userId.equals(found.customerId()))
                .orElseThrow(() -> new EntityNotFoundException("Compte introuvable."));
        if (!"ACTIVE".equals(account.status())) {
            throw new VaultTransferRefusedException("ACCOUNT_NOT_ACTIVE");
        }
        if (!VAULT_CURRENCY.equals(account.currency())) {
            throw new VaultTransferRefusedException("CURRENCY_MISMATCH");
        }
        return account.accountNumber();
    }

    // ------------------------------------------------------------------ étape 2 : confirmation

    public LockConfirmResponse confirmLock(UUID userId, UUID vaultId, String idempotencyKey, LockConfirmRequest req,
                                           String clientIp, String userToken) {
        return confirm(Operation.LOCK, userId, vaultId, idempotencyKey, req, clientIp, userToken);
    }

    public LockConfirmResponse confirmUnlock(UUID userId, UUID vaultId, String idempotencyKey, LockConfirmRequest req,
                                             String clientIp) {
        return confirm(Operation.UNLOCK, userId, vaultId, idempotencyKey, req, clientIp, null);
    }

    /** Résultat de la première transaction. Un échec SCA y est rendu (et non levé) pour que le compteur soit enregistré. */
    private record Approval(LockConfirmResponse replay, VaultLockIntent intent, RuntimeException failure) {
        static Approval replay(LockConfirmResponse response) { return new Approval(response, null, null); }
        static Approval send(VaultLockIntent intent) { return new Approval(null, intent, null); }
        static Approval refuse(RuntimeException failure) { return new Approval(null, null, failure); }
    }

    private LockConfirmResponse confirm(Operation operation, UUID userId, UUID vaultId, String idempotencyKey,
                                        LockConfirmRequest req, String clientIp, String userToken) {
        Approval approval = transactions.execute(status ->
                approve(operation, userId, vaultId, idempotencyKey, req));
        if (approval.failure() != null) {
            throw approval.failure();
        }
        if (approval.replay() != null) {
            return approval.replay();
        }

        VaultLockIntent intent = approval.intent();
        String key = coreKey(intent.getId());
        Supplier<UUID> move = operation == Operation.LOCK
                ? () -> coreBanking.moveToVaults(intent.getAccountNumber(), intent.getAmount(), "Ajout à un coffre", key, userToken)
                : () -> coreBanking.returnFromVaults(intent.getAccountNumber(), intent.getAmount(), "Retrait d'un coffre", key);
        UUID coreTransferId;
        try {
            coreTransferId = move.get();
        } catch (VaultTransferRefusedException refused) {
            transactions.executeWithoutResult(status -> fail(intent.getId(), userId, refused.getCode(), clientIp));
            throw refused;
        } catch (RestClientException unknown) {
            // Résultat inconnu : l'intention reste PROCESSING, le client reçoit 503 et peut réessayer tout de suite
            transactions.executeWithoutResult(status -> release(intent.getId(), userId));
            throw unknown;
        }
        return transactions.execute(status -> complete(intent.getId(), userId, coreTransferId, clientIp));
    }

    private Approval approve(Operation operation, UUID userId, UUID vaultId, String idempotencyKey,
                             LockConfirmRequest req) {
        // Serialize requests using the same user-scoped key through transaction commit.
        ledgerRepository.lockIdempotencyKey(userId, idempotencyKey);
        Optional<VaultLedgerEntry> existing = ledgerRepository.findByUserIdAndIdempotencyKey(userId, idempotencyKey);
        if (existing.isPresent()) {
            return Approval.replay(replay(existing.get(), operation, userId, vaultId, idempotencyKey, req.intentId()));
        }

        VaultLockIntent intent = intentRepository.findByIdAndUserIdForUpdate(req.intentId(), userId)
                .orElseThrow(() -> new EntityNotFoundException("Intention de verrouillage expirée ou invalide."));
        if (!intent.getVaultId().equals(vaultId) || intent.getOperation() != operation) {
            throw new IllegalArgumentException("L'intention ne correspond pas à ce coffre-fort.");
        }

        if (intent.getStatus() == IntentStatus.PROCESSING) {
            // Nouvel essai d'une opération déjà approuvée : le code SCA, à usage unique, n'est pas redemandé.
            // Le montant, le coffre et le compte sont ceux de l'intention : rien ne peut être changé.
            if (!idempotencyKey.equals(intent.getIdempotencyKey())) {
                throw new IdempotencyKeyConflictException();
            }
            if (intent.isClaimed()) {
                throw new VaultOperationPendingException();
            }
            intent.claim(CLAIM);
            return Approval.send(intentRepository.save(intent));
        }
        if (intent.getStatus() != IntentStatus.PENDING || intent.getAccountNumber() == null) {
            throw new ScaChallengeExpiredException();
        }
        if (intentRepository.existsByUserIdAndIdempotencyKey(userId, idempotencyKey)) {
            throw new IdempotencyKeyConflictException();
        }
        if (intent.isExpired()) {
            intent.markExpired();
            intentRepository.save(intent);
            return Approval.refuse(new ScaChallengeExpiredException());
        }
        if (intent.getFailedAttempts() >= MAX_SCA_ATTEMPTS) {
            intent.markFailed();
            intentRepository.save(intent);
            return Approval.refuse(new ScaAttemptsExceededException());
        }

        // The provider validates both possession and the exact transaction context.
        boolean verified = scaProvider.verifyChallenge(new ScaProvider.VerificationRequest(
                intent.getScaChallenge(),
                userId,
                intent.getId(),
                vaultId,
                intent.getAmount(),
                req.scaCode()));
        if (!verified) {
            intent.incrementFailedAttempts();
            boolean exhausted = intent.getFailedAttempts() >= MAX_SCA_ATTEMPTS;
            if (exhausted) {
                intent.markFailed();
            }
            intentRepository.save(intent);
            return Approval.refuse(exhausted ? new ScaAttemptsExceededException() : new ScaVerificationFailedException());
        }

        SmartVault vault = lockVault(vaultId, userId);
        if (operation == Operation.UNLOCK) {
            // Réservé AVANT le virement : deux retraits simultanés ne peuvent pas sortir le même argent
            if (vault.getCurrentBalance().compareTo(intent.getAmount()) < 0) {
                intent.markFailed();
                intentRepository.save(intent);
                return Approval.refuse(new VaultTransferRefusedException("INSUFFICIENT_FUNDS"));
            }
            vault.debit(intent.getAmount());
            vaultRepository.save(vault);
        }
        intent.markProcessing(idempotencyKey, CLAIM);
        return Approval.send(intentRepository.save(intent));
    }

    /** Core Banking a déplacé l'argent : solde du coffre, grand livre et intention, en une seule transaction. */
    private LockConfirmResponse complete(UUID intentId, UUID userId, UUID coreTransferId, String clientIp) {
        VaultLockIntent intent = lockIntent(intentId, userId);
        if (intent.getStatus() == IntentStatus.CONFIRMED) {   // terminé entre-temps par un autre essai
            VaultLedgerEntry entry = ledgerRepository.findByUserIdAndIdempotencyKey(userId, intent.getIdempotencyKey())
                    .orElseThrow(() -> new IllegalStateException("Opération confirmée sans écriture comptable."));
            return replay(entry, intent.getOperation(), userId, intent.getVaultId(), intent.getIdempotencyKey(), intentId);
        }
        if (intent.getStatus() != IntentStatus.PROCESSING) {
            log.error("Virement de coffre {} fait par Core Banking mais intention {} en état {} : à corriger à la main",
                    coreTransferId, intentId, intent.getStatus());
            throw new IllegalStateException("État incohérent de l'opération de coffre.");
        }
        SmartVault vault = lockVault(intent.getVaultId(), userId);
        boolean inflow = intent.getOperation() == Operation.LOCK;
        if (inflow) {
            vault.credit(intent.getAmount());   // un retrait a déjà été débité à l'approbation
            vaultRepository.save(vault);
        }
        VaultLedgerEntry entry = ledgerRepository.save(new VaultLedgerEntry(
                userId, intent.getVaultId(), intentId, intent.getIdempotencyKey(), intent.getAmount(),
                entryType(intent.getOperation()), coreTransferId));
        intent.markConfirmed();
        intentRepository.save(intent);

        auditLogRepository.save(new AuditLog(
                userId, intent.getOperation() + "_CONFIRMED", "SMART_VAULT", intent.getVaultId().toString(),
                String.format("{\"ledgerId\":\"%s\",\"amount\":%s}", entry.getId(), intent.getAmount()),
                clientIp));

        return new LockConfirmResponse(entry.getId(), intent.getVaultId(), intent.getAmount(),
                vault.getCurrentBalance(), entry.getCreatedAt(), "SUCCESS");
    }

    /** L'appel est terminé : un nouvel essai peut partir. La clé envoyée à Core Banking empêche un second mouvement. */
    private void release(UUID intentId, UUID userId) {
        VaultLockIntent intent = lockIntent(intentId, userId);
        if (intent.getStatus() == IntentStatus.PROCESSING) {
            intent.claim(Duration.ZERO);
            intentRepository.save(intent);
        }
    }

    /** Rien n'a bougé dans Core Banking : l'opération est abandonnée et un retrait réservé est rendu au coffre. */
    private void fail(UUID intentId, UUID userId, String reason, String clientIp) {
        VaultLockIntent intent = lockIntent(intentId, userId);
        if (intent.getStatus() != IntentStatus.PROCESSING) {
            return;
        }
        if (intent.getOperation() == Operation.UNLOCK) {
            SmartVault vault = lockVault(intent.getVaultId(), userId);
            vault.credit(intent.getAmount());
            vaultRepository.save(vault);
        }
        intent.markFailed();
        intentRepository.save(intent);
        auditLogRepository.save(new AuditLog(
                userId, intent.getOperation() + "_FAILED", "SMART_VAULT", intent.getVaultId().toString(),
                String.format("{\"intentId\":\"%s\",\"reason\":\"%s\"}", intentId, reason), clientIp));
    }

    // ------------------------------------------------------------------ résultats inconnus

    /**
     * Opérations PROCESSING sans appel en cours depuis 2 minutes : Core Banking dit si le virement existe. S'il existe,
     * on la termine ; sinon on l'abandonne. Core Banking injoignable : on réessaiera à la prochaine exécution.
     */
    public void reconcileUnknownOutcomes() {
        if (!coreBanking.isConfigured()) {
            return;
        }
        Instant limit = Instant.now().minus(SETTLED_AFTER);
        for (VaultLockIntent found : intentRepository.findTop50ByStatusAndClaimedUntilBeforeOrderByClaimedUntilAsc(
                IntentStatus.PROCESSING, limit)) {
            UUID userId = found.getUserId();
            try {
                // Réclamée d'abord : un nouvel essai du client ne peut pas partir pendant la vérification
                boolean claimed = Boolean.TRUE.equals(transactions.execute(status -> {
                    VaultLockIntent intent = lockIntent(found.getId(), userId);
                    if (intent.getStatus() != IntentStatus.PROCESSING || !intent.getClaimedUntil().isBefore(limit)) {
                        return false;
                    }
                    intent.claim(CLAIM.multipliedBy(3));
                    intentRepository.save(intent);
                    return true;
                }));
                if (!claimed) {
                    continue;
                }
                Optional<UUID> transfer = coreBanking.findTransfer(coreKey(found.getId()));
                transactions.executeWithoutResult(status -> {
                    if (transfer.isPresent()) {
                        complete(found.getId(), userId, transfer.get(), null);
                    } else {
                        fail(found.getId(), userId, "NOT_EXECUTED", null);
                    }
                });
                log.info("Opération de coffre {} réconciliée : {}", found.getId(),
                        transfer.isPresent() ? "virement fait" : "aucun virement");
            } catch (RuntimeException e) {
                log.warn("Réconciliation de l'opération de coffre {} reportée : {}", found.getId(), e.toString());
            }
        }
    }

    // ------------------------------------------------------------------ outils

    static String coreKey(UUID intentId) {
        return "vault-" + intentId;
    }

    private static String entryType(Operation operation) {
        return operation == Operation.LOCK ? "LOCK_INFLOW" : "UNLOCK_OUTFLOW";
    }

    private VaultLockIntent lockIntent(UUID intentId, UUID userId) {
        return intentRepository.findByIdAndUserIdForUpdate(intentId, userId)
                .orElseThrow(() -> new EntityNotFoundException("Intention de verrouillage introuvable."));
    }

    private SmartVault lockVault(UUID vaultId, UUID userId) {
        return vaultRepository.findByIdAndUserIdForUpdate(vaultId, userId)
                .orElseThrow(() -> new EntityNotFoundException("Coffre introuvable."));
    }

    private LockConfirmResponse replay(
            VaultLedgerEntry entry,
            Operation operation,
            UUID userId,
            UUID vaultId,
            String idempotencyKey,
            UUID intentId) {
        if (!entry.getUserId().equals(userId)
                || !entry.getVaultId().equals(vaultId)
                || !entry.getIntentId().equals(intentId)
                || !entry.getIdempotencyKey().equals(idempotencyKey)
                || !entryType(operation).equals(entry.getEntryType())) {
            throw new IdempotencyKeyConflictException();
        }
        SmartVault vault = vaultRepository.findByIdAndUserId(vaultId, userId)
                .orElseThrow(() -> new EntityNotFoundException("Coffre introuvable."));
        return new LockConfirmResponse(
                entry.getId(),
                vaultId,
                entry.getAmount(),
                vault.getCurrentBalance(),
                entry.getCreatedAt(),
                "COMPLETED_IDEMPOTENT_REPLAY"
        );
    }
}
