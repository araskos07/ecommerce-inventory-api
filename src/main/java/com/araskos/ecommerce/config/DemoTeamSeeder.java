package com.araskos.ecommerce.config;

import com.araskos.ecommerce.approval.ApprovalDecisionService;
import com.araskos.ecommerce.approval.ApprovalRequest;
import com.araskos.ecommerce.audit.AuditLog;
import com.araskos.ecommerce.order.OrderService;
import com.araskos.ecommerce.order.OrderStatus;
import com.araskos.ecommerce.purchase.PurchaseService;
import com.araskos.ecommerce.purchase.dto.PurchaseRequest;
import com.araskos.ecommerce.stock.StockService;
import com.araskos.ecommerce.stock.dto.StockAdjustmentRequest;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.User;
import com.araskos.ecommerce.user.UserRepository;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Adds a demo team below the owner (a manager, a warehouse clerk and a sales assistant) and lets them
 * do a few days of work through the normal services, signed in as themselves. That leaves the approval
 * inbox with open requests and the audit log with a believable history. Missing staff accounts are
 * created on every start; the sample work runs only while there are no approval requests at all.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class DemoTeamSeeder {

    static final String MANAGER_EMAIL = "manager@ecommerce.local";

    private final UserRepository userRepository;
    private final UserService userService;
    private final StockService stockService;
    private final PurchaseService purchaseService;
    private final OrderService orderService;
    private final ApprovalDecisionService decisions;
    private final EntityManager entityManager;
    private final TransactionTemplate transactionTemplate;

    void ensureTeam() {
        com.araskos.ecommerce.security.Actor.runAsSystem(this::seedTeam);
    }

    private void seedTeam() {
        User owner = userRepository.findByEmailIgnoreCaseAndDeletedAtIsNull("admin@ecommerce.local").orElse(null);
        User manager = staff("Karolina", "Wrona", MANAGER_EMAIL, "Manager123!", Role.MANAGER);
        User warehouse = staff("Bartek", "Lis", "warehouse@ecommerce.local", "Warehouse123!", Role.WAREHOUSE);
        User sales = staff("Ola", "Mazur", "sales@ecommerce.local", "Sales123!", Role.SALES);
        Long approvals = transactionTemplate.execute(s -> entityManager.createQuery(
                "select count(a) from ApprovalRequest a", Long.class).getSingleResult());
        if (approvals != null && approvals > 0) {
            return;
        }

        List<Long> pendingOrders = transactionTemplate.execute(s -> entityManager.createQuery(
                        "select o.id from Order o where o.status = :st and o.deletedAt is null order by o.createdAt desc", Long.class)
                .setParameter("st", OrderStatus.PENDING).setMaxResults(6).getResultList());
        List<Long> products = transactionTemplate.execute(s -> entityManager.createQuery(
                        "select p.id from Product p where p.deletedAt is null order by p.id", Long.class)
                .setMaxResults(6).getResultList());
        if (products == null || products.size() < 3) {
            return;
        }
        List<Object[]> stocked = products.stream().limit(3).map(id -> new Object[]{id}).toList();

        // Each step: who, how many hours ago, what
        List<Long> auditMark = new ArrayList<>();
        mark(auditMark);

        // A routine delivery the manager booked in (managers never need approval)
        as(manager, () -> purchaseService.create(new PurchaseRequest("Nordic Home & Tech Wholesale",
                "NHT-2026-0412", LocalDate.now().minusDays(4), "Weekly top-up",
                stocked.stream().map(p -> new PurchaseRequest.Item((Long) p[0], 25, new BigDecimal("31.50"))).toList())));
        backdate(auditMark, 96);

        as(warehouse, () -> stockService.adjust(new StockAdjustmentRequest((Long) stocked.get(1)[0], 22,
                "Recount found an unbooked pallet")));
        Long rejectedAdj = lastApprovalId();
        backdate(auditMark, 70);

        as(manager, () -> decisions.reject(rejectedAdj, "Pallet belongs to the returns area, recount first"));
        backdate(auditMark, 66);

        as(warehouse, () -> stockService.adjust(new StockAdjustmentRequest((Long) stocked.get(2)[0], -4,
                "Two boxes crushed in delivery")));
        backdate(auditMark, 49);

        if (pendingOrders != null && pendingOrders.size() >= 3) {
            as(sales, () -> orderService.requestCancel(pendingOrders.get(2), "Customer ordered the wrong colour"));
            Long approvedCancel = lastApprovalId();
            backdate(auditMark, 30);
            as(manager, () -> decisions.approve(approvedCancel, "OK, refund via the original payment"));
            backdate(auditMark, 28);

            as(warehouse, () -> orderService.complete(pendingOrders.get(1)));
            backdate(auditMark, 20);

            as(sales, () -> orderService.requestCancel(pendingOrders.get(0), "Customer found it cheaper elsewhere and asked to cancel"));
            backdate(auditMark, 3);
        }

        as(warehouse, () -> purchaseService.create(new PurchaseRequest("Baltic Electronics Distribution",
                "BED-2026-1187", LocalDate.now(), "Stock-up before the holiday season",
                List.of(new PurchaseRequest.Item((Long) stocked.get(0)[0], 30, new BigDecimal("118.40")),
                        new PurchaseRequest.Item((Long) stocked.get(1)[0], 20, new BigDecimal("54.90"))))));
        backdate(auditMark, 2);

        as(warehouse, () -> stockService.adjust(new StockAdjustmentRequest((Long) stocked.get(0)[0], -18,
                "Water damage in aisle 4, written off")));
        backdate(auditMark, 1);

        transactionTemplate.executeWithoutResult(s -> {
            LocalDateTime now = LocalDateTime.now();
            setLogin(manager, now.minusHours(26));
            setLogin(warehouse, now.minusHours(1));
            setLogin(sales, now.minusHours(3));
            if (owner != null && owner.getLastLoginAt() == null) {
                setLogin(owner, now.minusDays(2));
            }
        });
        log.info("Demo team ready: manager, warehouse and sales accounts with sample approval requests");
    }

    private User staff(String first, String last, String email, String password, Role role) {
        var existing = userRepository.findByEmailIgnoreCaseAndDeletedAtIsNull(email);
        if (existing.isPresent()) {
            return existing.get();
        }
        Long id = userService.create(new CreateUserRequest(first, last, email, null, password, role)).id();
        LocalDateTime joined = LocalDateTime.now().minusDays(120);
        transactionTemplate.executeWithoutResult(s -> entityManager
                .createQuery("update User u set u.createdAt = :c, u.updatedAt = :c where u.id = :id")
                .setParameter("c", joined).setParameter("id", id).executeUpdate());
        return userRepository.findById(id).orElseThrow();
    }

    /** Runs the work signed in as the given staff member, so approvals and audit entries name them. */
    private void as(User user, Runnable work) {
        List<GrantedAuthority> authorities = new ArrayList<>();
        authorities.add(new SimpleGrantedAuthority("ROLE_" + user.getRole().name()));
        user.getRole().permissions().forEach(p -> authorities.add(new SimpleGrantedAuthority(p.name())));
        Jwt jwt = Jwt.withTokenValue("demo-seed").header("alg", "none").subject(String.valueOf(user.getId()))
                .claim("name", user.getFullName()).claim("roles", List.of(user.getRole().name()))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        var previous = SecurityContextHolder.getContext();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new JwtAuthenticationToken(jwt, authorities));
        SecurityContextHolder.setContext(context);
        try {
            work.run();
        } catch (RuntimeException ex) {
            log.debug("Skipped demo team step: {}", ex.getMessage());
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    private Long lastApprovalId() {
        return transactionTemplate.execute(s -> entityManager.createQuery(
                "select max(a.id) from ApprovalRequest a", Long.class).getSingleResult());
    }

    private void mark(List<Long> mark) {
        mark.clear();
        mark.add(maxId("AuditLog"));
        mark.add(maxId("ApprovalRequest"));
    }

    private Long maxId(String entity) {
        Long id = transactionTemplate.execute(s -> entityManager.createQuery(
                "select coalesce(max(e.id), 0) from " + entity + " e", Long.class).getSingleResult());
        return id == null ? 0L : id;
    }

    /** Moves everything written since the last mark back in time. */
    private void backdate(List<Long> mark, int hoursAgo) {
        LocalDateTime at = LocalDateTime.now().minusHours(hoursAgo).withSecond(0).withNano(0);
        Long auditFrom = mark.get(0);
        Long approvalFrom = mark.get(1);
        transactionTemplate.executeWithoutResult(s -> {
            entityManager.createQuery("update " + AuditLog.class.getSimpleName() + " a set a.createdAt = :t where a.id > :from")
                    .setParameter("t", at).setParameter("from", auditFrom).executeUpdate();
            entityManager.createQuery("update " + ApprovalRequest.class.getSimpleName() + " a set a.createdAt = :t where a.id > :from")
                    .setParameter("t", at).setParameter("from", approvalFrom).executeUpdate();
            entityManager.createQuery("update ApprovalRequest a set a.decidedAt = :t where a.decidedAt is not null and a.decidedAt > :t")
                    .setParameter("t", at.plusMinutes(1)).executeUpdate();
        });
        mark(mark);
    }

    private void setLogin(User user, LocalDateTime at) {
        entityManager.createQuery("update User u set u.lastLoginAt = :t where u.id = :id")
                .setParameter("t", at).setParameter("id", user.getId()).executeUpdate();
    }
}
