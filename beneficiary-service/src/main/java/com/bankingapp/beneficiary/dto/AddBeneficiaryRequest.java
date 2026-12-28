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
    @Size(max = 255, message = "Beneficiary name must be at most 255 characters")
    private String beneficiaryName;

    @NotBlank(message = "Bank name is required")
    @Size(max = 255, message = "Bank name must be at most 255 characters")
    private String bankName;
}