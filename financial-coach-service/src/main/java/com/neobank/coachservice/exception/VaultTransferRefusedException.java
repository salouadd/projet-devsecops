package com.neobank.coachservice.exception;

/** Core Banking a refusé le virement d'un coffre : rien n'a bougé. Le code est celui de CONTRAT.md §8. */
public class VaultTransferRefusedException extends RuntimeException {

    private final String code;

    public VaultTransferRefusedException(String code) {
        super("Core Banking refused the vault transfer: " + code);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
