package com.bankingapp.notificationservice.repositories;

import com.bankingapp.notificationservice.entity.Notification;
import com.bankingapp.notificationservice.entity.NotificationType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface NotificationRepository extends JpaRepository<Notification, Long> {
    List<Notification> findByUserIdOrderByCreatedAtDesc(Long userId);
    Optional<Notification> findByUserIdAndTypeAndReferenceId(Long userId, NotificationType type, String referenceId);
}