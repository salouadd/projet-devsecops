package com.neobank.coachservice.controller;

import com.neobank.coachservice.dto.VaultLockDTOs.*;
import com.neobank.coachservice.service.VaultLockService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.validation.annotation.Validated;

import java.util.UUID;

import static com.neobank.coachservice.security.JwtPrincipalUtils.userId;

@RestController
@Validated
@RequestMapping("/api/v1/coach/vaults/{vaultId}")
public class VaultLockController {

    private final VaultLockService lockService;

    public VaultLockController(VaultLockService lockService) {
        this.lockService = lockService;
    }

    @PostMapping("/lock-intent")
    public ResponseEntity<LockIntentResponse> createIntent(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID vaultId,
            @Valid @RequestBody LockIntentRequest request,
            HttpServletRequest servletRequest) {

        UUID userId = userId(jwt);
        String ip = servletRequest.getRemoteAddr();

        LockIntentResponse response = lockService.createLockIntent(userId, vaultId, request, ip, jwt.getTokenValue());
        return ResponseEntity.ok(response);
    }

    @PostMapping("/lock-confirm")
    public ResponseEntity<LockConfirmResponse> confirmLock(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID vaultId,
            @RequestHeader("Idempotency-Key")
            @NotBlank @Pattern(regexp = "[A-Za-z0-9._~-]{1,128}") String idempotencyKey,
            @Valid @RequestBody LockConfirmRequest request,
            HttpServletRequest servletRequest) {

        UUID userId = userId(jwt);
        String ip = servletRequest.getRemoteAddr();

        LockConfirmResponse response = lockService.confirmLock(userId, vaultId, idempotencyKey, request, ip, jwt.getTokenValue());
        return ResponseEntity.ok(response);
    }

    /** Retrait : du coffre vers un compte du client, mêmes étapes et même code SCA que l'ajout. */
    @PostMapping("/unlock-intent")
    public ResponseEntity<LockIntentResponse> createUnlockIntent(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID vaultId,
            @Valid @RequestBody LockIntentRequest request,
            HttpServletRequest servletRequest) {

        return ResponseEntity.ok(lockService.createUnlockIntent(
                userId(jwt), vaultId, request, servletRequest.getRemoteAddr(), jwt.getTokenValue()));
    }

    @PostMapping("/unlock-confirm")
    public ResponseEntity<LockConfirmResponse> confirmUnlock(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID vaultId,
            @RequestHeader("Idempotency-Key")
            @NotBlank @Pattern(regexp = "[A-Za-z0-9._~-]{1,128}") String idempotencyKey,
            @Valid @RequestBody LockConfirmRequest request,
            HttpServletRequest servletRequest) {

        return ResponseEntity.ok(lockService.confirmUnlock(
                userId(jwt), vaultId, idempotencyKey, request, servletRequest.getRemoteAddr()));
    }
}
