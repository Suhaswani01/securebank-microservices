package com.bankingapp.loanservice.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bankingapp.loanservice.entity.Emi;
import com.bankingapp.loanservice.entity.EmiStatus;
import com.bankingapp.loanservice.exception.InvalidLoanStateException;
import org.springframework.http.ResponseEntity;
import java.time.LocalDate;
import java.util.List;

import java.math.BigDecimal;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.bankingapp.loanservice.client.AccountClient;
import com.bankingapp.loanservice.client.KycClient;
import com.bankingapp.loanservice.entity.Loan;
import com.bankingapp.loanservice.entity.LoanStatus;
import com.bankingapp.loanservice.repositories.EmiRepository;
import com.bankingapp.loanservice.repositories.LoanRepository;

@ExtendWith(MockitoExtension.class)
class LoanServiceTest {

    @Mock
    private LoanRepository loanRepository;

    @Mock
    private EmiRepository emiRepository;

    @Mock
    private EmiCalculator emiCalculator;

    @Mock
    private AccountClient accountClient;

    @Mock
    private KycClient kycClient;

    @InjectMocks
    private LoanService loanService;

    @Test
    void emiCalculator_zeroInterestRate_dividesEvenly() {
        EmiCalculator calc = new EmiCalculator();
        BigDecimal emi = calc.calculateEmi(new BigDecimal("12000.00"), BigDecimal.ZERO, 12);
        assertThat(emi).isEqualByComparingTo("1000.00");
    }

    @Test
    void approveLoan_usesPessimisticLock() {
        Loan loan = Loan.builder()
                .id(1L)
                .userId(10L)
                .loanType("HOME")
                .principalAmount(new BigDecimal("100000.00"))
                .interestRate(new BigDecimal("8.50"))
                .tenureMonths(12)
                .status(LoanStatus.PENDING)
                .build();
        when(loanRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(loan));
        when(emiCalculator.calculateEmi(loan.getPrincipalAmount(), loan.getInterestRate(), 12))
                .thenReturn(new BigDecimal("8721.98"));

        var resp = loanService.approveLoan(1L, 99L);

        assertThat(resp.getStatus()).isEqualTo(LoanStatus.ACTIVE);
        verify(loanRepository).findByIdForUpdate(1L);
    }

    @Test
    void approveLoan_selfApproval_throwsInvalidState() {
        Loan loan = Loan.builder()
                .id(1L)
                .userId(10L)
                .loanType("HOME")
                .principalAmount(new BigDecimal("100000.00"))
                .interestRate(new BigDecimal("8.50"))
                .tenureMonths(12)
                .status(LoanStatus.PENDING)
                .build();
        when(loanRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(loan));

        assertThatThrownBy(() -> loanService.approveLoan(1L, 10L))
                .isInstanceOf(InvalidLoanStateException.class)
                .hasMessageContaining("own loan");

        verify(loanRepository, never()).save(any());
    }

    @Test
    void rejectLoan_usesPessimisticLock() {
        Loan loan = Loan.builder()
                .id(2L)
                .userId(10L)
                .loanType("PERSONAL")
                .principalAmount(new BigDecimal("50000.00"))
                .interestRate(new BigDecimal("12.50"))
                .tenureMonths(6)
                .status(LoanStatus.PENDING)
                .build();
        when(loanRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(loan));
        when(loanRepository.save(loan)).thenReturn(loan);

        var resp = loanService.rejectLoan(2L, 99L);

        assertThat(resp.getStatus()).isEqualTo(LoanStatus.REJECTED);
        verify(loanRepository).findByIdForUpdate(2L);
    }

    @Test
    void payNextEmi_alreadyDebitedOnRetry_marksPaidWithoutCheckingBalanceOrDebitingAgain() {
        Loan loan = Loan.builder()
                .id(3L)
                .userId(10L)
                .loanType("HOME")
                .principalAmount(new BigDecimal("10000.00"))
                .interestRate(new BigDecimal("8.50"))
                .tenureMonths(1)
                .status(LoanStatus.ACTIVE)
                .build();
        Emi emi = Emi.builder()
                .id(77L)
                .loanId(3L)
                .installmentNumber(1)
                .dueDate(LocalDate.now())
                .amount(new BigDecimal("10070.83"))
                .status(EmiStatus.PENDING)
                .build();
        when(loanRepository.findByIdAndUserIdForUpdate(3L, 10L)).thenReturn(Optional.of(loan));
        when(emiRepository.findByLoanIdOrderByInstallmentNumberAsc(3L)).thenReturn(List.of(emi));
        when(accountClient.postedBalance("emi-77")).thenReturn(ResponseEntity.ok(new BigDecimal("0.00")));

        var resp = loanService.payNextEmi(3L, 10L, 5L);

        assertThat(resp.getStatus()).isEqualTo(EmiStatus.PAID);
        assertThat(loan.getStatus()).isEqualTo(LoanStatus.CLOSED);
        verify(accountClient, never()).getAccount(any());
        verify(accountClient, never()).debit(any(), any());
    }
}
