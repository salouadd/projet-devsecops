package com.digitalbank.payments.device;

import com.digitalbank.payments.device.DeviceException.Code;
import com.digitalbank.payments.transfer.Transfer;
import com.digitalbank.payments.transfer.TransferRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Un client qui a enrôlé un téléphone ne peut plus virer de grosses sommes sans lui : les virements non signés (site
 * web, ou mot de passe volé) sont plafonnés sur 24 h glissantes, tous virements confondus. Un client qui n'a jamais
 * utilisé l'app mobile n'est pas concerné.
 */
@Component
public class UnsignedTransferPolicy {

    private final DeviceKeyRepository devices;
    private final TransferRepository transfers;
    private final BigDecimal dailyLimit;

    public UnsignedTransferPolicy(DeviceKeyRepository devices, TransferRepository transfers,
                                  @Value("${payments.unsigned-daily-limit}") BigDecimal dailyLimit) {
        this.devices = devices;
        this.transfers = transfers;
        this.dailyLimit = dailyLimit;
    }

    /**
     * À appeler quand l'ordre est DÉJÀ enregistré : il est dans la somme. Deux virements simultanés se voient donc
     * l'un l'autre, et ne peuvent pas passer ensemble au-dessus du plafond.
     */
    public void check(Transfer order) {
        if (order.getSignedDeviceId() != null || !devices.existsByCustomerId(order.getCustomerId())) {
            return;
        }
        BigDecimal total = transfers.sumUnsignedSince(order.getCustomerId(), Instant.now().minus(Duration.ofHours(24)));
        if (total.compareTo(dailyLimit) > 0) {
            throw new DeviceException(Code.DEVICE_SIGNATURE_REQUIRED,
                    "Au-delà de " + dailyLimit.toPlainString() + " par 24 h, faites ce virement dans l'application mobile.");
        }
    }
}
