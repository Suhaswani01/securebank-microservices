package com.bankingapp.service;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.bankingapp.dto.AccountResponse;
import com.bankingapp.dto.CreateAccountRequest;
import com.bankingapp.entity.Account;
import com.bankingapp.entity.AccountStatus;
import com.bankingapp.entity.LedgerRequest;
import com.bankingapp.exception.AccountNotActiveException;
import com.bankingapp.exception.AccountNotFoundException;
import com.bankingapp.exception.IdempotencyConflictException;
import com.bankingapp.exception.InsufficientBalanceException;
import com.bankingapp.repositories.AccountRepository;
import com.bankingapp.repositories.LedgerRequestRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AccountService {

    private final AccountRepository accountRepository;
    private final LedgerRequestRepository ledgerRequestRepository;
    private static final SecureRandom RANDOM = new SecureRandom();

    public AccountResponse createAccount(Long userId, CreateAccountRequest request) {

        Account account = Account.builder()
                .userId(userId)
               
                .accountNumber(generateUniqueAccountNumber())
                .accountType(request.getAccountType())
                .balance(BigDecimal.ZERO)
                .status(AccountStatus.ACTIVE)
                .build();

        Account saved = accountRepository.save(account);
        return toResponse(saved);
    }

    public List<AccountResponse> getMyAccounts(Long userId) {
        return accountRepository.findByUserId(userId).stream()
                .map(this::toResponse)
                .toList();
    }

    public AccountResponse getAccountForUser(Long accountId, Long userId) {
        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new AccountNotFoundException("Account not found"));

        if (!account.getUserId().equals(userId)) {
            // Don't say "forbidden" - that confirms the account exists.
            // Treat it the same as not found.
            throw new AccountNotFoundException("Account not found");
        }

        return toResponse(account);
    }

    private String generateUniqueAccountNumber() {
        String accountNumber;
        do {
            accountNumber = "AC" + (100000000 + RANDOM.nextInt(900000000));
        } while (accountRepository.existsByAccountNumber(accountNumber));
        return accountNumber;
    }

    private AccountResponse toResponse(Account account) {
        return AccountResponse.builder()
                .id(account.getId())
                .userId(account.getUserId())
                .accountNumber(account.getAccountNumber())
                .accountType(account.getAccountType())
                .balance(account.getBalance())
                .status(account.getStatus())
                .build();
    }
    public BigDecimal getBalance(Long accountId, Long userId) {
        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new AccountNotFoundException("Account not found"));

        if (!account.getUserId().equals(userId)) {
            throw new AccountNotFoundException("Account not found");
        }

        return account.getBalance();
    }

    public AccountResponse updateStatus(Long accountId, AccountStatus newStatus) {
        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new AccountNotFoundException("Account not found"));

        if (account.getStatus() == AccountStatus.CLOSED && newStatus != AccountStatus.CLOSED) {
            throw new IllegalStateException("Closed account cannot be reopened");
        }
        if (newStatus == AccountStatus.CLOSED && account.getBalance().compareTo(BigDecimal.ZERO) != 0) {
            throw new IllegalStateException("Account balance must be zero before closing");
        }

        account.setStatus(newStatus);
        Account updated = accountRepository.save(account);
        return toResponse(updated);
    }
    @Transactional
    public BigDecimal debit(Long accountId, BigDecimal amount, String idempotencyKey) {
        return apply(accountId, amount, idempotencyKey, true);
    }

    @Transactional
    public BigDecimal credit(Long accountId, BigDecimal amount, String idempotencyKey) {
        return apply(accountId, amount, idempotencyKey, false);
    }

    /**
     * Puts the amount back and removes the original debit key so a retry can run again.
     * If the original debit is already gone and the refund key exists, returns the stored balance
     * so retrying the refund call itself is idempotent. If the caller retried the transfer and
     * created a new debit under the same key, the new debit is refunded and the refund row updated.
     */
    @Transactional
    public BigDecimal compensate(Long accountId, BigDecimal amount, String refundKey, String originalKey) {
        Account account = lockAccount(accountId);
        LedgerRequest original = ledgerRequestRepository.findById(originalKey).orElse(null);
        LedgerRequest existingRefund = ledgerRequestRepository.findById(refundKey).orElse(null);
        if (original == null) {
            if (existingRefund != null) {
                return verifyReplay(existingRefund, accountId, amount, false);
            }
            throw new IdempotencyConflictException(
                    "Original debit not found for compensation: " + originalKey);
        }
        if (!original.getAccountId().equals(accountId)) {
            throw new IdempotencyConflictException("Original debit key belongs to another account");
        }
        if (original.getDebit() == null || !original.getDebit()) {
            throw new IdempotencyConflictException("Original ledger entry is not a debit");
        }
        if (original.getAmount() == null || original.getAmount().compareTo(amount) != 0) {
            throw new IdempotencyConflictException("Refund amount does not match the original debit amount");
        }
        if (existingRefund != null) {
            verifyReplay(existingRefund, accountId, amount, false);
        }

        account.setBalance(account.getBalance().add(amount));
        accountRepository.save(account);
        ledgerRequestRepository.deleteById(originalKey);
        if (existingRefund != null) {
            existingRefund.setAccountId(accountId);
            existingRefund.setAmount(amount);
            existingRefund.setDebit(false);
            existingRefund.setBalanceAfter(account.getBalance());
            ledgerRequestRepository.save(existingRefund);
        } else {
            ledgerRequestRepository.save(LedgerRequest.builder()
                    .idempotencyKey(refundKey)
                    .accountId(accountId)
                    .amount(amount)
                    .debit(false)
                    .balanceAfter(account.getBalance())
                    .build());
        }
        return account.getBalance();
    }

    public BigDecimal postedBalance(String idempotencyKey) {
        return ledgerRequestRepository.findById(idempotencyKey)
                .map(LedgerRequest::getBalanceAfter)
                .orElseThrow(() -> new AccountNotFoundException("Ledger request not found"));
    }

    private BigDecimal apply(Long accountId, BigDecimal amount, String idempotencyKey, boolean debit) {
        LedgerRequest alreadyPosted = ledgerRequestRepository.findById(idempotencyKey).orElse(null);
        if (alreadyPosted != null) {
            return verifyReplay(alreadyPosted, accountId, amount, debit);
        }

        Account account = lockActiveAccount(accountId);
        LedgerRequest existing = ledgerRequestRepository.findById(idempotencyKey).orElse(null);
        if (existing != null) {
            return verifyReplay(existing, accountId, amount, debit);
        }

        if (debit && account.getBalance().compareTo(amount) < 0) {
            throw new InsufficientBalanceException("Insufficient balance in account: " + accountId);
        }

        BigDecimal updated = debit
                ? account.getBalance().subtract(amount)
                : account.getBalance().add(amount);
        account.setBalance(updated);
        accountRepository.save(account);
        ledgerRequestRepository.save(LedgerRequest.builder()
                .idempotencyKey(idempotencyKey)
                .accountId(accountId)
                .amount(amount)
                .debit(debit)
                .balanceAfter(updated)
                .build());
        return updated;
    }

    private BigDecimal verifyReplay(LedgerRequest existing, Long accountId, BigDecimal amount, boolean debit) {
        if (!existing.getAccountId().equals(accountId)) {
            throw new IdempotencyConflictException("Idempotency key already used for another account");
        }
        if (existing.getDebit() == null || existing.getDebit() != debit) {
            throw new IdempotencyConflictException("Idempotency key already used for a different operation");
        }
        if (existing.getAmount() == null || existing.getAmount().compareTo(amount) != 0) {
            throw new IdempotencyConflictException("Idempotency key already used with a different amount");
        }
        return existing.getBalanceAfter();
    }

    private Account lockAccount(Long accountId) {
        return accountRepository.findByIdForUpdate(accountId)
                .orElseThrow(() -> new AccountNotFoundException("Account not found: " + accountId));
    }

    private Account lockActiveAccount(Long accountId) {
        Account account = lockAccount(accountId);
        if (account.getStatus() != AccountStatus.ACTIVE) {
            throw new AccountNotActiveException("Account is not active: " + accountId);
        }
        return account;
    }

    	public AccountResponse getAccountById(Long accountId) {
    	    Account account = accountRepository.findById(accountId)
    	            .orElseThrow(() -> new AccountNotFoundException("Account not found: " + accountId));
    	    return toResponse(account);
    	}
}