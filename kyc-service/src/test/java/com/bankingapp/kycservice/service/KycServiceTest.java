package com.bankingapp.kycservice.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bankingapp.kycservice.exception.InvalidKycStateException;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.bankingapp.kycservice.dto.ReviewKycRequest;
import com.bankingapp.kycservice.dto.SubmitKycRequest;
import com.bankingapp.kycservice.entity.KycRecord;
import com.bankingapp.kycservice.entity.KycStatus;
import com.bankingapp.kycservice.repositories.KycRepository;

@ExtendWith(MockitoExtension.class)
class KycServiceTest {

    @Mock
    private KycRepository kycRepository;

    @InjectMocks
    private KycService kycService;

    @Test
    void submitKyc_resubmission_updatesSubmittedOn() {
        LocalDateTime oldTime = LocalDateTime.of(2025, 1, 1, 10, 0);
        KycRecord existing = KycRecord.builder()
                .id(1L)
                .userId(10L)
                .documentType("PAN")
                .documentNumber("ABCDE1234F")
                .status(KycStatus.REJECTED)
                .remarks("blurry")
                .submittedOn(oldTime)
                .reviewedOn(oldTime.plusDays(1))
                .build();
        when(kycRepository.findByUserIdForUpdate(10L)).thenReturn(Optional.of(existing));
        when(kycRepository.save(any(KycRecord.class))).thenAnswer(inv -> inv.getArgument(0));

        var resp = kycService.submitKyc(10L, SubmitKycRequest.builder()
                .documentType("PAN")
                .documentNumber("ABCDE1234F")
                .build());

        assertThat(resp.getStatus()).isEqualTo(KycStatus.PENDING);
        assertThat(resp.getSubmittedOn()).isAfter(oldTime);
        assertThat(resp.getReviewedOn()).isNull();
    }

    @Test
    void reviewKyc_usesPessimisticLock() {
        KycRecord record = KycRecord.builder()
                .id(5L)
                .userId(10L)
                .documentType("PAN")
                .documentNumber("ABCDE1234F")
                .status(KycStatus.PENDING)
                .build();
        when(kycRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(record));
        when(kycRepository.save(record)).thenReturn(record);

        var resp = kycService.reviewKyc(5L, ReviewKycRequest.builder()
                .status(KycStatus.VERIFIED)
                .remarks("ok")
                .build(), 99L);

        assertThat(resp.getStatus()).isEqualTo(KycStatus.VERIFIED);
        verify(kycRepository).findByIdForUpdate(5L);
    }

    @Test
    void reviewKyc_selfReview_throwsInvalidState() {
        KycRecord record = KycRecord.builder()
                .id(5L)
                .userId(10L)
                .documentType("PAN")
                .documentNumber("ABCDE1234F")
                .status(KycStatus.PENDING)
                .build();
        when(kycRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(record));

        assertThatThrownBy(() -> kycService.reviewKyc(5L, ReviewKycRequest.builder()
                .status(KycStatus.VERIFIED)
                .remarks("self")
                .build(), 10L))
                .isInstanceOf(InvalidKycStateException.class)
                .hasMessageContaining("own KYC");

        verify(kycRepository, never()).save(any());
    }
}
