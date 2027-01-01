package com.digitalbank.payments.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.digitalbank.payments.security.Caller;
import com.digitalbank.payments.transfer.TransferDtos.Request;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

/** La signature du téléphone est vérifiée par le serveur, sur le contenu exact du virement. */
class DeviceServiceTest {

    private final Caller alice = new Caller(UUID.randomUUID(), "jwt");
    private DeviceKeyRepository repository;
    private DeviceService service;
    private KeyPair phone;
    private DeviceKey device;

    @BeforeEach
    void setUp() throws Exception {
        repository = mock(DeviceKeyRepository.class);
        when(repository.save(any())).thenAnswer(i -> i.getArgument(0));
        service = new DeviceService(repository);
        phone = keys("secp256r1");
        device = new DeviceKey(alice.userId(), encoded(phone), "Pixel");
        when(repository.findByIdAndCustomerIdAndRevokedAtIsNull(device.getId(), alice.userId()))
                .thenReturn(Optional.of(device));
    }

    private static KeyPair keys(String curve) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec(curve));
        return generator.generateKeyPair();
    }

    private static String encoded(KeyPair keys) {
        return Base64.getEncoder().encodeToString(keys.getPublic().getEncoded());
    }

    private static String sign(KeyPair keys, String payload) throws Exception {
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(keys.getPrivate());
        signer.update(payload.getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(signer.sign());
    }

    private static String payload(String key, String amount) {
        return TransferSignature.payload(key,
                new Request("FR76 3000 6000", "de89 3704", new BigDecimal(amount), "loyer"));
    }

    private Jwt login(int secondsAgo) {
        Instant issued = Instant.now().minusSeconds(secondsAgo);
        return Jwt.withTokenValue("t").header("alg", "RS256").claim("userId", alice.userId().toString())
                .issuedAt(issued).expiresAt(issued.plusSeconds(900)).build();
    }

    private void refused(String deviceId, String signature, String payload) {
        assertThatThrownBy(() -> service.authenticate(alice, deviceId, signature, payload))
                .isInstanceOfSatisfying(DeviceException.class,
                        e -> assertThat(e.code()).isEqualTo(DeviceException.Code.DEVICE_SIGNATURE_INVALID));
    }

    /** Même texte que TransferSignerTest de l'app mobile : les deux côtés doivent rester identiques. */
    @Test
    void texteSigne_formatExact() {
        assertThat(payload("k1", "25")).isEqualTo("v1\nINTERNAL\nk1\nFR7630006000\nDE893704\n25.00\nloyer");
    }

    @Test
    void signatureJuste_lAppelantEstSigneParLAppareil() throws Exception {
        String payload = payload("k1", "25.00");
        assertThat(service.authenticate(alice, device.getId().toString(), sign(phone, payload), payload)
                .signedDeviceId()).isEqualTo(device.getId());
    }

    @Test
    void sansEnTete_lAppelantResteNonSigne() {
        assertThat(service.authenticate(alice, null, null, "x").signedDeviceId()).isNull();
    }

    @Test
    void montantModifie_cleReutilisee_autreTelephone_ouEnTeteIncomplet_refuses() throws Exception {
        String id = device.getId().toString();
        String signature = sign(phone, payload("k1", "25.00"));
        refused(id, signature, payload("k1", "2500.00"));
        refused(id, signature, payload("k2", "25.00"));
        refused(id, sign(keys("secp256r1"), payload("k1", "25.00")), payload("k1", "25.00"));
        refused(id, "pas du base64 !", payload("k1", "25.00"));
        refused(id, null, payload("k1", "25.00"));
        refused(null, signature, payload("k1", "25.00"));
        refused("pas-un-uuid", signature, payload("k1", "25.00"));
        refused(UUID.randomUUID().toString(), signature, payload("k1", "25.00"));   // révoqué ou d'un autre client
    }

    @Test
    void enrolement_exigeUneConnexionRecenteEtUneCleP256() throws Exception {
        assertThat(service.enroll(login(30), encoded(phone), " Pixel ").getName()).isEqualTo("Pixel");
        assertThatThrownBy(() -> service.enroll(login(600), encoded(phone), "Pixel"))
                .isInstanceOfSatisfying(DeviceException.class,
                        e -> assertThat(e.code()).isEqualTo(DeviceException.Code.RECENT_LOGIN_REQUIRED));
        String p384 = encoded(keys("secp384r1"));
        assertThatThrownBy(() -> service.enroll(login(30), p384, "Pixel")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.enroll(login(30), "AAAA", "Pixel")).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void memeCleRenvoyee_pasDeDoublon_etLeSixiemeTelephoneRemplaceLePlusAncien() {
        List<DeviceKey> active = new ArrayList<>(List.of(device));
        when(repository.findByCustomerIdAndRevokedAtIsNullOrderByCreatedAtAsc(alice.userId())).thenReturn(active);
        assertThat(service.enroll(login(30), encoded(phone), "Pixel")).isSameAs(device);
        verify(repository, never()).save(any());

        for (int i = 0; i < 4; i++) {
            active.add(new DeviceKey(alice.userId(), "autre" + i, "Tel " + i));
        }
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(
                () -> service.enroll(login(30), encoded(keys("secp256r1")), "Nouveau"));
        assertThat(active.stream().filter(d -> d.getRevokedAt() != null)).containsExactly(device);
    }

    @Test
    void revocation_exigeAussiUneConnexionRecente() {
        assertThatThrownBy(() -> service.revoke(login(600), device.getId())).isInstanceOf(DeviceException.class);
        service.revoke(login(30), device.getId());
        assertThat(device.getRevokedAt()).isNotNull();
    }
}
