package com.neobank.coachservice.service;

import com.neobank.coachservice.client.CoreBankingVaultClient;
import com.neobank.coachservice.dto.VaultLockDTOs.LockConfirmRequest;
import com.neobank.coachservice.dto.VaultLockDTOs.LockIntentRequest;
import com.neobank.coachservice.exception.ScaVerificationFailedException;
import com.neobank.coachservice.exception.ScaAttemptsExceededException;
import com.neobank.coachservice.exception.ScaChallengeExpiredException;
import com.neobank.coachservice.exception.IdempotencyKeyConflictException;
import com.neobank.coachservice.exception.VaultOperationPendingException;
import com.neobank.coachservice.exception.VaultTransferRefusedException;
import com.neobank.coachservice.model.SmartVault;
import com.neobank.coachservice.model.VaultLedgerEntry;
import com.neobank.coachservice.model.VaultLockIntent;
import com.neobank.coachservice.repository.AuditLogRepository;
import com.neobank.coachservice.repository.SmartVaultRepository;
import com.neobank.coachservice.repository.VaultLedgerEntryRepository;
import com.neobank.coachservice.repository.VaultLockIntentRepository;
import com.neobank.coachservice.sca.DisabledScaProvider;
import com.neobank.coachservice.sca.ScaProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.client.ResourceAccessException;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class VaultLockServiceTest {

    private SmartVaultRepository vaultRepository;
    private VaultLockIntentRepository intentRepository;
    private VaultLedgerEntryRepository ledgerRepository;
    private AuditLogRepository auditLogRepository;
    private ScaProvider scaProvider;
    private CoreBankingVaultClient coreBanking;
    private VaultLockService service;

    private static final String IBAN = "FR7630006000011234567890189";
    private static final String TOKEN = "client-jwt";
    private static final UUID CORE_TRANSFER = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        vaultRepository = mock(SmartVaultRepository.class);
        intentRepository = mock(VaultLockIntentRepository.class);
        ledgerRepository = mock(VaultLedgerEntryRepository.class);
        auditLogRepository = mock(AuditLogRepository.class);
        scaProvider = mock(ScaProvider.class);
        coreBanking = mock(CoreBankingVaultClient.class);
        service = new VaultLockService(
                vaultRepository, intentRepository, ledgerRepository, auditLogRepository, scaProvider,
                coreBanking, TransactionOperations.withoutTransaction());
        when(coreBanking.isConfigured()).thenReturn(true);
        when(intentRepository.save(any(VaultLockIntent.class))).thenAnswer(i -> i.getArgument(0));
        when(coreBanking.moveToVaults(any(), any(), any(), any(), any())).thenReturn(CORE_TRANSFER);
        when(coreBanking.returnFromVaults(any(), any(), any(), any())).thenReturn(CORE_TRANSFER);
    }

    @Test
    void creationRequestsProviderChallengeBoundToUserVaultAndAmount() {
        UUID userId = UUID.randomUUID();
        UUID vaultId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("125.50");
        when(vaultRepository.findByIdAndUserId(vaultId, userId))
                .thenReturn(Optional.of(newVault(userId)));
        account(userId, "MAD", "ACTIVE");
        when(intentRepository.save(any(VaultLockIntent.class))).thenAnswer(invocation -> {
            VaultLockIntent intent = invocation.getArgument(0);
            ReflectionTestUtils.setField(intent, "id", intentId);
            return intent;
        });
        when(scaProvider.issueChallenge(any())).thenReturn("provider-challenge-id");

        var response = service.createLockIntent(
                userId, vaultId, new LockIntentRequest(amount, IBAN), "127.0.0.1", TOKEN);

        assertThat(response.intentId()).isEqualTo(intentId);
        assertThat(response.scaChallengeMethod()).isEqualTo("PROVIDER_OTP");
        var challenge = org.mockito.ArgumentCaptor.forClass(ScaProvider.ChallengeRequest.class);
        verify(scaProvider).issueChallenge(challenge.capture());
        assertThat(challenge.getValue().userId()).isEqualTo(userId);
        assertThat(challenge.getValue().intentId()).isEqualTo(intentId);
        assertThat(challenge.getValue().vaultId()).isEqualTo(vaultId);
        assertThat(challenge.getValue().amount()).isEqualByComparingTo(amount);
        assertThat(challenge.getValue().expiresAt()).isEqualTo(response.expiresAt());
    }

    @Test
    void missingProviderFailsClosedAndConfirmationLookupUsesWriteLock() throws Exception {
        DisabledScaProvider disabledProvider = new DisabledScaProvider();
        assertThatThrownBy(() -> disabledProvider.issueChallenge(new ScaProvider.ChallengeRequest(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                BigDecimal.ONE, Instant.now().plusSeconds(60))))
                .isInstanceOf(com.neobank.coachservice.sca.ScaProviderUnavailableException.class);

        var lookup = VaultLockIntentRepository.class.getMethod(
                "findByIdAndUserIdForUpdate", UUID.class, UUID.class);
        assertThat(lookup.getAnnotation(Lock.class).value()).isEqualTo(LockModeType.PESSIMISTIC_WRITE);
    }

    @Test
    void declinedCodeConsumesAttemptAndNeverCreditsVault() {
        UUID userId = UUID.randomUUID();
        UUID vaultId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        VaultLockIntent intent = new VaultLockIntent(
                VaultLockIntent.Operation.LOCK, userId, vaultId, new BigDecimal("25.00"), IBAN, "provider-challenge-id",
                Instant.now().plusSeconds(120));
        ReflectionTestUtils.setField(intent, "id", intentId);
        when(ledgerRepository.findByUserIdAndIdempotencyKey(userId, "key"))
                .thenReturn(Optional.empty());
        when(intentRepository.findByIdAndUserIdForUpdate(intentId, userId))
                .thenReturn(Optional.of(intent));
        when(scaProvider.verifyChallenge(any())).thenReturn(false);

        assertThatThrownBy(() -> service.confirmLock(
                userId, vaultId, "key", new LockConfirmRequest(intentId, "123456"), "127.0.0.1", TOKEN))
                .isInstanceOf(ScaVerificationFailedException.class);

        assertThat(intent.getFailedAttempts()).isEqualTo(1);
        verify(intentRepository).save(intent);
        verify(vaultRepository, never()).save(any());
        verify(ledgerRepository, never()).save(any());
    }

    @Test
    void expiredChallengeIsMarkedAndNeverSentToProvider() {
        UUID userId = UUID.randomUUID();
        UUID vaultId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        VaultLockIntent intent = new VaultLockIntent(
                VaultLockIntent.Operation.LOCK, userId, vaultId, new BigDecimal("25.00"), IBAN, "provider-challenge-id",
                Instant.now().minusSeconds(1));
        ReflectionTestUtils.setField(intent, "id", intentId);
        when(ledgerRepository.findByUserIdAndIdempotencyKey(userId, "key"))
                .thenReturn(Optional.empty());
        when(intentRepository.findByIdAndUserIdForUpdate(intentId, userId))
                .thenReturn(Optional.of(intent));

        assertThatThrownBy(() -> service.confirmLock(
                userId, vaultId, "key", new LockConfirmRequest(intentId, "123456"), "127.0.0.1", TOKEN))
                .isInstanceOf(ScaChallengeExpiredException.class);

        assertThat(intent.getStatus()).isEqualTo(VaultLockIntent.IntentStatus.EXPIRED);
        verify(scaProvider, never()).verifyChallenge(any());
        verify(vaultRepository, never()).save(any());
    }

    @Test
    void locksIntentAfterFiveDeclinedCodesAndDoesNotCallProviderAgain() {
        UUID userId = UUID.randomUUID();
        UUID vaultId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        VaultLockIntent intent = new VaultLockIntent(
                VaultLockIntent.Operation.LOCK, userId, vaultId, new BigDecimal("25.00"), IBAN, "provider-challenge-id",
                Instant.now().plusSeconds(120));
        ReflectionTestUtils.setField(intent, "id", intentId);
        when(ledgerRepository.findByUserIdAndIdempotencyKey(userId, "key"))
                .thenReturn(Optional.empty());
        when(intentRepository.findByIdAndUserIdForUpdate(intentId, userId))
                .thenReturn(Optional.of(intent));
        when(scaProvider.verifyChallenge(any())).thenReturn(false);

        for (int attempt = 1; attempt <= 4; attempt++) {
            assertThatThrownBy(() -> service.confirmLock(
                    userId, vaultId, "key", new LockConfirmRequest(intentId, "123456"), "127.0.0.1", TOKEN))
                    .isInstanceOf(ScaVerificationFailedException.class);
        }
        assertThatThrownBy(() -> service.confirmLock(
                userId, vaultId, "key", new LockConfirmRequest(intentId, "123456"), "127.0.0.1", TOKEN))
                .isInstanceOf(ScaAttemptsExceededException.class);

        assertThat(intent.getFailedAttempts()).isEqualTo(5);
        assertThat(intent.getStatus()).isEqualTo(VaultLockIntent.IntentStatus.FAILED);
        verify(scaProvider, times(5)).verifyChallenge(any());
        verify(vaultRepository, never()).save(any());
    }

    @Test
    void acceptedProviderVerificationCreditsOnlyTheBoundIntentAmount() {
        UUID userId = UUID.randomUUID();
        UUID vaultId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("25.00");
        VaultLockIntent intent = new VaultLockIntent(
                VaultLockIntent.Operation.LOCK, userId, vaultId, amount, IBAN, "provider-challenge-id", Instant.now().plusSeconds(120));
        ReflectionTestUtils.setField(intent, "id", intentId);
        SmartVault vault = newVault(userId);
        VaultLedgerEntry ledgerEntry = mock(VaultLedgerEntry.class);
        when(ledgerEntry.getId()).thenReturn(UUID.randomUUID());
        when(ledgerEntry.getCreatedAt()).thenReturn(Instant.now());
        when(ledgerRepository.findByUserIdAndIdempotencyKey(userId, "key"))
                .thenReturn(Optional.empty());
        when(intentRepository.findByIdAndUserIdForUpdate(intentId, userId))
                .thenReturn(Optional.of(intent));
        when(vaultRepository.findByIdAndUserIdForUpdate(vaultId, userId)).thenReturn(Optional.of(vault));
        when(ledgerRepository.save(any(VaultLedgerEntry.class))).thenReturn(ledgerEntry);
        when(scaProvider.verifyChallenge(any())).thenReturn(true);

        var response = service.confirmLock(
                userId, vaultId, "key", new LockConfirmRequest(intentId, "123456"), "127.0.0.1", TOKEN);

        assertThat(response.transferredAmount()).isEqualByComparingTo(amount);
        assertThat(vault.getCurrentBalance()).isEqualByComparingTo(amount);
        assertThat(intent.getStatus()).isEqualTo(VaultLockIntent.IntentStatus.CONFIRMED);
        var verification = org.mockito.ArgumentCaptor.forClass(ScaProvider.VerificationRequest.class);
        verify(scaProvider).verifyChallenge(verification.capture());
        assertThat(verification.getValue().challengeId()).isEqualTo("provider-challenge-id");
        assertThat(verification.getValue().userId()).isEqualTo(userId);
        assertThat(verification.getValue().intentId()).isEqualTo(intentId);
        assertThat(verification.getValue().vaultId()).isEqualTo(vaultId);
        assertThat(verification.getValue().amount()).isEqualByComparingTo(amount);
        assertThat(verification.getValue().code()).isEqualTo("123456");

        when(ledgerRepository.findByUserIdAndIdempotencyKey(userId, "another-key"))
                .thenReturn(Optional.empty());
        when(intentRepository.findByIdAndUserIdForUpdate(intentId, userId))
                .thenReturn(Optional.of(intent));
        assertThatThrownBy(() -> service.confirmLock(
                userId, vaultId, "another-key", new LockConfirmRequest(intentId, "123456"), "127.0.0.1", TOKEN))
                .isInstanceOf(ScaChallengeExpiredException.class);
        verify(scaProvider, times(1)).verifyChallenge(any());
    }

    @Test
    void idempotencyReplayMustMatchTheOriginalOperation() {
        UUID userId = UUID.randomUUID();
        UUID vaultId = UUID.randomUUID();
        UUID otherVaultId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        VaultLedgerEntry entry = ledgerEntry(userId, vaultId, intentId, "same-key");
        when(ledgerRepository.findByUserIdAndIdempotencyKey(userId, "same-key"))
                .thenReturn(Optional.of(entry));

        assertThatThrownBy(() -> service.confirmLock(
                userId, otherVaultId, "same-key",
                new LockConfirmRequest(intentId, "123456"), "127.0.0.1", TOKEN))
                .isInstanceOf(IdempotencyKeyConflictException.class);

        verify(vaultRepository, never()).findByIdAndUserId(any(), any());
        verify(scaProvider, never()).verifyChallenge(any());
        verify(vaultRepository, never()).save(any());
    }

    @Test
    void exactIdempotencyReplayReturnsOriginalTransactionWithoutSca() {
        UUID userId = UUID.randomUUID();
        UUID vaultId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        UUID transactionId = UUID.randomUUID();
        VaultLedgerEntry entry = ledgerEntry(userId, vaultId, intentId, "same-key");
        when(entry.getId()).thenReturn(transactionId);
        SmartVault vault = newVault(userId);
        when(ledgerRepository.findByUserIdAndIdempotencyKey(userId, "same-key"))
                .thenReturn(Optional.of(entry));
        when(vaultRepository.findByIdAndUserId(vaultId, userId)).thenReturn(Optional.of(vault));

        var response = service.confirmLock(
                userId, vaultId, "same-key",
                new LockConfirmRequest(intentId, "123456"), "127.0.0.1", TOKEN);

        assertThat(response.transactionId()).isEqualTo(transactionId);
        assertThat(response.status()).isEqualTo("COMPLETED_IDEMPOTENT_REPLAY");
        verify(scaProvider, never()).verifyChallenge(any());
        verify(vaultRepository, never()).save(any());
        verify(ledgerRepository, never()).save(any());
    }

    @Test
    void confirmationLocksTheVaultAndSerializesTheUserIdempotencyKey() throws Exception {
        var vaultLookup = SmartVaultRepository.class.getMethod(
                "findByIdAndUserIdForUpdate", UUID.class, UUID.class);
        assertThat(vaultLookup.getAnnotation(Lock.class).value()).isEqualTo(LockModeType.PESSIMISTIC_WRITE);

        var keyLock = VaultLedgerEntryRepository.class.getMethod(
                "lockIdempotencyKey", UUID.class, String.class);
        assertThat(keyLock.getAnnotation(org.springframework.data.jpa.repository.Query.class).value())
                .contains("pg_advisory_xact_lock");
    }

    // ------------------------------------------------------------------ argent réel (Core Banking)

    private final UUID alice = UUID.randomUUID();
    private final UUID vaultId = UUID.randomUUID();
    private final UUID intentId = UUID.randomUUID();
    private SmartVault vault;
    private VaultLockIntent intent;

    /** Intention en attente, coffre contenant {@code balance}, code SCA toujours accepté. */
    private void ready(VaultLockIntent.Operation operation, String balance) {
        vault = newVault(alice);
        vault.credit(new BigDecimal(balance));
        intent = new VaultLockIntent(operation, alice, vaultId, new BigDecimal("25.00"), IBAN, "challenge",
                Instant.now().plusSeconds(120));
        ReflectionTestUtils.setField(intent, "id", intentId);
        when(intentRepository.findByIdAndUserIdForUpdate(intentId, alice)).thenReturn(Optional.of(intent));
        when(vaultRepository.findByIdAndUserIdForUpdate(vaultId, alice)).thenReturn(Optional.of(vault));
        when(ledgerRepository.save(any(VaultLedgerEntry.class))).thenAnswer(i -> i.getArgument(0));
        when(scaProvider.verifyChallenge(any())).thenReturn(true);
    }

    private void lock(String key) {
        service.confirmLock(alice, vaultId, key, new LockConfirmRequest(intentId, "123456"), "127.0.0.1", TOKEN);
    }

    private void unlock(String key) {
        service.confirmUnlock(alice, vaultId, key, new LockConfirmRequest(intentId, "123456"), "127.0.0.1");
    }

    private void account(UUID owner, String currency, String status) {
        when(coreBanking.findAccount(IBAN, TOKEN)).thenReturn(Optional.of(
                new CoreBankingVaultClient.CoreAccount(UUID.randomUUID(), IBAN, owner, currency, status)));
    }

    private VaultLedgerEntry writtenEntry() {
        var written = org.mockito.ArgumentCaptor.forClass(VaultLedgerEntry.class);
        verify(ledgerRepository).save(written.capture());
        return written.getValue();
    }

    @Test
    void ajout_debiteLeCompteDuClientPuisCrediteLeCoffre() {
        ready(VaultLockIntent.Operation.LOCK, "0");
        lock("key-1");

        verify(coreBanking).moveToVaults(eq(IBAN), eq(new BigDecimal("25.00")), any(), eq("vault-" + intentId), eq(TOKEN));
        assertThat(vault.getCurrentBalance()).isEqualByComparingTo("25.00");
        assertThat(writtenEntry().getEntryType()).isEqualTo("LOCK_INFLOW");
        assertThat(writtenEntry().getCoreTransferId()).isEqualTo(CORE_TRANSFER);
    }

    @Test
    void soldeInsuffisantSurLeCompte_leCoffreNEstPasCredite() {
        ready(VaultLockIntent.Operation.LOCK, "0");
        when(coreBanking.moveToVaults(any(), any(), any(), any(), any()))
                .thenThrow(new VaultTransferRefusedException("INSUFFICIENT_FUNDS"));

        assertThatThrownBy(() -> lock("key-1")).isInstanceOf(VaultTransferRefusedException.class);

        assertThat(vault.getCurrentBalance()).isEqualByComparingTo("0");
        assertThat(intent.getStatus()).isEqualTo(VaultLockIntent.IntentStatus.FAILED);
        verify(ledgerRepository, never()).save(any());
    }

    @Test
    void delaiDepasse_puisNouvelEssai_memeCleCoreBankingEtPasDeSecondCodeSca() {
        ready(VaultLockIntent.Operation.LOCK, "0");
        when(coreBanking.moveToVaults(any(), any(), any(), any(), any()))
                .thenThrow(new ResourceAccessException("timeout")).thenReturn(CORE_TRANSFER);

        assertThatThrownBy(() -> lock("key-1")).isInstanceOf(ResourceAccessException.class);
        assertThat(intent.getStatus()).isEqualTo(VaultLockIntent.IntentStatus.PROCESSING);
        // une autre clé ne peut pas reprendre cette opération
        assertThatThrownBy(() -> lock("key-2")).isInstanceOf(IdempotencyKeyConflictException.class);

        lock("key-1");   // tout de suite, sans attendre

        assertThat(vault.getCurrentBalance()).isEqualByComparingTo("25.00");
        verify(coreBanking, times(2)).moveToVaults(any(), any(), any(), eq("vault-" + intentId), any());
        verify(scaProvider, times(1)).verifyChallenge(any());
    }

    @Test
    void appelEncoreEnCours_pasDeSecondAppelEnParallele() {
        ready(VaultLockIntent.Operation.LOCK, "0");
        intent.markProcessing("key-1", java.time.Duration.ofSeconds(10));
        assertThatThrownBy(() -> lock("key-1")).isInstanceOf(VaultOperationPendingException.class);
        verify(coreBanking, never()).moveToVaults(any(), any(), any(), any(), any());
    }

    @Test
    void retrait_reserveLeMontantAvantLeVirementEtEcritUneSortie() {
        ready(VaultLockIntent.Operation.UNLOCK, "40");
        when(coreBanking.returnFromVaults(any(), any(), any(), any())).thenAnswer(i -> {
            assertThat(vault.getCurrentBalance()).isEqualByComparingTo("15.00");   // déjà réservé
            return CORE_TRANSFER;
        });
        unlock("key-1");

        assertThat(vault.getCurrentBalance()).isEqualByComparingTo("15.00");
        assertThat(writtenEntry().getEntryType()).isEqualTo("UNLOCK_OUTFLOW");
        verify(coreBanking, never()).moveToVaults(any(), any(), any(), any(), any());
    }

    @Test
    void retraitRefuseParCoreBanking_leMontantRevientDansLeCoffre() {
        ready(VaultLockIntent.Operation.UNLOCK, "40");
        when(coreBanking.returnFromVaults(any(), any(), any(), any()))
                .thenThrow(new VaultTransferRefusedException("ACCOUNT_NOT_ACTIVE"));

        assertThatThrownBy(() -> unlock("key-1")).isInstanceOf(VaultTransferRefusedException.class);
        assertThat(vault.getCurrentBalance()).isEqualByComparingTo("40");
    }

    @Test
    void retraitSuperieurAuCoffre_refuseSansVirement() {
        ready(VaultLockIntent.Operation.UNLOCK, "10");
        assertThatThrownBy(() -> unlock("key-1")).isInstanceOf(VaultTransferRefusedException.class);
        verify(coreBanking, never()).returnFromVaults(any(), any(), any(), any());
        assertThat(vault.getCurrentBalance()).isEqualByComparingTo("10");
    }

    @Test
    void uneIntentionDAjoutNePeutPasServirAUnRetrait() {
        ready(VaultLockIntent.Operation.LOCK, "100");
        assertThatThrownBy(() -> unlock("key-1")).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(scaProvider);
    }

    @Test
    void compteDUnAutre_enEuros_ouBloque_refuseDesLIntention() {
        when(vaultRepository.findByIdAndUserId(vaultId, alice)).thenReturn(Optional.of(newVault(alice)));
        var request = new LockIntentRequest(new BigDecimal("25.00"), IBAN);

        account(UUID.randomUUID(), "MAD", "ACTIVE");
        assertThatThrownBy(() -> service.createLockIntent(alice, vaultId, request, "ip", TOKEN))
                .isInstanceOf(jakarta.persistence.EntityNotFoundException.class);
        account(alice, "EUR", "ACTIVE");
        assertThatThrownBy(() -> service.createLockIntent(alice, vaultId, request, "ip", TOKEN))
                .isInstanceOfSatisfying(VaultTransferRefusedException.class,
                        e -> assertThat(e.getCode()).isEqualTo("CURRENCY_MISMATCH"));
        account(alice, "MAD", "BLOCKED");
        assertThatThrownBy(() -> service.createLockIntent(alice, vaultId, request, "ip", TOKEN))
                .isInstanceOfSatisfying(VaultTransferRefusedException.class,
                        e -> assertThat(e.getCode()).isEqualTo("ACCOUNT_NOT_ACTIVE"));
        verify(intentRepository, never()).save(any());
    }

    /** Opération dont la réponse a été perdue il y a longtemps. */
    private void lostAnswer(VaultLockIntent.Operation operation, String balance) {
        ready(operation, balance);
        intent.markProcessing("key-1", java.time.Duration.ofMinutes(-5));
        when(intentRepository.findTop50ByStatusAndClaimedUntilBeforeOrderByClaimedUntilAsc(any(), any()))
                .thenReturn(List.of(intent));
    }

    @Test
    void reconciliation_virementFait_lAjoutEstTermine() {
        lostAnswer(VaultLockIntent.Operation.LOCK, "0");
        when(coreBanking.findTransfer("vault-" + intentId)).thenReturn(Optional.of(CORE_TRANSFER));
        service.reconcileUnknownOutcomes();
        assertThat(vault.getCurrentBalance()).isEqualByComparingTo("25.00");
        assertThat(intent.getStatus()).isEqualTo(VaultLockIntent.IntentStatus.CONFIRMED);
    }

    @Test
    void reconciliation_aucunVirement_leRetraitReserveEstRendu() {
        lostAnswer(VaultLockIntent.Operation.UNLOCK, "15");
        when(coreBanking.findTransfer(any())).thenReturn(Optional.empty());
        service.reconcileUnknownOutcomes();
        assertThat(vault.getCurrentBalance()).isEqualByComparingTo("40.00");
        assertThat(intent.getStatus()).isEqualTo(VaultLockIntent.IntentStatus.FAILED);
    }

    @Test
    void reconciliation_coreBankingInjoignable_rienNeChange() {
        lostAnswer(VaultLockIntent.Operation.UNLOCK, "15");
        when(coreBanking.findTransfer(any())).thenThrow(new ResourceAccessException("down"));
        service.reconcileUnknownOutcomes();
        assertThat(vault.getCurrentBalance()).isEqualByComparingTo("15");
        assertThat(intent.getStatus()).isEqualTo(VaultLockIntent.IntentStatus.PROCESSING);
    }

    private VaultLedgerEntry ledgerEntry(UUID userId, UUID vaultId, UUID intentId, String idempotencyKey) {
        VaultLedgerEntry entry = mock(VaultLedgerEntry.class);
        when(entry.getUserId()).thenReturn(userId);
        when(entry.getVaultId()).thenReturn(vaultId);
        when(entry.getIntentId()).thenReturn(intentId);
        when(entry.getIdempotencyKey()).thenReturn(idempotencyKey);
        when(entry.getAmount()).thenReturn(new BigDecimal("25.00"));
        when(entry.getEntryType()).thenReturn("LOCK_INFLOW");
        when(entry.getCreatedAt()).thenReturn(Instant.now());
        when(entry.getId()).thenReturn(UUID.randomUUID());
        return entry;
    }

    private SmartVault newVault(UUID userId) {
        return new SmartVault(
                userId, "Épargne", SmartVault.VaultType.SAVINGS, new BigDecimal("1000.00"), null);
    }
}
