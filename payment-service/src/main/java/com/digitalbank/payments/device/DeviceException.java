package com.digitalbank.payments.device;

/** Refus lié à un appareil, toujours rendu en 403 avec ce code (CONTRAT.md §8). */
public class DeviceException extends RuntimeException {

    public enum Code { DEVICE_SIGNATURE_INVALID, DEVICE_SIGNATURE_REQUIRED, RECENT_LOGIN_REQUIRED }

    private final Code code;

    public DeviceException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
