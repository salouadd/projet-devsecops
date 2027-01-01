package com.neobank.coachservice.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Chaque minute, termine les opérations de coffre dont la réponse de Core Banking a été perdue. */
@Component
public class VaultReconciliationScheduler {

    private final VaultLockService vaults;

    public VaultReconciliationScheduler(VaultLockService vaults) {
        this.vaults = vaults;
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void reconcile() {
        vaults.reconcileUnknownOutcomes();
    }
}
