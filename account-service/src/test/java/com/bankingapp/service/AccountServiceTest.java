package com.bankingapp.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.bankingapp.entity.Account;
import com.bankingapp.entity.AccountStatus;
import com.bankingapp.entity.LedgerRequest;
import com.bankingapp.exception.IdempotencyConflictException;
import com.bankingapp.repositories.AccountRepository;
import com.bankingapp.repositories.LedgerRequestRepository;

@ExtendWith(MockitoExtension.class)
class AccountServiceTest {

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private LedgerRequestRepository ledgerRequestRepository;

    @InjectMocks
    private AccountService accountService;

    private Account account(Long id, String balance, AccountStatus status) {
        return Account.builder()
                .id(id)
                .userId(10L)
                .accountNumber("AC123456789")
                .balance(new BigDecimal(balance))
                .status(status)
                .build();
    }

    @Test
    void compensate_missingOriginalDebit_throwsConflictAndDoesNotCredit() {
        when(accountRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(account(1L, "400.00", AccountStatus.ACTIVE)));
        when(ledgerRequestRepository.findById("ref-RF")).thenReturn(Optional.empty());
        when(ledgerRequestRepository.findById("ref-DR")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> accountService.compensate(1L, new BigDecimal("100.00"), "ref-RF", "ref-DR"))
                .isInstanceOf(IdempotencyConflictException.class);

        verify(accountRepository, never()).save(any());
    }

    @Test
    void compensate_amountMismatch_throwsConflictAndDoesNotCredit() {
        when(accountRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(account(1L, "400.00", AccountStatus.ACTIVE)));
        when(ledgerRequestRepository.findById("ref-RF")).thenReturn(Optional.empty());
        when(ledgerRequestRepository.findById("ref-DR")).thenReturn(Optional.of(LedgerRequest.builder()
                .idempotencyKey("ref-DR")
                .accountId(1L)
                .amount(new BigDecimal("50.00"))
                .debit(true)
                .balanceAfter(new BigDecimal("450.00"))
                .build()));

        assertThatThrownBy(() -> accountService.compensate(1L, new BigDecimal("100.00"), "ref-RF", "ref-DR"))
                .isInstanceOf(IdempotencyConflictException.class)
                .hasMessageContaining("amount");

        verify(accountRepository, never()).save(any());
    }

    @Test
    void compensate_existingRefundWithDifferentAmount_throwsConflictAndDoesNotCredit() {
        when(accountRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(account(1L, "400.00", AccountStatus.ACTIVE)));
        when(ledgerRequestRepository.findById("ref-RF")).thenReturn(Optional.of(LedgerRequest.builder()
                .idempotencyKey("ref-RF")
                .accountId(1L)
                .amount(new BigDecimal("50.00"))
                .debit(false)
                .balanceAfter(new BigDecimal("450.00"))
                .build()));
        when(ledgerRequestRepository.findById("ref-DR")).thenReturn(Optional.of(LedgerRequest.builder()
                .idempotencyKey("ref-DR")
                .accountId(1L)
                .amount(new BigDecimal("100.00"))
                .debit(true)
                .balanceAfter(new BigDecimal("400.00"))
                .build()));

        assertThatThrownBy(() -> accountService.compensate(1L, new BigDecimal("100.00"), "ref-RF", "ref-DR"))
                .isInstanceOf(IdempotencyConflictException.class)
                .hasMessageContaining("different amount");

        verify(accountRepository, never()).save(any());
        verify(ledgerRequestRepository, never()).deleteById("ref-DR");
    }

    @Test
    void compensate_originalWasCredit_throwsConflict() {
        when(accountRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(account(1L, "400.00", AccountStatus.ACTIVE)));
        when(ledgerRequestRepository.findById("ref-RF")).thenReturn(Optional.empty());
        when(ledgerRequestRepository.findById("ref-DR")).thenReturn(Optional.of(LedgerRequest.builder()
                .idempotencyKey("ref-DR")
                .accountId(1L)
                .amount(new BigDecimal("100.00"))
                .debit(false)
                .balanceAfter(new BigDecimal("500.00"))
                .build()));

        assertThatThrownBy(() -> accountService.compensate(1L, new BigDecimal("100.00"), "ref-RF", "ref-DR"))
                .isInstanceOf(IdempotencyConflictException.class)
                .hasMessageContaining("not a debit");

        verify(accountRepository, never()).save(any());
    }

