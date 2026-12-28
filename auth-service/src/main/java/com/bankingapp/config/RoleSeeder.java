package com.bankingapp.config;

import com.bankingapp.entity.Role;
import com.bankingapp.repositories.RoleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class RoleSeeder implements CommandLineRunner {

    private final RoleRepository roleRepository;

    @Override
    public void run(String... args) throws Exception {
        seedRole("ROLE_CUSTOMER");
        seedRole("ROLE_EMPLOYEE");
        seedRole("ROLE_ADMIN");
    }

    private void seedRole(String roleName) {
        if (roleRepository.findByName(roleName).isPresent()) {
            return;
        }
        try {
            Role role = Role.builder()
                    .name(roleName)
                    .build();
            roleRepository.save(role);
            log.info("Seeded role: {}", roleName);
        } catch (DataIntegrityViolationException ex) {
            log.debug("Role {} already seeded by another instance", roleName);
        }
    }
}