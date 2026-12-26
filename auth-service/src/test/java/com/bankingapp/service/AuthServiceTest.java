package com.bankingapp.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.bankingapp.dto.RegisterRequest;
import com.bankingapp.entity.Role;
import com.bankingapp.entity.User;
import com.bankingapp.repositories.RoleRepository;
import com.bankingapp.repositories.UserRepository;
import com.bankingapp.security.JwtUtil;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private RoleRepository roleRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private AuthenticationManager authenticationManager;

    @Mock
    private JwtUtil jwtUtil;

    @InjectMocks
    private AuthService authService;

    @Test
    void register_normalizesEmailAndSavesMobileNumber() {
        when(userRepository.existsByEmail("alice@example.com")).thenReturn(false);
        when(roleRepository.findByName("ROLE_CUSTOMER"))
                .thenReturn(Optional.of(Role.builder().id(1L).name("ROLE_CUSTOMER").build()));
        when(passwordEncoder.encode("secret123")).thenReturn("encoded");
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(42L);
            return u;
        });

        RegisterRequest request = RegisterRequest.builder()
                .fullName("  Alice Smith  ")
                .email("  Alice@Example.COM ")
                .password("secret123")
                .mobileNumber("9876543210")
                .build();

        var response = authService.register(request);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        assertThat(captor.getValue().getEmail()).isEqualTo("alice@example.com");
        assertThat(captor.getValue().getFullName()).isEqualTo("Alice Smith");
        assertThat(captor.getValue().getMobileNumber()).isEqualTo("9876543210");
        assertThat(response.getEmail()).isEqualTo("alice@example.com");
    }
}