    @Test
    void compensate_blockedAccountWithValidDebit_stillRefunds() {
        Account blocked = account(1L, "400.00", AccountStatus.BLOCKED);
        when(accountRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(blocked));
        when(ledgerRequestRepository.findById("ref-RF")).thenReturn(Optional.empty());
        when(ledgerRequestRepository.findById("ref-DR")).thenReturn(Optional.of(LedgerRequest.builder()
                .idempotencyKey("ref-DR")
                .accountId(1L)
                .amount(new BigDecimal("100.00"))
                .debit(true)
                .balanceAfter(new BigDecimal("400.00"))
                .build()));

        BigDecimal result = accountService.compensate(1L, new BigDecimal("100.00"), "ref-RF", "ref-DR");

        assertThat(result).isEqualByComparingTo("500.00");
        verify(ledgerRequestRepository).deleteById("ref-DR");
        ArgumentCaptor<LedgerRequest> saved = ArgumentCaptor.forClass(LedgerRequest.class);
        verify(ledgerRequestRepository).save(saved.capture());
        assertThat(saved.getValue().getIdempotencyKey()).isEqualTo("ref-RF");
        assertThat(saved.getValue().getDebit()).isFalse();
        assertThat(saved.getValue().getAmount()).isEqualByComparingTo("100.00");
    }

    @Test
    void debit_reusedKeyDifferentAmount_throwsConflict() {
        when(ledgerRequestRepository.findById("k1")).thenReturn(Optional.of(LedgerRequest.builder()
                .idempotencyKey("k1")
                .accountId(1L)
                .amount(new BigDecimal("50.00"))
                .debit(true)
                .balanceAfter(new BigDecimal("450.00"))
                .build()));

        assertThatThrownBy(() -> accountService.debit(1L, new BigDecimal("100.00"), "k1"))
                .isInstanceOf(IdempotencyConflictException.class)
                .hasMessageContaining("different amount");

        verify(accountRepository, never()).save(any());
    }

    @Test
    void credit_reusedKeyForDebit_throwsConflict() {
        when(ledgerRequestRepository.findById("k1")).thenReturn(Optional.of(LedgerRequest.builder()
                .idempotencyKey("k1")
                .accountId(1L)
                .amount(new BigDecimal("100.00"))
                .debit(true)
                .balanceAfter(new BigDecimal("400.00"))
                .build()));

        assertThatThrownBy(() -> accountService.credit(1L, new BigDecimal("100.00"), "k1"))
                .isInstanceOf(IdempotencyConflictException.class)
                .hasMessageContaining("different operation");

        verify(accountRepository, never()).save(any());
    }

    @Test
    void updateStatus_closeNonZeroBalance_throwsIllegalState() {
        when(accountRepository.findById(1L)).thenReturn(Optional.of(account(1L, "10.00", AccountStatus.ACTIVE)));

        assertThatThrownBy(() -> accountService.updateStatus(1L, AccountStatus.CLOSED))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("zero");

        verify(accountRepository, never()).save(any());
    }

    @Test
    void updateStatus_reopenClosedAccount_throwsIllegalState() {
        when(accountRepository.findById(1L)).thenReturn(Optional.of(account(1L, "0.00", AccountStatus.CLOSED)));

        assertThatThrownBy(() -> accountService.updateStatus(1L, AccountStatus.ACTIVE))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("reopened");

        verify(accountRepository, never()).save(any());
    }

    @Test
    void debit_existingNullAmount_failsClosed() {
        when(ledgerRequestRepository.findById("k-null")).thenReturn(Optional.of(LedgerRequest.builder()
                .idempotencyKey("k-null")
                .accountId(1L)
                .amount(null)
                .debit(true)
                .balanceAfter(new BigDecimal("400.00"))
                .build()));

        assertThatThrownBy(() -> accountService.debit(1L, new BigDecimal("100.00"), "k-null"))
                .isInstanceOf(IdempotencyConflictException.class);

        verify(accountRepository, never()).save(any());
    }
}
