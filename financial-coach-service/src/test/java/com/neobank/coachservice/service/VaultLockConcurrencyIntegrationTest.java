package com.neobank.coachservice.service;

import com.neobank.coachservice.dto.VaultLockDTOs.LockConfirmRequest;
import com.neobank.coachservice.model.SmartVault;
import com.neobank.coachservice.model.VaultLockIntent;
import com.neobank.coachservice.repository.SmartVaultRepository;
import com.neobank.coachservice.repository.VaultLedgerEntryRepository;
import com.neobank.coachservice.repository.VaultLockIntentRepository;
import com.neobank.coachservice.sca.ScaProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {
        "security.jwt.issuer=https://identity.example.test",
        "security.jwt.audience=financial-coach-service"
})
class VaultLockConcurrencyIntegrationTest {

    @Autowired
    private VaultLockService vaultLockService;

    @Autowired
    private SmartVaultRepository vaultRepository;

    @Autowired
    private VaultLockIntentRepository intentRepository;

    @Autowired
    private VaultLedgerEntryRepository ledgerRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private ScaProvider scaProvider;

    @MockitoBean
    private com.neobank.coachservice.client.CoreBankingVaultClient coreBanking;

    @Test
    void simultaneousConfirmationsWithSameKeyCreditVaultAndLedgerOnce() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID vaultId;
        UUID intentId;
        String idempotencyKey = "concurrency-" + UUID.randomUUID();
        BigDecimal amount = new BigDecimal("125.50");

        SmartVault vault = vaultRepository.saveAndFlush(new SmartVault(
                userId, "Concurrency test", SmartVault.VaultType.SAVINGS, new BigDecimal("1000.00"), null));
        vaultId = vault.getId();
        VaultLockIntent intent = intentRepository.saveAndFlush(new VaultLockIntent(
                VaultLockIntent.Operation.LOCK, userId, vaultId, amount, "FR7630006000011234567890189", "concurrency-challenge", Instant.now().plusSeconds(120)));
        intentId = intent.getId();
        when(scaProvider.verifyChallenge(any())).thenReturn(true);
        UUID coreTransferId = UUID.randomUUID();
        when(coreBanking.moveToVaults(any(), any(), any(), any(), any())).thenAnswer(i -> {
            Thread.sleep(500);   // le temps que l'autre requête arrive
            return coreTransferId;
        });

        try {
            LockConfirmRequest request = new LockConfirmRequest(intentId, "123456");
            CompletableFuture<?> first = CompletableFuture.supplyAsync(() ->
                    vaultLockService.confirmLock(userId, vaultId, idempotencyKey, request, "127.0.0.1", "client-jwt"));
            CompletableFuture<?> second = CompletableFuture.supplyAsync(() ->
                    vaultLockService.confirmLock(userId, vaultId, idempotencyKey, request, "127.0.0.1", "client-jwt"));

// La requête arrivée pendant le virement reçoit « en cours » ; renvoyée ensuite, elle donne le même résultat
            int inProgress = 0;
            for (CompletableFuture<?> call : java.util.List.of(first, second)) {
                try {
                    call.get(20, TimeUnit.SECONDS);
                } catch (java.util.concurrent.ExecutionException e) {
                    assertThat(e.getCause()).isInstanceOf(
                            com.neobank.coachservice.exception.VaultOperationPendingException.class);
                    inProgress++;
                }
            }
            assertThat(inProgress).isEqualTo(1);
            assertThat(vaultLockService.confirmLock(userId, vaultId, idempotencyKey, request, "127.0.0.1", "client-jwt")
                    .status()).isEqualTo("COMPLETED_IDEMPOTENT_REPLAY");
            verify(coreBanking, times(1)).moveToVaults(any(), any(), any(), any(), any());

            assertThat(vaultRepository.findByIdAndUserId(vaultId, userId))
                    .get()
                    .extracting(SmartVault::getCurrentBalance)
                    .isEqualTo(new BigDecimal("125.50"));
            assertThat(ledgerRepository.findByUserIdAndIdempotencyKey(userId, idempotencyKey))
                    .isPresent()
                    .get()
                    .extracting(entry -> entry.getIntentId())
                    .isEqualTo(intentId);
            assertThat(jdbcTemplate.queryForObject(
                    "select count(*) from vault_ledger_entries where user_id = ? and idempotency_key = ?",
                    Integer.class, userId, idempotencyKey)).isEqualTo(1);
            verify(scaProvider, times(1)).verifyChallenge(any());
        } finally {
            jdbcTemplate.update("delete from audit_logs where user_id = ?", userId);
            jdbcTemplate.update("delete from vault_ledger_entries where user_id = ?", userId);
            jdbcTemplate.update("delete from vault_lock_intents where user_id = ?", userId);
            jdbcTemplate.update("delete from smart_vaults where user_id = ?", userId);
        }
    }
}
