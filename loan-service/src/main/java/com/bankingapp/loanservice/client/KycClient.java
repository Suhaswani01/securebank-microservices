package com.bankingapp.loanservice.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

@FeignClient(name = "kyc-service")
public interface KycClient {

    @GetMapping("/api/kyc/internal/users/{userId}")
    KycStatusView status(@PathVariable Long userId);
}
