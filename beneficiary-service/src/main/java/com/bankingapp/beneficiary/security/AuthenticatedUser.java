package com.bankingapp.beneficiary.security;

public record AuthenticatedUser(Long userId, String email, String role) {
}
