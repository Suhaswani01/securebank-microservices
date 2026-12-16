package com.bankingapp.notificationservice.event;

import lombok.*;

import java.math.BigDecimal;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class TransactionCompletedEvent {
    private String referenceId;
    private String type;
    private BigDecimal amount;
    private Long fromUserId;
    private Long toUserId;
}