package com.bankingapp.kycservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.*;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class SubmitKycRequest {

    @NotBlank(message = "Document type is required")
    @Pattern(regexp = "(?i)AADHAAR|PAN|PASSPORT", message = "Document type must be AADHAAR, PAN, or PASSPORT")
    private String documentType;

    @NotBlank(message = "Document number is required")
    @Size(max = 50, message = "Document number must be at most 50 characters")
    private String documentNumber;
}