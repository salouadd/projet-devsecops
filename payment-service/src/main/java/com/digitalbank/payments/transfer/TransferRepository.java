package com.digitalbank.payments.transfer;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

public interface TransferRepository extends JpaRepository<Transfer, UUID> {
    Optional<Transfer> findByCustomerIdAndIdempotencyKey(UUID customerId, String idempotencyKey);

    Optional<Transfer> findByIdAndCustomerId(UUID id, UUID customerId);

    List<Transfer> findTop50ByCustomerIdOrderByCreatedAtDesc(UUID customerId);

    // Ordres non signés par un téléphone, sauf ceux qui ont échoué (argent non déplacé ou remboursé)
    @Query("""
            select coalesce(sum(t.amount), 0) from Transfer t
            where t.customerId = :customerId and t.signedDeviceId is null and t.createdAt >= :since
              and t.status <> com.digitalbank.payments.transfer.TransferStatus.FAILED
            """)
    BigDecimal sumUnsignedSince(@Param("customerId") UUID customerId, @Param("since") Instant since);

    List<Transfer> findByTypeAndStatus(TransferType type, TransferStatus status);

    // Locks the transfer row so two processes can never settle the same transfer.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Transfer t where t.id = :id")
    Optional<Transfer> lockById(@Param("id") UUID id);
}