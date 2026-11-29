package com.araskos.ecommerce.approval.dto;

import com.araskos.ecommerce.approval.ApprovalRequest;
import com.araskos.ecommerce.approval.ApprovalStatus;
import com.araskos.ecommerce.approval.ApprovalType;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record ApprovalResponse(
        Long id, ApprovalType type, ApprovalStatus status, Long targetId, Integer quantity, BigDecimal amount,
        String summary, String reason, String requestedByName, String decidedByName, String decisionNote,
        LocalDateTime decidedAt, LocalDateTime createdAt
) {
    public static ApprovalResponse from(ApprovalRequest a) {
        return new ApprovalResponse(a.getId(), a.getType(), a.getStatus(), a.getTargetId(), a.getQuantity(),
                a.getAmount(), a.getSummary(), a.getReason(), a.getRequestedByName(), a.getDecidedByName(),
                a.getDecisionNote(), a.getDecidedAt(), a.getCreatedAt());
    }
}
