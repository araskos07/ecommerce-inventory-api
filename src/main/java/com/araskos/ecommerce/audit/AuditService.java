package com.araskos.ecommerce.audit;

import com.araskos.ecommerce.common.PageResponse;
import com.araskos.ecommerce.security.CurrentUser;
import com.araskos.ecommerce.user.User;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * Writes the audit trail. The acting user's id comes from the token and role from the database;
 * explicitly scoped system work (startup, demo data) is recorded as "System".
 */
@Service
@RequiredArgsConstructor
public class AuditService {

    private final AuditLogRepository repository;
    private final com.araskos.ecommerce.user.UserRepository userRepository;

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String action, String entityType, Long entityId, String details) {
        AuditLog log = base(action, entityType, entityId, details);
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Jwt jwt) {
            log.setActorId(CurrentUser.id(jwt));
            log.setActorName(String.valueOf(jwt.getClaims().getOrDefault("name", "Unknown")));
            log.setActorRole(userRepository.findById(log.getActorId())
                    .map(user -> user.getRole().name()).orElse(null));
        } else {
            log.setActorName(com.araskos.ecommerce.security.Actor.name());
        }
        repository.save(log);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordAs(User user, String action, String entityType, Long entityId, String details) {
        AuditLog log = base(action, entityType, entityId, details);
        log.setActorId(user.getId());
        log.setActorName(user.getFullName());
        log.setActorRole(user.getRole().name());
        repository.save(log);
    }

    @Transactional(readOnly = true)
    public PageResponse<AuditEntry> search(String action, String search, Pageable pageable) {
        return PageResponse.of(repository.search(action == null ? "" : action,
                com.araskos.ecommerce.common.SearchTerm.of(search), pageable), AuditEntry::from);
    }

    public long countSince(LocalDateTime since) {
        return repository.countByCreatedAtAfter(since);
    }

    private AuditLog base(String action, String entityType, Long entityId, String details) {
        AuditLog log = new AuditLog();
        log.setAction(action);
        log.setEntityType(entityType);
        log.setEntityId(entityId);
        log.setDetails(details != null && details.length() > 500 ? details.substring(0, 500) : details);
        return log;
    }

    public record AuditEntry(Long id, String actorName, String actorRole, String action, String entityType,
                             Long entityId, String details, LocalDateTime createdAt) {
        static AuditEntry from(AuditLog a) {
            return new AuditEntry(a.getId(), a.getActorName(), a.getActorRole(), a.getAction(), a.getEntityType(),
                    a.getEntityId(), a.getDetails(), a.getCreatedAt());
        }
    }
}
