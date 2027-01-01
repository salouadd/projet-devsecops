package com.neobank.coachservice.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public class VaultLockDTOs {

    public record LockIntentRequest(
            @NotNull(message = "Le montant est obligatoire")
            @DecimalMin(value = "1.00", message = "Le montant minimum est de 1.00 MAD")
            @DecimalMax(value = "50000.00", message = "Le montant maximum est de 50 000 MAD")
            @Digits(integer = 5, fraction = 2, message = "Le montant doit avoir au maximum deux décimales")
            BigDecimal amount,

            // Compte du client débité (ajout) ou crédité (retrait)
            @NotBlank(message = "Le compte bancaire est obligatoire")
            @Size(max = 42, message = "Le numéro de compte est trop long")
            String accountNumber
    ) {
    }

    public record LockIntentResponse(
            UUID intentId,
            UUID vaultId,
            BigDecimal amount,
            String scaChallengeMethod,
            Instant expiresAt
    ) {
    }

    public record LockConfirmRequest(
            @NotNull(message = "L'identifiant d'intention est obligatoire")
            UUID intentId,

            @NotBlank(message = "Le code SCA (MFA) est obligatoire")
            @Pattern(regexp = "[0-9]{6}", message = "Le code SCA doit comporter exactement 6 chiffres")
            String scaCode
    ) {
    }

    public record LockConfirmResponse(
            UUID transactionId,
            UUID vaultId,
            BigDecimal transferredAmount,
            BigDecimal newVaultBalance,
            Instant executedAt,
            String status
    ) {
    }
}