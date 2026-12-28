package com.bankingapp.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import com.bankingapp.client.AccountClient;
import com.bankingapp.client.AccountInfo;
import com.bankingapp.client.BalanceUpdateRequest;
import com.bankingapp.dto.DepositRequest;
import com.bankingapp.dto.TransactionResponse;
import com.bankingapp.dto.TransferRequest;
import com.bankingapp.dto.WithdrawRequest;
import com.bankingapp.entity.Transaction;
import com.bankingapp.entity.TransactionType;
import com.bankingapp.event.TransactionCompletedEvent;
import com.bankingapp.exception.AccountNotActiveException;
import com.bankingapp.exception.AccountNotFoundException;
import com.bankingapp.exception.AccountServiceException;
import com.bankingapp.exception.InsufficientBalanceException;
import com.bankingapp.exception.InvalidTransactionException;
import com.bankingapp.repositories.TransactionRepository;

@ExtendWith(MockitoExtension.class)
class TransactionServiceTest {

    private static final Long OWNER_ID = 10L;
    private static final Long ATTACKER_ID = 99L;

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private AccountClient accountClient;

    @Mock
    private ApplicationEventPublisher applicationEventPublisher;

    @InjectMocks
    private TransactionService transactionService;

    @BeforeEach
    void emptyReplay() {
        lenient().when(transactionRepository.findByReferenceId(any())).thenReturn(Optional.empty());
    }

    private AccountInfo account(Long id, Long userId, String balance, String status) {
        return new AccountInfo(id, userId, "AC" + id, "SAVINGS", new BigDecimal(balance), status);
    }

    private DepositRequest depositRequest(Long accountId, String amount) {
        DepositRequest request = mock(DepositRequest.class);
        lenient().when(request.getAccountId()).thenReturn(accountId);
        lenient().when(request.getAmount()).thenReturn(new BigDecimal(amount));
        return request;
    }

    private WithdrawRequest withdrawRequest(Long accountId, String amount) {
        WithdrawRequest request = mock(WithdrawRequest.class);
        lenient().when(request.getAccountId()).thenReturn(accountId);
        lenient().when(request.getAmount()).thenReturn(new BigDecimal(amount));
        return request;
    }

