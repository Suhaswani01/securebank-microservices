package com.bankingapp.kycservice.service;

import com.bankingapp.kycservice.dto.*;
import com.bankingapp.kycservice.entity.KycRecord;
import com.bankingapp.kycservice.entity.KycStatus;
import com.bankingapp.kycservice.exception.InvalidKycStateException;
import com.bankingapp.kycservice.exception.KycNotFoundException;
import com.bankingapp.kycservice.repositories.KycRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class KycService {

    private final KycRepository kycRepository;

    public KycResponse submitKyc(Long userId, SubmitKycRequest request) {

        KycRecord record = kycRepository.findByUserId(userId).orElse(null);

        if (record != null) {
            if (record.getStatus() == KycStatus.VERIFIED) {
                throw new InvalidKycStateException("KYC is already verified and cannot be resubmitted");
            }
            // Resubmitting after a rejection, or updating a pending submission
            record.setDocumentType(request.getDocumentType());
            record.setDocumentNumber(request.getDocumentNumber());
            record.setStatus(KycStatus.PENDING);
            record.setRemarks(null);
            record.setSubmittedOn(LocalDateTime.now());
            record.setReviewedOn(null);
        } else {
            record = KycRecord.builder()
                    .userId(userId)
                    .documentType(request.getDocumentType())
                    .documentNumber(request.getDocumentNumber())
                    .status(KycStatus.PENDING)
                    .build();
        }

        return toCustomerResponse(kycRepository.save(record));
    }

    public KycResponse getMyKyc(Long userId) {
        KycRecord record = kycRepository.findByUserId(userId)
                .orElseThrow(() -> new KycNotFoundException("No KYC record found"));
        return toCustomerResponse(record);
    }

    public List<KycResponse> pending() {
        return kycRepository.findByStatus(KycStatus.PENDING).stream()
                .map(this::toResponse)
                .toList();
    }

    public KycStatusResponse statusForUser(Long userId) {
        KycRecord record = kycRepository.findByUserId(userId)
                .orElseThrow(() -> new KycNotFoundException("No KYC record found"));
        return new KycStatusResponse(record.getStatus().name());
    }

    @Transactional
    public KycResponse reviewKyc(Long kycId, ReviewKycRequest request) {

        if (request.getStatus() == KycStatus.PENDING) {
            throw new InvalidKycStateException("Review must set status to VERIFIED or REJECTED");
        }

        KycRecord record = kycRepository.findByIdForUpdate(kycId)
                .orElseThrow(() -> new KycNotFoundException("KYC record not found"));

        if (record.getStatus() != KycStatus.PENDING) {
            throw new InvalidKycStateException("Only a PENDING KYC record can be reviewed");
        }

        record.setStatus(request.getStatus());
        record.setRemarks(request.getRemarks());
        record.setReviewedOn(LocalDateTime.now());

        return toResponse(kycRepository.save(record));
    }

    private KycResponse toCustomerResponse(KycRecord record) {
        KycResponse response = toResponse(record);
        response.setDocumentNumber(mask(record.getDocumentNumber()));
        return response;
    }

    private String mask(String documentNumber) {
        if (documentNumber == null || documentNumber.length() <= 4) {
            return "****";
        }
        return "*".repeat(documentNumber.length() - 4) + documentNumber.substring(documentNumber.length() - 4);
    }

    private KycResponse toResponse(KycRecord record) {
        return KycResponse.builder()
                .id(record.getId())
                .userId(record.getUserId())
                .documentType(record.getDocumentType())
                .documentNumber(record.getDocumentNumber())
                .status(record.getStatus())
                .remarks(record.getRemarks())
                .submittedOn(record.getSubmittedOn())
                .reviewedOn(record.getReviewedOn())
                .build();
    }
}