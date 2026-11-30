package com.araskos.ecommerce.audit;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

    @Query(value = """
            select a from AuditLog a
            where (:action = '' or a.action like concat(:action, '%'))
              and (:search = '' or a.actorName ilike concat('%', :search, '%') escape '\\'
                               or a.details ilike concat('%', :search, '%') escape '\\')
            """,
            countQuery = """
            select count(a) from AuditLog a
            where (:action = '' or a.action like concat(:action, '%'))
              and (:search = '' or a.actorName ilike concat('%', :search, '%') escape '\\'
                               or a.details ilike concat('%', :search, '%') escape '\\')
            """)
    Page<AuditLog> search(@Param("action") String action, @Param("search") String search, Pageable pageable);

    long countByCreatedAtAfter(LocalDateTime since);
}
