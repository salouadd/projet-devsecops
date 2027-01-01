package com.neobank.coachservice.exception;

/** La même opération est déjà en cours d'envoi à Core Banking : à réessayer dans quelques secondes. */
public class VaultOperationPendingException extends RuntimeException {
}
