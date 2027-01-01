package com.digitalbank.payments.device;

import com.digitalbank.payments.beneficiary.IbanValidator;
import com.digitalbank.payments.transfer.SepaRequest;
import com.digitalbank.payments.transfer.TransferDtos;
import com.digitalbank.payments.transfer.TransferType;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Texte exact signé par le téléphone. Changer le montant, le compte, le destinataire, le motif ou la clé d'idempotence
 * rend la signature invalide. Le même texte est construit dans l'app : mobile/.../TransferSigner.kt.
 */
public final class TransferSignature {

    private TransferSignature() {}

    public static String payload(String idempotencyKey, TransferDtos.Request req) {
        return payload(TransferType.INTERNAL, idempotencyKey, req.sourceIban(),
                IbanValidator.normalize(req.destinationIban()), req.amount(), req.reference());
    }

    public static String payload(TransferType type, String idempotencyKey, SepaRequest req) {
        return payload(type, idempotencyKey, req.sourceIban(), req.beneficiaryId().toString(), req.amount(),
                req.reference());
    }

    private static String payload(TransferType type, String idempotencyKey, String sourceIban, String destination,
                                  BigDecimal amount, String reference) {
        // Le motif, seul champ libre, est en dernier : il ne peut pas se faire passer pour un autre champ
        return String.join("\n", "v1", type.name(), idempotencyKey, IbanValidator.normalize(sourceIban), destination,
                amount.setScale(2, RoundingMode.UNNECESSARY).toPlainString(), reference == null ? "" : reference);
    }
}
