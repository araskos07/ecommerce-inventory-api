package com.araskos.ecommerce.approval;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * A request waiting for a manager's decision. It stores everything needed to carry out the action
 * later: the target record, the quantity and the reason. Nothing changes until it is approved.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "approval_requests")
public class ApprovalRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ApprovalType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ApprovalStatus status = ApprovalStatus.PENDING;

    // The purchase, product or order this request is about
    @Column(name = "target_id", nullable = false)
    private Long targetId;

    private Integer quantity;

    @Column(precision = 14, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 300)
    private String summary;

    // As long as the longest text it is copied from (a purchase note)
    @Column(length = 500)
    private String reason;

    @Column(name = "requested_by_id")
    private Long requestedById;

    @Column(name = "requested_by_name", nullable = false, length = 130)
    private String requestedByName;

    @Column(name = "decided_by_id")
    private Long decidedById;

    @Column(name = "decided_by_name", length = 130)
    private String decidedByName;

    @Column(name = "decision_note", length = 300)
    private String decisionNote;

    @Column(name = "decided_datetime")
    private LocalDateTime decidedAt;

    // Two managers deciding the same request at once: the second one fails instead of running the action twice
    @Version
    private Long version;

    @CreationTimestamp
    @Column(name = "created_datetime", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
