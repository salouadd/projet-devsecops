package com.digitalbank.payments.transfer;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import com.digitalbank.payments.device.DeviceService;
import com.digitalbank.payments.device.TransferSignature;
import com.digitalbank.payments.security.Caller;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

/** Identité de l'appelant = claim userId du JWT vérifié (CONTRAT.md §2), jamais l'en-tête X-User-Id. */
@RestController
@RequestMapping("/payments/transfers/sepa")
public class SepaTransferController {
    private final SepaTransferService service;
    private final DeviceService devices;

    public SepaTransferController(SepaTransferService service, DeviceService devices) {
        this.service = service;
        this.devices = devices;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TransferDtos.Response send(@AuthenticationPrincipal Jwt jwt,
                                      @RequestHeader("Idempotency-Key") String idempotencyKey,
                                      @RequestHeader(value = "X-Device-Id", required = false) String deviceId,
                                      @RequestHeader(value = "X-Device-Signature", required = false) String signature,
                                      @Valid @RequestBody SepaRequest req) {
        Caller caller = devices.authenticate(Caller.verified(jwt), deviceId, signature,
                TransferSignature.payload(TransferType.SEPA, idempotencyKey, req));
        return service.send(caller, idempotencyKey, req);
    }
}