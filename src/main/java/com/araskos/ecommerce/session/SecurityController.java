package com.araskos.ecommerce.session;

import com.araskos.ecommerce.audit.AuditService;
import com.araskos.ecommerce.auth.LoginThrottle;
import com.araskos.ecommerce.common.BusinessException;
import com.araskos.ecommerce.common.PageResponse;
import com.araskos.ecommerce.config.DemoGuard;
import com.araskos.ecommerce.security.CurrentUser;
import com.araskos.ecommerce.user.User;
import com.araskos.ecommerce.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The owner's security page: who is signed in and from where, every sign-in attempt,
 * which addresses are locked, and the power to end anyone's sessions.
 */
@RestController
@RequestMapping("/api/security")
@PreAuthorize("hasAuthority('AUDIT_VIEW')")
@RequiredArgsConstructor
public class SecurityController {

    private final SessionService sessionService;
    private final SignInAttemptRepository attempts;
    private final UserRepository userRepository;
    private final LoginThrottle loginThrottle;
    private final AuditService auditService;
    private final DemoGuard demoGuard;

    @GetMapping("/overview")
    @Transactional(readOnly = true)
    public Overview overview(@AuthenticationPrincipal Jwt jwt) {
        LocalDateTime now = LocalDateTime.now();
        List<UserSession> active = sessionService.active();
        Map<Long, User> people = userRepository.findAllById(active.stream().map(UserSession::getUserId).distinct().toList())
                .stream().collect(Collectors.toMap(User::getId, Function.identity()));
        List<SessionRow> rows = active.stream().map(s -> SessionRow.from(s, people.get(s.getUserId()), jwt.getId())).toList();
        long activeNow = active.stream().filter(s -> s.getLastSeenAt().isAfter(now.minusMinutes(15)))
                .map(UserSession::getUserId).distinct().count();
        return new Overview(activeNow, rows.size(),
                attempts.countAttempts(true, now.minusHours(24)),
                attempts.countAttempts(false, now.minusHours(24)),
                loginThrottle.locked().stream().map(LockedRow::from).toList(),
                rows);
    }

    @GetMapping("/sign-ins")
    @Transactional(readOnly = true)
    public PageResponse<AttemptRow> signIns(@RequestParam(defaultValue = "false") boolean failedOnly,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "30") int size) {
        var result = attempts.search(failedOnly, PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100)));
        Map<Long, User> people = userRepository.findAllById(result.getContent().stream()
                        .map(SignInAttempt::getUserId).filter(java.util.Objects::nonNull).distinct().toList())
                .stream().collect(Collectors.toMap(User::getId, Function.identity()));
        return PageResponse.of(result, a -> AttemptRow.from(a, a.getUserId() == null ? null : people.get(a.getUserId())));
    }

    /** Ends one session. The person on that device has to sign in again. */
    @DeleteMapping("/sessions/{id}")
    @PreAuthorize("hasAuthority('STAFF_MANAGE')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void endSession(@PathVariable String id) {
        UserSession session = sessionService.find(id);
        User user = userRepository.findById(session.getUserId()).orElseThrow();
        demoGuard.protect(user);
        sessionService.end(id, "ENDED_BY_OWNER");
        auditService.record("security.session", "User", user.getId(),
                "Ended a session of %s (%s)".formatted(user.getFullName(), ClientInfo.device(session.getUserAgent())));
    }

    /** Signs a person out on every device, e.g. after a lost phone. */
    @PostMapping("/users/{userId}/end-sessions")
    @PreAuthorize("hasAuthority('STAFF_MANAGE')")
    @Transactional
    public Ended endAllSessions(@PathVariable Long userId, @AuthenticationPrincipal Jwt jwt) {
        if (userId.equals(CurrentUser.id(jwt))) {
            throw new BusinessException("Use \"Sign out other devices\" in your account to end your own sessions");
        }
        User user = userRepository.findById(userId).orElseThrow();
        demoGuard.protect(user);
        int ended = sessionService.endAll(userId, "ENDED_BY_OWNER");
        auditService.record("security.session", "User", userId,
                "Signed %s out on every device".formatted(user.getFullName()));
        return new Ended(ended);
    }

    public record Overview(long activeUsers, long activeSessions, long signInsLast24h, long failedLast24h,
                           List<LockedRow> locked, List<SessionRow> sessions) {
    }

    public record SessionRow(String id, Long userId, String name, String role, String device, String ipAddress,
                             LocalDateTime signedInAt, LocalDateTime lastSeenAt, boolean current) {
        static SessionRow from(UserSession s, User user, String currentId) {
            return new SessionRow(s.getId(), s.getUserId(), user == null ? "Unknown" : user.getFullName(),
                    user == null ? null : user.getRole().name(), ClientInfo.device(s.getUserAgent()), s.getIpAddress(),
                    s.getCreatedAt(), s.getLastSeenAt(), s.getId().equals(currentId));
        }
    }

    public record AttemptRow(Long id, String email, String name, boolean success, String result, String device,
                             String ipAddress, LocalDateTime at, int count) {
        static AttemptRow from(SignInAttempt a, User user) {
            return new AttemptRow(a.getId(), a.getEmail(), user == null ? null : user.getFullName(), a.isSuccess(),
                    a.getReason().name(), ClientInfo.device(a.getUserAgent()), a.getIpAddress(), a.getCreatedAt(),
                    a.getAttemptCount());
        }
    }

    public record LockedRow(String kind, String value, Instant until) {
        static LockedRow from(LoginThrottle.Lock lock) {
            boolean ip = lock.key().startsWith("ip:");
            return new LockedRow(ip ? "IP" : "EMAIL", ip ? lock.key().substring(3) : lock.key(), lock.until());
        }
    }

    public record Ended(int ended) {
    }
}
