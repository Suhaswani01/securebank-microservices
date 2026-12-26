package com.bankingapp.notificationservice.event;

import com.bankingapp.notificationservice.dto.SendNotificationRequest;
import com.bankingapp.notificationservice.entity.NotificationType;
import com.bankingapp.notificationservice.service.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@RequiredArgsConstructor
public class TransactionEventConsumer {

    private final NotificationService notificationService;

    @KafkaListener(topics = "transaction-events", groupId = "notification-group")
    public void handle(TransactionCompletedEvent event) {
        if (event == null) {
            log.warn("Received null transaction event, skipping");
            return;
        }
        log.info("Received transaction event {}", event.getReferenceId());

        if (event.getFromUserId() != null) {
            notificationService.send(SendNotificationRequest.builder()
                    .userId(event.getFromUserId())
                    .type(NotificationType.MONEY_TRANSFERRED)
                    .message("₹" + event.getAmount() + " transferred successfully. Ref: " + event.getReferenceId())
                    .build());
        }

        if (event.getToUserId() != null) {
            notificationService.send(SendNotificationRequest.builder()
                    .userId(event.getToUserId())
                    .type(NotificationType.MONEY_RECEIVED)
                    .message("₹" + event.getAmount() + " received in your account. Ref: " + event.getReferenceId())
                    .build());
        }
    }
}