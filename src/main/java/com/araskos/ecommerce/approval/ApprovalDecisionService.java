package com.araskos.ecommerce.approval;

import com.araskos.ecommerce.approval.dto.ApprovalResponse;
import com.araskos.ecommerce.audit.AuditService;
import com.araskos.ecommerce.common.BusinessException;
import com.araskos.ecommerce.common.ResourceNotFoundException;
import com.araskos.ecommerce.order.OrderService;
import com.araskos.ecommerce.purchase.PurchaseService;
import com.araskos.ecommerce.security.Actor;
import com.araskos.ecommerce.stock.StockService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * Approving a request carries out the action it describes (receive the purchase, apply the
 * adjustment, cancel the order) in the same transaction; rejecting leaves everything unchanged.
 */
@Service
@RequiredArgsConstructor
public class ApprovalDecisionService {

    private final ApprovalRequestRepository repository;
    private final PurchaseService purchaseService;
    private final StockService stockService;
    private final OrderService orderService;
    private final AuditService auditService;
    private final com.araskos.ecommerce.notification.NotificationService notificationService;

    @Transactional(readOnly = true)
    public List<ApprovalResponse> find(ApprovalStatus status, boolean onlyMine) {
        return repository.find(status, onlyMine ? Actor.id() : null).stream().map(ApprovalResponse::from).toList();
    }

    public long pendingCount() {
        return repository.countByStatus(ApprovalStatus.PENDING);
    }

    @Transactional
    public ApprovalResponse approve(Long id, String note) {
        ApprovalRequest request = findPending(id);
        switch (request.getType()) {
            case PURCHASE -> purchaseService.receive(request.getTargetId());
            case STOCK_ADJUSTMENT -> stockService.applyAdjustment(request.getTargetId(), request.getQuantity(),
                    "%s (approved request #%d)".formatted(request.getReason(), request.getId()), request.getRequestedById());
            case ORDER_CANCEL -> orderService.cancel(request.getTargetId());
        }
        decide(request, ApprovalStatus.APPROVED, note);
        auditService.record("approval.approve", "ApprovalRequest", id, request.getSummary());
        return ApprovalResponse.from(request);
    }

    @Transactional
    public ApprovalResponse reject(Long id, String note) {
        ApprovalRequest request = findPending(id);
        if (request.getType() == ApprovalType.PURCHASE) {
            purchaseService.reject(request.getTargetId());
        }
        decide(request, ApprovalStatus.REJECTED, note);
        auditService.record("approval.reject", "ApprovalRequest", id,
                request.getSummary() + (note != null && !note.isBlank() ? " - " + note.trim() : ""));
        return ApprovalResponse.from(request);
    }

    private ApprovalRequest findPending(Long id) {
        ApprovalRequest request = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Approval request not found: " + id));
        if (request.getStatus() != ApprovalStatus.PENDING) {
            throw new BusinessException("This request was already " + request.getStatus().name().toLowerCase(java.util.Locale.ROOT));
        }
        // Four-eyes rule: nobody signs off on their own request
        if (Objects.equals(request.getRequestedById(), Actor.id()) && !Actor.isSystem()) {
            throw new BusinessException("You cannot decide on your own request");
        }
        return request;
    }

    private void decide(ApprovalRequest request, ApprovalStatus status, String note) {
        request.setStatus(status);
        request.setDecidedById(Actor.id());
        request.setDecidedByName(Actor.name());
        request.setDecisionNote(note == null || note.isBlank() ? null : note.trim());
        request.setDecidedAt(LocalDateTime.now());
        String verb = status == ApprovalStatus.APPROVED ? "approved" : "rejected";
        notificationService.notify(request.getRequestedById(),
                status == ApprovalStatus.APPROVED ? "REQUEST_APPROVED" : "REQUEST_REJECTED",
                "%s %s your request".formatted(Actor.name(), verb),
                request.getSummary() + (request.getDecisionNote() != null ? ": \"" + request.getDecisionNote() + "\"" : ""),
                "#/approvals");
    }
}
