package com.settlex.mapper;

import com.settlex.dto.SettlementDtos;
import com.settlex.entity.PaymentRecord;
import com.settlex.entity.Settlement;
import com.settlex.entity.SettlementTransfer;
import com.settlex.entity.User;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Maps settlement entities to API DTOs. */
public final class SettlementMapper {

    private SettlementMapper() {
    }

    public static SettlementDtos.SettlementResponse toResponse(Settlement settlement,
                                                               List<SettlementTransfer> transfers,
                                                               List<PaymentRecord> paymentRecords,
                                                               Map<Long, User> users) {
        return new SettlementDtos.SettlementResponse(
                settlement.getId(),
                settlement.getGroupId(),
                settlement.getStatus(),
                settlement.getAlgorithm(),
                settlement.getCurrency(),
                settlement.getTotalAmountMinor(),
                settlement.getTransferCount(),
                settlement.getCreatedBy(),
                nameOf(users, settlement.getCreatedBy()),
                settlement.getCreatedAt(),
                settlement.getConfirmedBy(),
                settlement.getConfirmedAt(),
                toTransferResponses(transfers, users),
                toPaymentRecordResponses(paymentRecords, users));
    }

    public static List<SettlementDtos.TransferResponse> toTransferResponses(List<SettlementTransfer> transfers,
                                                                             Map<Long, User> users) {
        List<SettlementDtos.TransferResponse> responses = new ArrayList<>();
        for (SettlementTransfer transfer : transfers) {
            responses.add(new SettlementDtos.TransferResponse(
                    transfer.getId(),
                    transfer.getFromUserId(),
                    nameOf(users, transfer.getFromUserId()),
                    transfer.getToUserId(),
                    nameOf(users, transfer.getToUserId()),
                    transfer.getAmountMinor(),
                    transfer.getStatus()));
        }
        return responses;
    }

    public static List<SettlementDtos.PaymentRecordResponse> toPaymentRecordResponses(List<PaymentRecord> records,
                                                                                       Map<Long, User> users) {
        List<SettlementDtos.PaymentRecordResponse> responses = new ArrayList<>();
        for (PaymentRecord record : records) {
            responses.add(new SettlementDtos.PaymentRecordResponse(
                    record.getId(),
                    record.getTransferId(),
                    record.getPayerId(),
                    nameOf(users, record.getPayerId()),
                    record.getPayeeId(),
                    nameOf(users, record.getPayeeId()),
                    record.getAmountMinor(),
                    record.getCurrency(),
                    record.getPaymentMethod(),
                    record.getReference(),
                    record.isExternallyVerified(),
                    record.getRecordedBy(),
                    record.getRecordedAt()));
        }
        return responses;
    }

    public static SettlementDtos.SettlementSummaryResponse toSummary(Settlement settlement) {
        return new SettlementDtos.SettlementSummaryResponse(
                settlement.getId(),
                settlement.getStatus(),
                settlement.getAlgorithm(),
                settlement.getCurrency(),
                settlement.getTotalAmountMinor(),
                settlement.getTransferCount(),
                settlement.getCreatedAt(),
                settlement.getConfirmedAt());
    }

    private static String nameOf(Map<Long, User> users, Long userId) {
        User user = userId == null ? null : users.get(userId);
        return user != null ? user.getName() : "Unknown user";
    }
}
