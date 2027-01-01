package com.digitalbank.payments.device;

import com.digitalbank.payments.security.Caller;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/payments/devices")
public class DeviceController {

    public record EnrollRequest(@NotBlank @Size(max = 512) String publicKey, @NotBlank @Size(max = 80) String name) {}

    public record DeviceResponse(UUID id, String name, Instant createdAt) {
        static DeviceResponse from(DeviceKey device) {
            return new DeviceResponse(device.getId(), device.getName(), device.getCreatedAt());
        }
    }

    private final DeviceService service;

    public DeviceController(DeviceService service) { this.service = service; }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DeviceResponse enroll(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody EnrollRequest request) {
        return DeviceResponse.from(service.enroll(jwt, request.publicKey(), request.name()));
    }

    @GetMapping
    public List<DeviceResponse> list(@AuthenticationPrincipal Jwt jwt) {
        return service.list(Caller.from(jwt).userId()).stream().map(DeviceResponse::from).toList();
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        service.revoke(jwt, id);
    }
}
