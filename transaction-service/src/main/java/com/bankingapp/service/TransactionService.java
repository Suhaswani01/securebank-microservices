package com.bankingapp.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.bankingapp.client.AccountClient;
import com.bankingapp.client.AccountInfo;
import com.bankingapp.client.BalanceUpdateRequest;
import com.bankingapp.client.CompensateRequest;
import com.bankingapp.dto.DepositRequest;
import com.bankingapp.dto.TransactionResponse;
import com.bankingapp.dto.TransferRequest;
import com.bankingapp.dto.WithdrawRequest;
import com.bankingapp.entity.Transaction;
import com.bankingapp.entity.TransactionStatus;
import com.bankingapp.entity.TransactionType;
import com.bankingapp.event.TransactionCompletedEvent;
import com.bankingapp.exception.AccountNotActiveException;
import com.bankingapp.exception.AccountNotFoundException;
import com.bankingapp.exception.AccountServiceException;
import com.bankingapp.exception.InsufficientBalanceException;
import com.bankingapp.exception.InvalidTransactionException;
import com.bankingapp.repositories.TransactionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class TransactionService {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final TransactionRepository transactionRepository;
    private final AccountClient accountClient;
    private final ApplicationEventPublisher applicationEventPublisher;

    @Transactional
    public TransactionResponse deposit(Long userId, DepositRequest request, String idempotencyKey) {
        String referenceId = referenceId(idempotencyKey);
        AccountInfo account = getOwnedAccountOrThrow(request.getAccountId(), userId);
        TransactionResponse replay = replay(referenceId, request.getAccountId(), TransactionType.DEPOSIT, request.getAmount());
        if (replay != null) {
            return replay;
        }
        requireActive(account);

        BigDecimal newBalance = creditAccount(account.id(), request.getAmount(), referenceId);

        Transaction txn = saveTransaction(account.id(), null, TransactionType.DEPOSIT,
                request.getAmount(), newBalance, false, referenceId);

        return toResponse(txn);
    }

    @Transactional
    public TransactionResponse withdraw(Long userId, WithdrawRequest request, String idempotencyKey) {
        String referenceId = referenceId(idempotencyKey);
        AccountInfo account = getOwnedAccountOrThrow(request.getAccountId(), userId);
        TransactionResponse replay = replay(referenceId, request.getAccountId(), TransactionType.WITHDRAW, request.getAmount());
        if (replay != null) {
            return replay;
        }
        requireActive(account);

        if (account.balance().compareTo(request.getAmount()) < 0) {
            throw new InsufficientBalanceException("Insufficient balance in account: " + account.id());
        }

        BigDecimal newBalance = debitAccount(account.id(), request.getAmount(), referenceId);

        Transaction txn = saveTransaction(account.id(), null, TransactionType.WITHDRAW,
                request.getAmount(), newBalance, true, referenceId);

        return toResponse(txn);
    }

    @Transactional
    public TransactionResponse transfer(Long userId, TransferRequest request, String idempotencyKey) {

        if (request.getFromAccountId().equals(request.getToAccountId())) {
            throw new InvalidTransactionException("Sender and receiver account cannot be the same");
        }

        String referenceId = referenceId(idempotencyKey);
        AccountInfo sender = getOwnedAccountOrThrow(request.getFromAccountId(), userId);
        TransactionResponse replay = replay(referenceId, request.getFromAccountId(),
                request.getToAccountId(), TransactionType.TRANSFER, request.getAmount());
        if (replay != null) {
            return replay;
        }
        requireActive(sender);
        AccountInfo receiver = getActiveAccountOrThrow(request.getToAccountId());

        if (sender.balance().compareTo(request.getAmount()) < 0) {
            throw new InsufficientBalanceException("Insufficient balance in account: " + sender.id());
        }

        String debitKey = referenceId + "-DR";
        String creditKey = referenceId + "-CR";
        String refundKey = referenceId + "-RF";

        BigDecimal senderNewBalance = debitAccount(sender.id(), request.getAmount(), debitKey);
        BigDecimal receiverNewBalance;
        try {
            receiverNewBalance = creditAccount(receiver.id(), request.getAmount(), creditKey);
        } catch (AccountServiceException uncertain) {
            BigDecimal posted = findPosted(creditKey, referenceId);
            if (posted == null) {
                refund(sender.id(), request.getAmount(), refundKey, debitKey, referenceId);
                throw new InvalidTransactionException("Transfer failed. The amount was returned to your account.");
            }
            receiverNewBalance = posted;
        } catch (RuntimeException failed) {
            log.error("Transfer credit failed for ref {} sender {} receiver {}", referenceId, sender.id(), receiver.id(), failed);
            refund(sender.id(), request.getAmount(), refundKey, debitKey, referenceId);
            throw new InvalidTransactionException("Transfer failed. The amount was returned to your account.");
        }

        Transaction debitTxn = saveTransaction(sender.id(), receiver.id(), TransactionType.TRANSFER, request.getAmount(),
                senderNewBalance, true, referenceId);

        saveTransaction(receiver.id(), sender.id(), TransactionType.TRANSFER, request.getAmount(),
                receiverNewBalance, false, creditKey);

        applicationEventPublisher.publishEvent(new TransactionCompletedEvent(
                referenceId,
                "TRANSFER",
                request.getAmount(),
                sender.userId(),
                receiver.userId()));

        return toResponse(debitTxn);
    }

    public List<TransactionResponse> getHistory(Long userId, Long accountId) {
        getOwnedAccountOrThrow(accountId, userId);
        return transactionRepository.findByAccountIdOrderByTimestampDesc(accountId).stream()
                .map(this::toResponse)
                .toList();
    }

    private TransactionResponse replay(String referenceId, Long accountId,
                                       TransactionType expectedType, BigDecimal expectedAmount) {
        return replay(referenceId, accountId, null, expectedType, expectedAmount);
    }

    private TransactionResponse replay(String referenceId, Long accountId, Long counterpartyAccountId,
                                       TransactionType expectedType, BigDecimal expectedAmount) {
        return transactionRepository.findByReferenceId(referenceId)
                .map(existing -> {
                    if (!existing.getAccountId().equals(accountId)) {
                        throw new InvalidTransactionException("Idempotency-Key was already used for another account");
                    }
                    if (existing.getType() != expectedType) {
                        throw new InvalidTransactionException("Idempotency-Key was already used for a different transaction type");
                    }
                    if (counterpartyAccountId != null && existing.getCounterpartyAccountId() != null
                            && !existing.getCounterpartyAccountId().equals(counterpartyAccountId)) {
                        throw new InvalidTransactionException("Idempotency-Key was already used for a different recipient account");
                    }
                    if (expectedAmount != null && existing.getAmount().compareTo(expectedAmount) != 0) {
                        throw new InvalidTransactionException("Idempotency-Key was already used with a different amount");
                    }
                    return toResponse(existing);
                })
                .orElse(null);
    }

    private String referenceId(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return UUID.randomUUID().toString();
        }
        String key = idempotencyKey.trim();
        if (key.length() > 60 || !key.matches("[A-Za-z0-9_-]+")) {
            throw new InvalidTransactionException(
                    "Idempotency-Key must be 1-60 characters and use only letters, digits, _ or -");
        }
        if (key.endsWith("-DR") || key.endsWith("-CR") || key.endsWith("-RF")) {
            throw new InvalidTransactionException(
                    "Idempotency-Key must not end with reserved suffix -DR, -CR, or -RF");
        }
        return key;
    }

    private BigDecimal debitAccount(Long accountId, BigDecimal amount, String key) {
        try {
            return postedBalance(accountClient.debit(accountId, balanceRequest(amount, key)));
        } catch (FeignException ex) {
            throw mapFeign(ex, accountId);
        } catch (AccountNotFoundException | AccountNotActiveException | InsufficientBalanceException
                | InvalidTransactionException | AccountServiceException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.error("Debit failed for account {}", accountId, ex);
            throw new AccountServiceException("Account service is unavailable");
        }
    }

    private BigDecimal creditAccount(Long accountId, BigDecimal amount, String key) {
        try {
            return postedBalance(accountClient.credit(accountId, balanceRequest(amount, key)));
        } catch (FeignException ex) {
            throw mapFeign(ex, accountId);
        } catch (AccountNotFoundException | AccountNotActiveException | InsufficientBalanceException
                | InvalidTransactionException | AccountServiceException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.error("Credit failed for account {}", accountId, ex);
            throw new AccountServiceException("Account service is unavailable");
        }
    }

    private void refund(Long senderId, BigDecimal amount, String refundKey, String debitKey, String referenceId) {
        try {
            postedBalance(accountClient.compensate(senderId,
                    CompensateRequest.builder()
                            .amount(amount)
                            .refundKey(refundKey)
                            .originalKey(debitKey)
                            .build()));
        } catch (RuntimeException ex) {
            log.error("Refund failed for sender {} ref {}", senderId, referenceId, ex);
            throw new AccountServiceException(
                    "Transfer failed and the refund did not complete. Retry with Idempotency-Key: " + referenceId);
        }
    }

    private BigDecimal findPosted(String key, String referenceId) {
        try {
            ResponseEntity<BigDecimal> response = accountClient.postedBalance(key);
            if (response == null) {
                return null;
            }
            return response.getBody();
        } catch (FeignException.NotFound ex) {
            return null;
        } catch (RuntimeException ex) {
            log.error("Could not confirm ledger key {}", key, ex);
            throw new AccountServiceException(
                    "Transfer status is unknown. Retry with Idempotency-Key: " + referenceId);
        }
    }

    private BalanceUpdateRequest balanceRequest(BigDecimal amount, String key) {
        return BalanceUpdateRequest.builder().amount(amount).idempotencyKey(key).build();
    }

    private BigDecimal postedBalance(ResponseEntity<BigDecimal> response) {
        if (response == null || response.getBody() == null) {
            throw new AccountServiceException("Account service returned an empty balance");
        }
        return response.getBody();
    }

    private RuntimeException mapFeign(FeignException ex, Long accountId) {
        if (ex instanceof FeignException.NotFound) {
            return new AccountNotFoundException("Account not found: " + accountId);
        }
        String message = extractMessage(ex);
        if (ex.status() == 400) {
            if (message != null && message.toLowerCase().contains("insufficient")) {
                return new InsufficientBalanceException(message);
            }
            if (message != null && message.toLowerCase().contains("not active")) {
                return new AccountNotActiveException(message);
            }
            return new InvalidTransactionException(
                    message == null ? "Account service rejected the request" : message);
        }
        if (ex.status() == 409) {
            if (message != null && message.toLowerCase().contains("idempotency")) {
                return new InvalidTransactionException(message);
            }
            return new InvalidTransactionException(
                    message != null ? message : "Account was updated by another request. Please retry.");
        }
        log.error("Account service call failed with status {} for account {}", ex.status(), accountId, ex);
        return new AccountServiceException("Account service is unavailable");
    }

    private String extractMessage(FeignException ex) {
        String body = ex.contentUTF8();
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            JsonNode message = OBJECT_MAPPER.readTree(body).get("message");
            if (message != null && !message.isNull()) {
                return message.asText();
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    private AccountInfo getAccountOrThrow(Long accountId) {
        try {
            AccountInfo account = accountClient.getAccount(accountId);
            if (account == null) {
                throw new AccountNotFoundException("Account not found: " + accountId);
            }
            return account;
        } catch (AccountNotFoundException ex) {
            throw ex;
        } catch (FeignException ex) {
            throw mapFeign(ex, accountId);
        } catch (RuntimeException ex) {
            log.error("Failed to fetch account {} from account-service", accountId, ex);
            throw new AccountServiceException("Account service is unavailable");
        }
    }

    private AccountInfo getOwnedAccountOrThrow(Long accountId, Long userId) {
        AccountInfo account = getAccountOrThrow(accountId);
        if (userId == null || !userId.equals(account.userId())) {
            throw new AccountNotFoundException("Account not found: " + accountId);
        }
        return account;
    }

    private void requireActive(AccountInfo account) {
        if (!"ACTIVE".equals(account.status())) {
            throw new AccountNotActiveException("Account is not active: " + account.id());
        }
    }

    private AccountInfo getActiveAccountOrThrow(Long accountId) {
        AccountInfo account = getAccountOrThrow(accountId);
        requireActive(account);
        return account;
    }

    private Transaction saveTransaction(Long accountId, Long counterpartyAccountId, TransactionType type, BigDecimal amount,
                                         BigDecimal balanceAfter, boolean debit, String referenceId) {
        Transaction txn = Transaction.builder()
                .accountId(accountId)
                .counterpartyAccountId(counterpartyAccountId)
                .type(type)
                .amount(amount)
                .balanceAfter(balanceAfter)
                .debit(debit)
                .referenceId(referenceId)
                .status(TransactionStatus.SUCCESS)
                .build();
        return transactionRepository.save(txn);
    }

    private TransactionResponse toResponse(Transaction txn) {
        return TransactionResponse.builder()
                .id(txn.getId())
                .accountId(txn.getAccountId())
                .counterpartyAccountId(txn.getCounterpartyAccountId())
                .type(txn.getType())
                .debit(txn.isDebit())
                .amount(txn.getAmount())
                .balanceAfter(txn.getBalanceAfter())
                .referenceId(txn.getReferenceId())
                .status(txn.getStatus())
                .timestamp(txn.getTimestamp())
                .build();
    }
}
