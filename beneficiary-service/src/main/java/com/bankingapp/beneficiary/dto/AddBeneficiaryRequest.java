package com.bankingapp.beneficiary.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.*;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class AddBeneficiaryRequest {

    @NotBlank(message = "Beneficiary account number is required")
    @Size(max = 20, message = "Beneficiary account number must be at most 20 characters")
    private String beneficiaryAccountNumber;

    @NotBlank(message = "Beneficiary name is required")
    private String beneficiaryName;

    @NotBlank(message = "Bank name is required")
    private String bankName;
}