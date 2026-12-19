package com.bankingapp.controller;

import com.bankingapp.dto.CreateStaffRequest;
import com.bankingapp.dto.LoginRequest;
import com.bankingapp.dto.LoginResponse;
import com.bankingapp.dto.RegisterRequest;
import com.bankingapp.dto.RegisterResponse;
import com.bankingapp.service.AuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/register")
    public ResponseEntity<RegisterResponse> register(@Valid @RequestBody RegisterRequest request) {
        RegisterResponse response = authService.register(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        LoginResponse response = authService.login(request);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/admin/users")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<RegisterResponse> createStaff(@Valid @RequestBody CreateStaffRequest request) {
        RegisterResponse response = authService.createStaff(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }
}