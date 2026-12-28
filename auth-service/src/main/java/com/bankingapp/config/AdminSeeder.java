package com.bankingapp.config;

import java.util.HashSet;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import com.bankingapp.entity.Role;
import com.bankingapp.entity.User;
import com.bankingapp.repositories.RoleRepository;
import com.bankingapp.repositories.UserRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class AdminSeeder {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;

    @Value("${ADMIN_EMAIL:}")
    private String adminEmail;

    @Value("${ADMIN_PASSWORD:}")
    private String adminPassword;

    @EventListener(ApplicationReadyEvent.class)
    public void seedAdmin() {
        if (adminEmail.isBlank() || adminPassword.isBlank()) {
            log.warn("ADMIN_EMAIL or ADMIN_PASSWORD not set, admin seed skipped");
            return;
        }
        String normalizedEmail = adminEmail.trim().toLowerCase(java.util.Locale.ROOT);
        try {
            var existingOpt = userRepository.findByEmail(normalizedEmail);
            if (existingOpt.isPresent()) {
                boolean isAdmin = existingOpt.get().getRoles().stream()
                        .anyMatch(r -> "ROLE_ADMIN".equals(r.getName()));
                if (isAdmin) {
                    log.info("Admin user already exists, seed skipped");
                } else {
                    log.warn("ADMIN_EMAIL already belongs to a non-admin user; admin seed skipped");
                }
                return;
            }
            Role adminRole = roleRepository.findByName("ROLE_ADMIN")
                    .orElseGet(() -> roleRepository.save(Role.builder().name("ROLE_ADMIN").build()));

            User admin = User.builder()
                    .fullName("System Admin")
                    .email(normalizedEmail)
                    .password(passwordEncoder.encode(adminPassword))
                    .roles(new HashSet<>(Set.of(adminRole)))
                    .build();

            userRepository.save(admin);
            log.info("Admin user created");
        } catch (Exception e) {
            log.error("Admin seed failed", e);
        }
    }
}