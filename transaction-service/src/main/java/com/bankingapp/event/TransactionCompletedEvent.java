package com.bankingapp.event;

import java.math.BigDecimal;

public record TransactionCompletedEvent(
        String referenceId,
        String type,
        BigDecimal amount,
        Long fromUserId,
        Long toUserId
) {}