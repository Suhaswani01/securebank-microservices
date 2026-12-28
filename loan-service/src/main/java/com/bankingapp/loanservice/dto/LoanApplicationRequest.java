package com.bankingapp.loanservice.dto;

import jakarta.validation.constraints.*;
import lombok.*;

import java.math.BigDecimal;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class LoanApplicationRequest {

    @NotBlank(message = "Loan type is required")
    @Pattern(regexp = "HOME|PERSONAL|EDUCATION|VEHICLE",
            message = "Loan type must be HOME, PERSONAL, EDUCATION, or VEHICLE")
    private String loanType;

    @NotNull
    @DecimalMin(value = "100.00", message = "Principal amount must be at least 100.00")
    @DecimalMax(value = "100000000.00", message = "Principal amount cannot exceed 100000000.00")
    @Digits(integer = 9, fraction = 2, message = "Principal amount must have at most 2 decimal places")
    private BigDecimal principalAmount;

    @NotNull
    @Min(value = 1, message = "Tenure must be at least 1 month")
    @Max(value = 360, message = "Tenure cannot exceed 360 months")
    private Integer tenureMonths;
}