    @Test
    void deposit_ownAccount_creditsAndSavesDepositRow() {
        when(accountClient.getAccount(1L)).thenReturn(account(1L, OWNER_ID, "500", "ACTIVE"));
        when(accountClient.credit(eq(1L), any(BalanceUpdateRequest.class)))
                .thenReturn(ResponseEntity.ok(new BigDecimal("600")));
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(inv -> inv.getArgument(0));

        transactionService.deposit(OWNER_ID, depositRequest(1L, "100"), null);

        verify(accountClient).credit(eq(1L), any(BalanceUpdateRequest.class));
        ArgumentCaptor<Transaction> saved = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository).save(saved.capture());
        assertThat(saved.getValue().getType()).isEqualTo(TransactionType.DEPOSIT);
        assertThat(saved.getValue().getAccountId()).isEqualTo(1L);
        assertThat(saved.getValue().getBalanceAfter()).isEqualByComparingTo("600");
    }

    @Test
    void deposit_otherUsersAccount_throwsNotFoundAndMovesNoMoney() {
        when(accountClient.getAccount(1L)).thenReturn(account(1L, OWNER_ID, "500", "ACTIVE"));
        DepositRequest request = depositRequest(1L, "100");

        assertThatThrownBy(() -> transactionService.deposit(ATTACKER_ID, request, null))
                .isInstanceOf(AccountNotFoundException.class);

        verify(accountClient, never()).credit(any(), any());
        verify(transactionRepository, never()).save(any());
    }

    @Test
    void deposit_inactiveAccount_throwsNotActive() {
        when(accountClient.getAccount(1L)).thenReturn(account(1L, OWNER_ID, "500", "FROZEN"));
        DepositRequest request = depositRequest(1L, "100");

        assertThatThrownBy(() -> transactionService.deposit(OWNER_ID, request, null))
                .isInstanceOf(AccountNotActiveException.class);

        verify(accountClient, never()).credit(any(), any());
    }

    @Test
    void deposit_accountServiceDown_throwsUnavailable() {
        when(accountClient.getAccount(1L)).thenThrow(new RuntimeException("account-service down"));
        DepositRequest request = depositRequest(1L, "100");

        assertThatThrownBy(() -> transactionService.deposit(OWNER_ID, request, null))
                .isInstanceOf(AccountServiceException.class);

        verify(accountClient, never()).credit(any(), any());
    }

    @Test
    void withdraw_ownAccount_debitsAndSavesWithdrawRow() {
        when(accountClient.getAccount(1L)).thenReturn(account(1L, OWNER_ID, "500", "ACTIVE"));
        when(accountClient.debit(eq(1L), any(BalanceUpdateRequest.class)))
                .thenReturn(ResponseEntity.ok(new BigDecimal("400")));
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(inv -> inv.getArgument(0));

        transactionService.withdraw(OWNER_ID, withdrawRequest(1L, "100"), null);

        verify(accountClient).debit(eq(1L), any(BalanceUpdateRequest.class));
        ArgumentCaptor<Transaction> saved = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository).save(saved.capture());
        assertThat(saved.getValue().getType()).isEqualTo(TransactionType.WITHDRAW);
        assertThat(saved.getValue().getBalanceAfter()).isEqualByComparingTo("400");
    }

    @Test
    void withdraw_insufficientBalance_throwsAndDoesNotDebit() {
        when(accountClient.getAccount(1L)).thenReturn(account(1L, OWNER_ID, "50", "ACTIVE"));
        WithdrawRequest request = withdrawRequest(1L, "100");

        assertThatThrownBy(() -> transactionService.withdraw(OWNER_ID, request, null))
                .isInstanceOf(InsufficientBalanceException.class);

        verify(accountClient, never()).debit(any(), any());
        verify(transactionRepository, never()).save(any());
    }

    @Test
    void withdraw_otherUsersAccount_throwsNotFound() {
        when(accountClient.getAccount(1L)).thenReturn(account(1L, OWNER_ID, "500", "ACTIVE"));
        WithdrawRequest request = withdrawRequest(1L, "100");

        assertThatThrownBy(() -> transactionService.withdraw(ATTACKER_ID, request, null))
                .isInstanceOf(AccountNotFoundException.class);

        verify(accountClient, never()).debit(any(), any());
    }

    @Test
    void transfer_sameAccount_throwsInvalid() {
        TransferRequest request = mock(TransferRequest.class);
        when(request.getFromAccountId()).thenReturn(1L);
        when(request.getToAccountId()).thenReturn(1L);

        assertThatThrownBy(() -> transactionService.transfer(OWNER_ID, request, null))
                .isInstanceOf(InvalidTransactionException.class);

        verify(accountClient, never()).debit(any(), any());
        verify(accountClient, never()).credit(any(), any());
    }

    @Test
    void transfer_fromAccountOwnedBySomeoneElse_throwsNotFound() {
        when(accountClient.getAccount(1L)).thenReturn(account(1L, OWNER_ID, "500", "ACTIVE"));
        TransferRequest request = mock(TransferRequest.class);
        when(request.getFromAccountId()).thenReturn(1L);
        when(request.getToAccountId()).thenReturn(2L);

        assertThatThrownBy(() -> transactionService.transfer(ATTACKER_ID, request, null))
                .isInstanceOf(AccountNotFoundException.class);

        verify(accountClient, never()).debit(any(), any());
        verify(accountClient, never()).credit(any(), any());
    }

    @Test
    void transfer_success_debitsSenderCreditsReceiverReturnsSenderRowAndPublishesEvent() {
        when(accountClient.getAccount(1L)).thenReturn(account(1L, OWNER_ID, "500", "ACTIVE"));
        when(accountClient.getAccount(2L)).thenReturn(account(2L, 20L, "300", "ACTIVE"));
        when(accountClient.debit(eq(1L), any(BalanceUpdateRequest.class)))
                .thenReturn(ResponseEntity.ok(new BigDecimal("400")));
        when(accountClient.credit(eq(2L), any(BalanceUpdateRequest.class)))
                .thenReturn(ResponseEntity.ok(new BigDecimal("400")));
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(inv -> inv.getArgument(0));
        TransferRequest request = mock(TransferRequest.class);
        when(request.getFromAccountId()).thenReturn(1L);
        when(request.getToAccountId()).thenReturn(2L);
        when(request.getAmount()).thenReturn(new BigDecimal("100"));

        var response = transactionService.transfer(OWNER_ID, request, null);

        assertThat(response).isNotNull();
        verify(accountClient).debit(eq(1L), any(BalanceUpdateRequest.class));
        verify(accountClient).credit(eq(2L), any(BalanceUpdateRequest.class));
        verify(applicationEventPublisher).publishEvent(any(TransactionCompletedEvent.class));

        ArgumentCaptor<Transaction> saved = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository, times(2)).save(saved.capture());
        Transaction debitRow = saved.getAllValues().get(0);
        Transaction creditRow = saved.getAllValues().get(1);
        assertThat(debitRow.getAccountId()).isEqualTo(1L);
        assertThat(debitRow.getBalanceAfter()).isEqualByComparingTo("400");
        assertThat(creditRow.getAccountId()).isEqualTo(2L);
        assertThat(creditRow.getBalanceAfter()).isEqualByComparingTo("400");
    }

    @Test
    void getHistory_otherUsersAccount_throwsNotFoundAndReadsNothing() {
        when(accountClient.getAccount(1L)).thenReturn(account(1L, OWNER_ID, "500", "ACTIVE"));

        assertThatThrownBy(() -> transactionService.getHistory(ATTACKER_ID, 1L))
                .isInstanceOf(AccountNotFoundException.class);

        verify(transactionRepository, never()).findByAccountIdOrderByTimestampDesc(any());
    }

    @Test
    void transfer_creditFails_refundsSenderAndSavesNothing() {
        when(accountClient.getAccount(1L)).thenReturn(account(1L, OWNER_ID, "500", "ACTIVE"));
        when(accountClient.getAccount(2L)).thenReturn(account(2L, 20L, "300", "ACTIVE"));
        when(accountClient.debit(eq(1L), any(BalanceUpdateRequest.class)))
                .thenReturn(ResponseEntity.ok(new BigDecimal("400")));
        when(accountClient.credit(eq(2L), any(BalanceUpdateRequest.class)))
                .thenThrow(new RuntimeException("credit failed"));
        when(accountClient.postedBalance(any())).thenReturn(ResponseEntity.ok(null));
        when(accountClient.compensate(eq(1L), any())).thenReturn(ResponseEntity.ok(new BigDecimal("500")));
        TransferRequest request = mock(TransferRequest.class);
        when(request.getFromAccountId()).thenReturn(1L);
        when(request.getToAccountId()).thenReturn(2L);
        when(request.getAmount()).thenReturn(new BigDecimal("100"));

        assertThatThrownBy(() -> transactionService.transfer(OWNER_ID, request, null))
                .isInstanceOf(InvalidTransactionException.class);

        verify(accountClient).compensate(eq(1L), any());
        verify(transactionRepository, never()).save(any());
        verify(applicationEventPublisher, never()).publishEvent(any());
    }

    @Test
    void deposit_sameIdempotencyKey_doesNotCreditAgain() {
        when(accountClient.getAccount(1L)).thenReturn(account(1L, OWNER_ID, "600", "ACTIVE"));
        Transaction existing = Transaction.builder()
                .accountId(1L)
                .type(TransactionType.DEPOSIT)
                .amount(new BigDecimal("100"))
                .balanceAfter(new BigDecimal("600"))
                .debit(false)
                .referenceId("dep-1")
                .status(com.bankingapp.entity.TransactionStatus.SUCCESS)
                .build();
        when(transactionRepository.findByReferenceId("dep-1")).thenReturn(Optional.of(existing));

        TransactionResponse response = transactionService.deposit(OWNER_ID, depositRequest(1L, "100"), "dep-1");

        assertThat(response.getReferenceId()).isEqualTo("dep-1");
        verify(accountClient, never()).credit(any(), any());
    }

    @Test
    void deposit_sameIdempotencyKeyOtherUser_throwsNotFoundWithoutLeakingReplay() {
        when(accountClient.getAccount(1L)).thenReturn(account(1L, OWNER_ID, "600", "ACTIVE"));
        DepositRequest request = depositRequest(1L, "100");

        assertThatThrownBy(() -> transactionService.deposit(ATTACKER_ID, request, "dep-1"))
                .isInstanceOf(AccountNotFoundException.class);

        verify(transactionRepository, never()).findByReferenceId(any());
        verify(accountClient, never()).credit(any(), any());
    }

    @Test
    void deposit_sameIdempotencyKeyDifferentAmount_throwsInvalid() {
        when(accountClient.getAccount(1L)).thenReturn(account(1L, OWNER_ID, "600", "ACTIVE"));
        Transaction existing = Transaction.builder()
                .accountId(1L)
                .type(TransactionType.DEPOSIT)
                .amount(new BigDecimal("100"))
                .balanceAfter(new BigDecimal("600"))
                .debit(false)
                .referenceId("dep-1")
                .status(com.bankingapp.entity.TransactionStatus.SUCCESS)
                .build();
        when(transactionRepository.findByReferenceId("dep-1")).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> transactionService.deposit(OWNER_ID, depositRequest(1L, "200"), "dep-1"))
                .isInstanceOf(InvalidTransactionException.class)
                .hasMessageContaining("different amount");

        verify(accountClient, never()).credit(any(), any());
    }

    @Test
    void deposit_sameIdempotencyKeyDifferentType_throwsInvalid() {
        when(accountClient.getAccount(1L)).thenReturn(account(1L, OWNER_ID, "400", "ACTIVE"));
        Transaction existing = Transaction.builder()
                .accountId(1L)
                .type(TransactionType.WITHDRAW)
                .amount(new BigDecimal("100"))
                .balanceAfter(new BigDecimal("400"))
                .debit(true)
                .referenceId("tx-1")
                .status(com.bankingapp.entity.TransactionStatus.SUCCESS)
                .build();
        when(transactionRepository.findByReferenceId("tx-1")).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> transactionService.deposit(OWNER_ID, depositRequest(1L, "100"), "tx-1"))
                .isInstanceOf(InvalidTransactionException.class)
                .hasMessageContaining("different transaction type");

        verify(accountClient, never()).credit(any(), any());
    }

    @Test
    void transfer_sameIdempotencyKeyDifferentRecipient_throwsInvalid() {
        when(accountClient.getAccount(1L)).thenReturn(account(1L, OWNER_ID, "400", "ACTIVE"));
        Transaction existing = Transaction.builder()
                .accountId(1L)
                .counterpartyAccountId(2L)
                .type(TransactionType.TRANSFER)
                .amount(new BigDecimal("100"))
                .balanceAfter(new BigDecimal("400"))
                .debit(true)
                .referenceId("tr-1")
                .status(com.bankingapp.entity.TransactionStatus.SUCCESS)
                .build();
        when(transactionRepository.findByReferenceId("tr-1")).thenReturn(Optional.of(existing));
        TransferRequest request = mock(TransferRequest.class);
        when(request.getFromAccountId()).thenReturn(1L);
        when(request.getToAccountId()).thenReturn(3L);
        when(request.getAmount()).thenReturn(new BigDecimal("100"));

        assertThatThrownBy(() -> transactionService.transfer(OWNER_ID, request, "tr-1"))
                .isInstanceOf(InvalidTransactionException.class)
                .hasMessageContaining("different recipient");

        verify(accountClient, never()).debit(any(), any());
        verify(accountClient, never()).credit(any(), any());
    }

    @Test
    void deposit_reservedSuffixIdempotencyKey_throwsInvalid() {
        DepositRequest request = depositRequest(1L, "100");

        assertThatThrownBy(() -> transactionService.deposit(OWNER_ID, request, "abc-CR"))
                .isInstanceOf(InvalidTransactionException.class)
                .hasMessageContaining("reserved suffix");

        verify(accountClient, never()).credit(any(), any());
    }

    @Test
    void transfer_unknownCreditStatus_preservesOriginalKeyInMessage() {
        when(accountClient.getAccount(1L)).thenReturn(account(1L, OWNER_ID, "500", "ACTIVE"));
        when(accountClient.getAccount(2L)).thenReturn(account(2L, 20L, "300", "ACTIVE"));
        when(accountClient.debit(eq(1L), any(BalanceUpdateRequest.class)))
                .thenReturn(ResponseEntity.ok(new BigDecimal("400")));
        when(accountClient.credit(eq(2L), any(BalanceUpdateRequest.class)))
                .thenThrow(new RuntimeException("timeout"));
        when(accountClient.postedBalance("pay-CR-1-CR"))
                .thenThrow(new RuntimeException("still unreachable"));
        TransferRequest request = mock(TransferRequest.class);
        when(request.getFromAccountId()).thenReturn(1L);
        when(request.getToAccountId()).thenReturn(2L);
        when(request.getAmount()).thenReturn(new BigDecimal("100"));

        assertThatThrownBy(() -> transactionService.transfer(OWNER_ID, request, "pay-CR-1"))
                .isInstanceOf(AccountServiceException.class)
                .hasMessageContaining("pay-CR-1")
                .hasMessageNotContaining("pay-1");
    }
}