package com.bankingapp.loanservice.service;

import com.bankingapp.loanservice.client.AccountClient;
import com.bankingapp.loanservice.client.AccountInfo;
import com.bankingapp.loanservice.client.BalanceUpdateRequest;
import com.bankingapp.loanservice.client.KycClient;
import com.bankingapp.loanservice.client.KycStatusView;
import com.bankingapp.loanservice.dto.*;
import com.bankingapp.loanservice.entity.*;
import com.bankingapp.loanservice.exception.InvalidLoanStateException;
import com.bankingapp.loanservice.exception.LoanNotFoundException;
import com.bankingapp.loanservice.exception.RemoteServiceException;
import com.bankingapp.loanservice.repositories.EmiRepository;
import com.bankingapp.loanservice.repositories.LoanRepository;
import feign.FeignException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class LoanService {

    private static final Map<String, BigDecimal> RATES = Map.of(
            "HOME", new BigDecimal("8.50"),
            "PERSONAL", new BigDecimal("12.50"),
            "EDUCATION", new BigDecimal("9.00"),
            "VEHICLE", new BigDecimal("9.50")
    );

    private final LoanRepository loanRepository;
    private final EmiRepository emiRepository;
    private final EmiCalculator emiCalculator;
    private final AccountClient accountClient;
    private final KycClient kycClient;

    public LoanResponse applyForLoan(Long userId, LoanApplicationRequest request) {
        requireVerifiedKyc(userId);
        String loanType = request.getLoanType().trim().toUpperCase();
        BigDecimal rate = RATES.get(loanType);
        if (rate == null) {
            throw new InvalidLoanStateException("Loan type must be HOME, PERSONAL, EDUCATION, or VEHICLE");
        }

        Loan loan = Loan.builder()
                .userId(userId)
                .loanType(loanType)
                .principalAmount(request.getPrincipalAmount())
                .interestRate(rate)
                .tenureMonths(request.getTenureMonths())
                .status(LoanStatus.PENDING)
                .build();

        return toResponse(loanRepository.save(loan));
    }

    public List<LoanResponse> pendingLoans() {
        return loanRepository.findByStatus(LoanStatus.PENDING).stream()
                .map(this::toResponse)
                .toList();
    }

    public List<LoanResponse> getMyLoans(Long userId) {
        return loanRepository.findByUserId(userId).stream()
                .map(this::toResponse)
                .toList();
    }

    public LoanResponse getLoanForUser(Long loanId, Long userId) {
        Loan loan = loanRepository.findByIdAndUserId(loanId, userId)
                .orElseThrow(() -> new LoanNotFoundException("Loan not found"));
        return toResponse(loan);
    }

    @Transactional
    public LoanResponse approveLoan(Long loanId, Long reviewerUserId) {
        Loan loan = loanRepository.findByIdForUpdate(loanId)
                .orElseThrow(() -> new LoanNotFoundException("Loan not found"));

        if (reviewerUserId != null && reviewerUserId.equals(loan.getUserId())) {
            throw new InvalidLoanStateException("You cannot approve your own loan application");
        }

        if (loan.getStatus() != LoanStatus.PENDING) {
            throw new InvalidLoanStateException("Only a PENDING loan can be approved");
        }

        var emiAmount = emiCalculator.calculateEmi(
                loan.getPrincipalAmount(), loan.getInterestRate(), loan.getTenureMonths());

        loan.setEmiAmount(emiAmount);
        loan.setStatus(LoanStatus.ACTIVE);
        loan.setDecisionOn(java.time.LocalDateTime.now());
        loanRepository.save(loan);

        generateEmiSchedule(loan, emiAmount);

        return toResponse(loan);
    }

    @Transactional
    public LoanResponse rejectLoan(Long loanId, Long reviewerUserId) {
        Loan loan = loanRepository.findByIdForUpdate(loanId)
                .orElseThrow(() -> new LoanNotFoundException("Loan not found"));

        if (reviewerUserId != null && reviewerUserId.equals(loan.getUserId())) {
            throw new InvalidLoanStateException("You cannot reject your own loan application");
        }

        if (loan.getStatus() != LoanStatus.PENDING) {
            throw new InvalidLoanStateException("Only a PENDING loan can be rejected");
        }

        loan.setStatus(LoanStatus.REJECTED);
        loan.setDecisionOn(java.time.LocalDateTime.now());
        return toResponse(loanRepository.save(loan));
    }

    public List<EmiResponse> getEmiSchedule(Long loanId, Long userId) {
        loanRepository.findByIdAndUserId(loanId, userId)
                .orElseThrow(() -> new LoanNotFoundException("Loan not found"));

        return emiRepository.findByLoanIdOrderByInstallmentNumberAsc(loanId).stream()
                .map(this::toEmiResponse)
                .toList();
    }

    @Transactional
    public EmiResponse payNextEmi(Long loanId, Long userId, Long accountId) {

        Loan loan = loanRepository.findByIdAndUserIdForUpdate(loanId, userId)
                .orElseThrow(() -> new LoanNotFoundException("Loan not found"));

        if (loan.getStatus() != LoanStatus.ACTIVE) {
            throw new InvalidLoanStateException("Only an ACTIVE loan can accept an EMI payment");
        }

        List<Emi> schedule = emiRepository.findByLoanIdOrderByInstallmentNumberAsc(loanId);

        Emi nextDue = schedule.stream()
                .filter(e -> e.getStatus() == EmiStatus.PENDING)
                .findFirst()
                .orElseThrow(() -> new InvalidLoanStateException("No pending EMI for this loan"));

        String debitKey = "emi-" + nextDue.getId();
        BigDecimal alreadyPosted = findPosted(debitKey);
        if (alreadyPosted == null) {
            AccountInfo account = ownedActiveAccount(accountId, userId, nextDue.getAmount());
            debitForEmi(account.id(), nextDue.getAmount(), debitKey);
        }

        nextDue.setStatus(EmiStatus.PAID);
        nextDue.setPaidOn(LocalDate.now());
        emiRepository.save(nextDue);

        boolean allPaid = schedule.stream()
                .allMatch(e -> e == nextDue || e.getStatus() == EmiStatus.PAID);

        if (allPaid) {
            loan.setStatus(LoanStatus.CLOSED);
            loanRepository.save(loan);
        }

        return toEmiResponse(nextDue);
    }

    private void generateEmiSchedule(Loan loan, java.math.BigDecimal emiAmount) {
        LocalDate startDate = LocalDate.now();
        int months = loan.getTenureMonths();
        boolean zeroInterest = loan.getInterestRate() != null
                && loan.getInterestRate().compareTo(BigDecimal.ZERO) == 0;
        List<Emi> installments = new java.util.ArrayList<>(months);
        BigDecimal runningTotal = BigDecimal.ZERO;
        for (int i = 1; i <= months; i++) {
            BigDecimal installmentAmount = emiAmount;
            if (zeroInterest && i == months) {
                installmentAmount = loan.getPrincipalAmount().subtract(runningTotal);
            }
            runningTotal = runningTotal.add(installmentAmount);
            installments.add(Emi.builder()
                    .loanId(loan.getId())
                    .installmentNumber(i)
                    .dueDate(startDate.plusMonths(i))
                    .amount(installmentAmount)
                    .status(EmiStatus.PENDING)
                    .build());
        }
        emiRepository.saveAll(installments);
    }

    private void requireVerifiedKyc(Long userId) {
        try {
            KycStatusView view = kycClient.status(userId);
            if (view == null || !"VERIFIED".equals(view.status())) {
                throw new InvalidLoanStateException("KYC must be VERIFIED before applying for a loan");
            }
        } catch (FeignException.NotFound ex) {
            throw new InvalidLoanStateException("KYC must be VERIFIED before applying for a loan");
        } catch (InvalidLoanStateException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new RemoteServiceException("KYC service is unavailable");
        }
    }

    private AccountInfo ownedActiveAccount(Long accountId, Long userId, BigDecimal emiAmount) {
        AccountInfo account;
        try {
            account = accountClient.getAccount(accountId);
        } catch (FeignException.NotFound ex) {
            throw new InvalidLoanStateException("Account not found");
        } catch (RuntimeException ex) {
            throw new RemoteServiceException("Account service is unavailable");
        }
        if (account == null || account.userId() == null || !account.userId().equals(userId)) {
            throw new InvalidLoanStateException("Account not found");
        }
        if (!"ACTIVE".equals(account.status())) {
            throw new InvalidLoanStateException("Account is not active");
        }
        if (account.balance() == null || account.balance().compareTo(emiAmount) < 0) {
            throw new InvalidLoanStateException("Insufficient balance for this EMI");
        }
        return account;
    }

    private void debitForEmi(Long accountId, BigDecimal amount, String debitKey) {
        try {
            ResponseEntity<BigDecimal> response = accountClient.debit(accountId,
                    BalanceUpdateRequest.builder().amount(amount).idempotencyKey(debitKey).build());
            if (response == null || response.getBody() == null) {
                BigDecimal posted = findPosted(debitKey);
                if (posted == null) {
                    throw new RemoteServiceException("Account service returned an empty balance");
                }
            }
        } catch (FeignException ex) {
            if (ex.status() == 400) {
                throw new InvalidLoanStateException("EMI payment was rejected. Check the account balance and status.");
            }
            if (ex.status() == 409) {
                throw new InvalidLoanStateException("EMI payment conflicted with an existing ledger request.");
            }
            if (ex instanceof FeignException.NotFound) {
                throw new InvalidLoanStateException("Account not found");
            }
            BigDecimal posted = findPosted(debitKey);
            if (posted == null) {
                throw new RemoteServiceException("Account service is unavailable");
            }
        } catch (InvalidLoanStateException | RemoteServiceException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new RemoteServiceException("Account service is unavailable");
        }
    }

    private BigDecimal findPosted(String key) {
        try {
            ResponseEntity<BigDecimal> response = accountClient.postedBalance(key);
            return response == null ? null : response.getBody();
        } catch (FeignException.NotFound ex) {
            return null;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private LoanResponse toResponse(Loan loan) {
        return LoanResponse.builder()
                .id(loan.getId())
                .userId(loan.getUserId())
                .loanType(loan.getLoanType())
                .principalAmount(loan.getPrincipalAmount())
                .interestRate(loan.getInterestRate())
                .tenureMonths(loan.getTenureMonths())
                .emiAmount(loan.getEmiAmount())
                .status(loan.getStatus())
                .appliedOn(loan.getAppliedOn())
                .decisionOn(loan.getDecisionOn())
                .build();
    }

    private EmiResponse toEmiResponse(Emi emi) {
        return EmiResponse.builder()
                .id(emi.getId())
                .installmentNumber(emi.getInstallmentNumber())
                .dueDate(emi.getDueDate())
                .amount(emi.getAmount())
                .status(emi.getStatus())
                .paidOn(emi.getPaidOn())
                .build();
    }
}