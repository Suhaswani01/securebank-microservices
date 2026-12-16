package com.bankingapp.kafka;

import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import com.bankingapp.event.TransactionCompletedEvent;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class TransactionEventPublisher {
    private final KafkaTemplate<String, Object> kafkaTemplate;

    public void publish(TransactionCompletedEvent event) {
        kafkaTemplate.send("transaction-events",
                String.valueOf(event.fromUserId()), event);
    }
}