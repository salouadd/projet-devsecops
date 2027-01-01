package com.digitalbank.payments.device;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeviceKeyRepository extends JpaRepository<DeviceKey, UUID> {
    List<DeviceKey> findByCustomerIdAndRevokedAtIsNullOrderByCreatedAtAsc(UUID customerId);

    Optional<DeviceKey> findByIdAndCustomerIdAndRevokedAtIsNull(UUID id, UUID customerId);

    /** Révoqués compris : révoquer son téléphone ne doit pas supprimer la protection. */
    boolean existsByCustomerId(UUID customerId);
}
