package com.neobank.identityservice.repository;

import com.neobank.identityservice.model.KycRecord;
import com.neobank.identityservice.model.KycStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface KycRecordRepository extends JpaRepository<KycRecord, UUID> {
    List<KycRecord> findByUserId(UUID userId);
    List<KycRecord> findByVerificationStatus(KycStatus verificationStatus);
    boolean existsByDocumentNumberHashAndVerificationStatusAndUserIdNot(String documentNumberHash, KycStatus status, UUID userId);

    /**
     * Verrou de transaction sur une pièce (son empreinte) : deux validations simultanées de la même pièce passent
     * l'une après l'autre, la seconde voit donc le résultat de la première. Libéré au commit ou au rollback.
     */
    @Query(value = "select pg_advisory_xact_lock(hashtextextended(:documentNumberHash, 0)), 1", nativeQuery = true)
    List<Object[]> lockDocumentNumber(@Param("documentNumberHash") String documentNumberHash);
}