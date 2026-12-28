package com.bankingapp.kycservice.dto;

import com.bankingapp.kycservice.entity.KycStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.*;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class ReviewKycRequest {

    @NotNull(message = "Status is required")
    private KycStatus status; // VERIFIED or REJECTED

    @Size(max = 255, message = "Remarks must be at most 255 characters")
    private String remarks;
}