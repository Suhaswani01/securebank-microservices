package com.bankingapp.loanservice.repositories;

import com.bankingapp.loanservice.entity.Loan;
import com.bankingapp.loanservice.entity.LoanStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface LoanRepository extends JpaRepository<Loan, Long> {
    List<Loan> findByUserId(Long userId);
    Optional<Loan> findByIdAndUserId(Long id, Long userId);
    List<Loan> findByStatus(LoanStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT l FROM Loan l WHERE l.id = :id")
    Optional<Loan> findByIdForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT l FROM Loan l WHERE l.id = :id AND l.userId = :userId")
    Optional<Loan> findByIdAndUserIdForUpdate(@Param("id") Long id, @Param("userId") Long userId);
}