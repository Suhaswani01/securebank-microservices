package com.bankingapp.kycservice.repositories;

import com.bankingapp.kycservice.entity.KycRecord;
import com.bankingapp.kycservice.entity.KycStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface KycRepository extends JpaRepository<KycRecord, Long> {
    Optional<KycRecord> findByUserId(Long userId);
    List<KycRecord> findByStatus(KycStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT k FROM KycRecord k WHERE k.userId = :userId")
    Optional<KycRecord> findByUserIdForUpdate(@Param("userId") Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT k FROM KycRecord k WHERE k.id = :id")
    Optional<KycRecord> findByIdForUpdate(@Param("id") Long id);
}