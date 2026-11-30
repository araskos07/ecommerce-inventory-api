package com.araskos.ecommerce.approval;

import com.araskos.ecommerce.approval.dto.ApprovalResponse;
import com.araskos.ecommerce.audit.AuditService;
import com.araskos.ecommerce.common.BusinessException;
import com.araskos.ecommerce.security.Actor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

/** Creates approval requests. Deciding them is in ApprovalDecisionService. */
@Service
@RequiredArgsConstructor
public class ApprovalService {

    private final ApprovalRequestRepository repository;
    private final AuditService auditService;
    private final com.araskos.ecommerce.notification.NotificationService notificationService;

    @Transactional
    public ApprovalResponse submit(ApprovalType type, Long targetId, Integer quantity, BigDecimal amount,
                                   String summary, String reason) {
        if (repository.existsByTypeAndTargetIdAndStatus(type, targetId, ApprovalStatus.PENDING)) {
            throw new BusinessException("There is already a pending request for this");
        }
        ApprovalRequest request = new ApprovalRequest();
        request.setType(type);
        request.setTargetId(targetId);
        request.setQuantity(quantity);
        request.setAmount(amount);
        request.setSummary(summary);
        request.setReason(reason);
        request.setRequestedById(Actor.id());
        request.setRequestedByName(Actor.name());
        repository.save(request);
        auditService.record("approval.request", "ApprovalRequest", request.getId(), summary);
        notificationService.notifyDeciders("REQUEST_NEW", Actor.name() + " needs your approval", summary, "#/approvals");
        return ApprovalResponse.from(request);
    }

    /** Units of the stock adjustments one person asked for on one product since a moment that still wait. */
    @Transactional(readOnly = true)
    public long pendingAdjustedUnits(Long productId, Long userId, java.time.LocalDateTime since) {
        return repository.pendingAdjustedUnits(productId, userId, since);
    }
}
