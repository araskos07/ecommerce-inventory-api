package com.araskos.ecommerce.approval;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ApprovalRequestRepository extends JpaRepository<ApprovalRequest, Long> {

    @Query("""
            select a from ApprovalRequest a
            where (:status is null or a.status = :status)
              and (:requesterId is null or a.requestedById = :requesterId)
            order by case when a.status = com.araskos.ecommerce.approval.ApprovalStatus.PENDING then 0 else 1 end,
                     a.createdAt desc
            limit 200
            """)
    List<ApprovalRequest> find(@Param("status") ApprovalStatus status, @Param("requesterId") Long requesterId);

    long countByStatus(ApprovalStatus status);

    long countByStatusAndDecidedAtAfter(ApprovalStatus status, java.time.LocalDateTime since);

    boolean existsByTypeAndTargetIdAndStatus(ApprovalType type, Long targetId, ApprovalStatus status);
}
