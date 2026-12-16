package com.bankingapp.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.bankingapp.client.AccountClient;
import com.bankingapp.client.AccountInfo;
import com.bankingapp.client.BalanceUpdateRequest;
import com.bankingapp.client.NotificationClient;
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
import com.bankingapp.exception.InsufficientBalanceException;
import com.bankingapp.exception.InvalidTransactionException;
import com.bankingapp.repositories.TransactionRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class TransactionService {

    private final TransactionRepository transactionRepository;
    private final AccountClient accountClient;
    private final NotificationClient notificationClient;
    private final ApplicationEventPublisher applicationEventPublisher;

    @Transactional
    public TransactionResponse deposit(Long userId, DepositRequest request) {
        AccountInfo account = getActiveOwnedAccountOrThrow(request.getAccountId(), userId);

        accountClient.credit(account.id(), new BalanceUpdateRequest(request.getAmount()));

        BigDecimal newBalance = account.balance().add(request.getAmount());

        Transaction txn = saveTransaction(account.id(), TransactionType.DEPOSIT,
                request.getAmount(), newBalance, false, UUID.randomUUID().toString());

        return toResponse(txn);
    }

    @Transactional
    public TransactionResponse withdraw(Long userId, WithdrawRequest request) {
        AccountInfo account = getActiveOwnedAccountOrThrow(request.getAccountId(), userId);

        if (account.balance().compareTo(request.getAmount()) < 0) {
            throw new InsufficientBalanceException("Insufficient balance in account: " + account.id());
        }

        accountClient.debit(account.id(), new BalanceUpdateRequest(request.getAmount()));

        BigDecimal newBalance = account.balance().subtract(request.getAmount());

        Transaction txn = saveTransaction(account.id(), TransactionType.WITHDRAW,
                request.getAmount(), newBalance, true, UUID.randomUUID().toString());

        return toResponse(txn);
    }

    @Transactional
    public TransactionResponse transfer(Long userId, TransferRequest request) {

        if (request.getFromAccountId().equals(request.getToAccountId())) {
            throw new InvalidTransactionException("Sender and receiver account cannot be the same");
        }

        AccountInfo sender = getActiveOwnedAccountOrThrow(request.getFromAccountId(), userId);
        AccountInfo receiver = getActiveAccountOrThrow(request.getToAccountId());

        if (sender.balance().compareTo(request.getAmount()) < 0) {
            throw new InsufficientBalanceException("Insufficient balance in account: " + sender.id());
        }

        String referenceId = UUID.randomUUID().toString();

        accountClient.debit(sender.id(), new BalanceUpdateRequest(request.getAmount()));
        BigDecimal senderNewBalance = sender.balance().subtract(request.getAmount());
        Transaction debitTxn = saveTransaction(sender.id(), TransactionType.TRANSFER, request.getAmount(),
                senderNewBalance, true, referenceId);

        accountClient.credit(receiver.id(), new BalanceUpdateRequest(request.getAmount()));
        BigDecimal receiverNewBalance = receiver.balance().add(request.getAmount());
        saveTransaction(receiver.id(), TransactionType.TRANSFER, request.getAmount(),
                receiverNewBalance, false, referenceId);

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

    private AccountInfo getAccountOrThrow(Long accountId) {
        AccountInfo account;
        try {
            account = accountClient.getAccount(accountId);
        } catch (Exception e) {
            log.error("Failed to fetch account {} from account-service", accountId, e);
            throw new AccountNotFoundException("Account not found: " + accountId);
        }

        if (account == null) {
            throw new AccountNotFoundException("Account not found: " + accountId);
        }
        return account;
    }

    private AccountInfo getOwnedAccountOrThrow(Long accountId, Long userId) {
        AccountInfo account = getAccountOrThrow(accountId);
        if (userId == null || !userId.equals(account.userId())) {
            throw new AccountNotFoundException("Account not found: " + accountId);
        }
        return account;
    }

    private AccountInfo getActiveAccountOrThrow(Long accountId) {
        AccountInfo account = getAccountOrThrow(accountId);
        if (!"ACTIVE".equals(account.status())) {
            throw new AccountNotActiveException("Account is not active: " + accountId);
        }
        return account;
    }

    private AccountInfo getActiveOwnedAccountOrThrow(Long accountId, Long userId) {
        AccountInfo account = getOwnedAccountOrThrow(accountId, userId);
        if (!"ACTIVE".equals(account.status())) {
            throw new AccountNotActiveException("Account is not active: " + accountId);
        }
        return account;
    }

    private Transaction saveTransaction(Long accountId, TransactionType type, BigDecimal amount,
                                         BigDecimal balanceAfter, boolean debit, String referenceId) {
        Transaction txn = Transaction.builder()
                .accountId(accountId)
                .type(type)
                .amount(amount)
                .balanceAfter(balanceAfter)
                .debit(debit)
                .referenceId(debit ? referenceId : referenceId + "-CR")
                .status(TransactionStatus.SUCCESS)
                .build();
        return transactionRepository.save(txn);
    }

    private TransactionResponse toResponse(Transaction txn) {
        return TransactionResponse.builder()
                .id(txn.getId())
                .accountId(txn.getAccountId())
                .type(txn.getType())
                .amount(txn.getAmount())
                .balanceAfter(txn.getBalanceAfter())
                .referenceId(txn.getReferenceId())
                .status(txn.getStatus())
                .timestamp(txn.getTimestamp())
                .build();
    }
}