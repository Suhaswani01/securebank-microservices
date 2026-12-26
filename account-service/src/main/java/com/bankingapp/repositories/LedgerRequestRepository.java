package com.bankingapp.repositories;

import com.bankingapp.entity.LedgerRequest;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LedgerRequestRepository extends JpaRepository<LedgerRequest, String> {
}
