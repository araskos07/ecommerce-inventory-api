package com.araskos.ecommerce.assistant.tool;

import com.araskos.ecommerce.approval.ApprovalController;
import com.araskos.ecommerce.approval.ApprovalStatus;
import com.araskos.ecommerce.approval.ApprovalType;
import com.araskos.ecommerce.approval.dto.ApprovalResponse;
import com.araskos.ecommerce.security.Actor;
import com.araskos.ecommerce.user.Permission;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

/**
 * Requests waiting for a decision. People who decide approvals see every request; everyone else only the
 * ones they raised (the controller applies the same rule).
 */
@Component
public class PendingApprovalsTool implements AssistantTool {

    static final int MAX_ROWS = 20;

    private final ApprovalController approvals;

    public PendingApprovalsTool(ApprovalController approvals) {
        this.approvals = approvals;
    }

    @Override
    public String name() {
        return "pending_approvals";
    }

    @Override
    public String description() {
        return "Approval requests that are still waiting for a decision (large purchases, stock corrections,"
                + " order cancellations): how many there are and the oldest " + MAX_ROWS + ". People who decide"
                + " approvals see all requests, everyone else only their own.";
    }

    @Override
    public String schema() {
        return """
                {"type":"object","properties":{},"additionalProperties":false}""";
    }

    @Override
    public Permission permission() {
        return null;
    }

    @Override
    public Object run(ToolArgs args) {
        args.only();
        List<ApprovalResponse> pending = approvals.list(ApprovalStatus.PENDING);
        List<Row> rows = pending.stream()
                .sorted(Comparator.comparing(ApprovalResponse::createdAt, Comparator.nullsLast(Comparator.naturalOrder())))
                .limit(MAX_ROWS)
                .map(a -> new Row(a.id(), a.type(), Clip.text(a.summary()), a.amount(), a.quantity(),
                        Clip.text(a.reason()), Clip.text(a.requestedByName()), a.createdAt()))
                .toList();
        String scope = Actor.can(Permission.APPROVALS_DECIDE) ? "all pending requests" : "only requests you raised";
        return new Result(scope, pending.size(), rows);
    }

    record Row(Long id, ApprovalType type, String summary, BigDecimal amount, Integer quantity, String reason,
               String requestedBy, LocalDateTime requestedAt) {
    }

    record Result(String scope, int pending, List<Row> oldest) {
    }
}
