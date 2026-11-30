package com.araskos.ecommerce.operability;

import com.araskos.ecommerce.approval.ApprovalRequestRepository;
import com.araskos.ecommerce.approval.ApprovalStatus;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
public class OperationalMetrics {
    private final MeterRegistry registry;

    public OperationalMetrics(MeterRegistry registry, ApprovalRequestRepository approvals) {
        this.registry = registry;
        Gauge.builder("depotly.approvals.pending", approvals, r -> r.countByStatus(ApprovalStatus.PENDING))
                .description("Approval requests awaiting a decision").register(registry);
    }

    public void refusedSignIn(String reason) {
        registry.counter("depotly.signins.refused", "reason", reason).increment();
    }

    public void conflict() { registry.counter("depotly.http.conflicts").increment(); }
    public void assistantCall() { registry.counter("depotly.assistant.calls").increment(); }
    public void assistantRefusal(String reason) {
        registry.counter("depotly.assistant.refusals", "reason", reason).increment();
    }
}
