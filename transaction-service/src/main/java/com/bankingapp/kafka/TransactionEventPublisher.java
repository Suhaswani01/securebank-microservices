package com.bankingapp.kafka;

import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import com.bankingapp.event.TransactionCompletedEvent;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class TransactionEventPublisher {
    private final KafkaTemplate<String, Object> kafkaTemplate;

    public void publish(TransactionCompletedEvent event) {
        kafkaTemplate.send("transaction-events",
                String.valueOf(event.fromUserId()), event)
                .whenComplete((result, ex) -> {
                    if (ex != null) {
                        log.error("Failed to publish transaction event {}", event.referenceId(), ex);
                    }
                });
    }
}