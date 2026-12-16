package com.bankingapp.notificationservice.security;

public record AuthenticatedUser(Long userId, String email, String role) {
}
