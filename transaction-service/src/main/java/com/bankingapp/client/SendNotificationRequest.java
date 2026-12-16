package com.bankingapp.client;

public record SendNotificationRequest(Long userId, String type, String message) {
}