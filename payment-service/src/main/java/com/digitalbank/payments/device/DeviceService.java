package com.digitalbank.payments.device;

import com.digitalbank.payments.device.DeviceException.Code;
import com.digitalbank.payments.security.Caller;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Enrôlement des téléphones et vérification de leur signature (ECDSA P-256, SHA-256). */
@Service
public class DeviceService {

    static final int MAX_ACTIVE_DEVICES = 5;
    /** Un jeton volé plus vieux que ça ne permet pas d'enrôler le téléphone du voleur. */
    static final Duration RECENT_LOGIN = Duration.ofMinutes(5);

    private final DeviceKeyRepository devices;

    public DeviceService(DeviceKeyRepository devices) {
        this.devices = devices;
    }

    @Transactional
    public DeviceKey enroll(Jwt jwt, String publicKey, String name) {
        UUID customerId = Caller.from(jwt).userId();
        requireRecentLogin(jwt);
        parse(publicKey);
        List<DeviceKey> active = devices.findByCustomerIdAndRevokedAtIsNullOrderByCreatedAtAsc(customerId);
        for (DeviceKey device : active) {
            if (device.getPublicKey().equals(publicKey)) {
                return device;   // même clé renvoyée (réponse perdue) : pas de doublon
            }
        }
        // Au-delà de 5, les plus anciens sont remplacés : une réinstallation de l'app crée une nouvelle clé
        active.stream().limit(Math.max(0, active.size() - MAX_ACTIVE_DEVICES + 1)).forEach(DeviceKey::revoke);
        return devices.save(new DeviceKey(customerId, publicKey, name.strip()));
    }

    @Transactional(readOnly = true)
    public List<DeviceKey> list(UUID customerId) {
        return devices.findByCustomerIdAndRevokedAtIsNullOrderByCreatedAtAsc(customerId);
    }

    @Transactional
    public void revoke(Jwt jwt, UUID deviceId) {
        UUID customerId = Caller.from(jwt).userId();
        requireRecentLogin(jwt);
        devices.findByIdAndCustomerIdAndRevokedAtIsNull(deviceId, customerId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Device not found"))
                .revoke();
    }

    /**
     * Sans en-tête de signature : l'appelant reste « non signé » (site web), voir {@link UnsignedTransferPolicy}.
     * Avec : la signature doit être juste, sinon 403. Une signature fausse n'est jamais traitée comme absente.
     */
    public Caller authenticate(Caller caller, String deviceId, String signature, String payload) {
        if (deviceId == null && signature == null) {
            return caller;
        }
        DeviceKey device = find(caller.userId(), deviceId);
        if (device == null || !verifies(device, signature, payload)) {
            throw new DeviceException(Code.DEVICE_SIGNATURE_INVALID,
                    "La signature de cet appareil n'est pas valide. Reconnectez-vous dans l'application mobile.");
        }
        return caller.signedBy(device.getId());
    }

    private DeviceKey find(UUID customerId, String deviceId) {
        try {
            return deviceId == null ? null
                    : devices.findByIdAndCustomerIdAndRevokedAtIsNull(UUID.fromString(deviceId), customerId).orElse(null);
        } catch (IllegalArgumentException notAUuid) {
            return null;
        }
    }

    private static boolean verifies(DeviceKey device, String signature, String payload) {
        if (signature == null) {
            return false;
        }
        try {
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(parse(device.getPublicKey()));
            verifier.update(payload.getBytes(StandardCharsets.UTF_8));
            return verifier.verify(Base64.getDecoder().decode(signature));
        } catch (GeneralSecurityException | IllegalArgumentException malformed) {
            return false;
        }
    }

    private static PublicKey parse(String publicKey) {
        try {
            PublicKey key = KeyFactory.getInstance("EC")
                    .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(publicKey)));
            if (key instanceof ECPublicKey ec && ec.getParams().getOrder().bitLength() == 256) {
                return key;
            }
        } catch (GeneralSecurityException | IllegalArgumentException malformed) {
            // même réponse ci-dessous
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid public key");
    }

    private static void requireRecentLogin(Jwt jwt) {
        Instant issuedAt = jwt.getIssuedAt();
        if (issuedAt == null || issuedAt.isBefore(Instant.now().minus(RECENT_LOGIN))) {
            throw new DeviceException(Code.RECENT_LOGIN_REQUIRED, "Reconnectez-vous pour gérer vos appareils.");
        }
    }
}
