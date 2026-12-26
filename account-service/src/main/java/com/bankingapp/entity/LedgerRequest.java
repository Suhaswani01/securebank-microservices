package com.bankingapp.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;

@Entity
@Table(name = "ledger_requests")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LedgerRequest {

    @Id
    @Column(nullable = false, length = 80)
    private String idempotencyKey;

    @Column(nullable = false)
    private Long accountId;

    @Column(precision = 19, scale = 2)
    private BigDecimal amount;

    private Boolean debit;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal balanceAfter;
}
