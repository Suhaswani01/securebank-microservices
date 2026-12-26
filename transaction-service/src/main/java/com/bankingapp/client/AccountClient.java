package com.bankingapp.client;

import java.math.BigDecimal;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@FeignClient(name = "account-service")
public interface AccountClient {

    @PostMapping("/api/accounts/internal/{id}/debit")
    ResponseEntity<BigDecimal> debit(@PathVariable Long id, @RequestBody BalanceUpdateRequest request);

    @PostMapping("/api/accounts/internal/{id}/credit")
    ResponseEntity<BigDecimal> credit(@PathVariable Long id, @RequestBody BalanceUpdateRequest request);

    @PostMapping("/api/accounts/internal/{id}/compensate")
    ResponseEntity<BigDecimal> compensate(@PathVariable Long id, @RequestBody CompensateRequest request);

    @GetMapping("/api/accounts/internal/idempotency/{key}")
    ResponseEntity<BigDecimal> postedBalance(@PathVariable String key);

    @GetMapping("/api/accounts/internal/{id}")
    AccountInfo getAccount(@PathVariable Long id);
}
