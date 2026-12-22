package com.settlex.dto;

import com.settlex.entity.PaymentMethod;
import com.settlex.entity.SettlementAlgorithm;
import com.settlex.entity.SettlementStatus;
import com.settlex.entity.TransferStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/** Request and response payloads for settlement preview, history and confirmation. */
public final class SettlementDtos {

    private SettlementDtos() {
    }

    /** AUTO picks EXACT when the group size is within the exact limit, otherwise GREEDY. */
    public enum AlgorithmPreference {
        AUTO,
        GREEDY,
        EXACT
    }

    public record PreviewRequest(AlgorithmPreference algorithm) {

        public AlgorithmPreference algorithmOrDefault() {
            return algorithm == null ? AlgorithmPreference.AUTO : algorithm;
        }
    }

    public record ConfirmRequest(
            @NotNull PaymentMethod paymentMethod,
            @Size(max = 100) String reference) {
    }

    public record TransferResponse(
            Long id,
            Long fromUserId,
            String fromUserName,
            Long toUserId,
            String toUserName,
            long amountMinor,
            TransferStatus status) {
    }

    public record PaymentRecordResponse(
            Long id,
            Long transferId,
            Long payerId,
            String payerName,
            Long payeeId,
            String payeeName,
            long amountMinor,
            String currency,
            PaymentMethod paymentMethod,
            String reference,
            boolean externallyVerified,
            Long recordedBy,
            Instant recordedAt) {
    }

    public record SettlementResponse(
            Long id,
            Long groupId,
            SettlementStatus status,
            SettlementAlgorithm algorithm,
            String currency,
            long totalAmountMinor,
            int transferCount,
            Long createdBy,
            String createdByName,
            Instant createdAt,
            Long confirmedBy,
            Instant confirmedAt,
            List<TransferResponse> transfers,
            List<PaymentRecordResponse> paymentRecords) {
    }

    public record SettlementSummaryResponse(
            Long id,
            SettlementStatus status,
            SettlementAlgorithm algorithm,
            String currency,
            long totalAmountMinor,
            int transferCount,
            Instant createdAt,
            Instant confirmedAt) {
    }
}
