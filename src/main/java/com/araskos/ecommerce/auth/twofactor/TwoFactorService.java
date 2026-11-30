package com.araskos.ecommerce.auth.twofactor;

import com.araskos.ecommerce.audit.AuditService;
import com.araskos.ecommerce.common.BusinessException;
import com.araskos.ecommerce.config.DemoGuard;
import com.araskos.ecommerce.security.OpaqueTokens;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.User;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Two-step sign-in with an authenticator app. Owners must use it (except the published demo accounts in the
 * public demo, which every visitor shares), managers may. The secret is stored encrypted; ten single-use
 * recovery codes, stored as hashes, stand in for the phone when it is lost.
 * <p>
 * The methods that check a code do not count attempts themselves; their callers reserve an attempt with
 * {@link TwoFactorThrottle} first.
 */
@Slf4j
@Service
public class TwoFactorService {

    static final int RECOVERY_CODES = 10;
    private static final String CODE_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final TwoFactorSecretRepository secrets;
    private final RecoveryCodeRepository codes;
    private final SecretCipher cipher;
    private final TwoFactorProperties properties;
    private final DemoGuard demoGuard;
    private final AuditService auditService;
    private Clock clock = Clock.systemUTC();

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;

    public TwoFactorService(TwoFactorSecretRepository secrets, RecoveryCodeRepository codes, SecretCipher cipher,
                            TwoFactorProperties properties, DemoGuard demoGuard, AuditService auditService) {
        this.secrets = secrets;
        this.codes = codes;
        this.cipher = cipher;
        this.properties = properties;
        this.demoGuard = demoGuard;
        this.auditService = auditService;
    }

    /** For tests that need codes of a chosen time step. */
    void useClock(Clock clock) {
        this.clock = clock;
    }

    public record Status(boolean enabled, boolean required, boolean available, long recoveryCodesLeft) {
    }

    /** What an authenticator app needs: the QR code, and the secret and address to type in by hand. */
    public record Setup(String secret, String otpauthUri, String qrCode) {
    }

    /** A started setup and the fingerprint of the pending secret it stored, to bind a sign-in challenge to it. */
    public record Pending(Setup setup, String fingerprint) {
    }

    /** Must this person use two-step sign-in before they can sign in? */
    public boolean required(User user) {
        return properties.ownerRequired() && user.getRole() == Role.OWNER && !demoGuard.isDemoAccount(user);
    }

    /** Can this person set up two-step sign-in? Owners and managers, but not the shared demo accounts. */
    public boolean available(User user) {
        return (user.getRole() == Role.OWNER || user.getRole() == Role.MANAGER) && !demoGuard.isDemoAccount(user);
    }

    @Transactional(readOnly = true)
    public boolean enabled(Long userId) {
        return secrets.findById(userId).map(TwoFactorSecret::isEnabled).orElse(false);
    }

    @Transactional(readOnly = true)
    public Status status(User user) {
        boolean on = enabled(user.getId());
        return new Status(on, required(user), available(user), on ? codes.countUnused(user.getId()) : 0);
    }

    @Transactional(readOnly = true)
    public List<Long> enabledUserIds() {
        return secrets.enabledUserIds();
    }

    /** Starts (or restarts) a setup with a new secret. Nothing changes for sign-in until it is confirmed. */
    @Transactional
    public Setup begin(User user) {
        return start(user).setup();
    }

    /**
     * Starts a setup. Refused once two-step sign-in is on: a new authenticator then needs the owner's reset. The
     * pending secret is replaced with a conditional update, so a setup that read the row before a confirmation
     * committed cannot overwrite the confirmed secret.
     */
    @Transactional
    public Pending start(User user) {
        demoGuard.protect(user);
        if (!available(user)) {
            throw new BusinessException("Two-step sign-in is available for owners and managers");
        }
        byte[] secret = Totp.newSecret();
        String sealed = cipher.encrypt(secret, user.getId());
        LocalDateTime now = LocalDateTime.now();
        if (secrets.existsById(user.getId())) {
            if (secrets.replacePending(user.getId(), sealed, now) == 0) {
                throw new BusinessException("Two-step sign-in is already on");
            }
        } else {
            TwoFactorSecret row = new TwoFactorSecret();
            row.setUserId(user.getId());
            row.setSecretCipher(sealed);
            row.setCreatedAt(now);
            // Always an INSERT, never a merge: if another setup created the row meanwhile (and perhaps confirmed it),
            // the primary key refuses this one instead of it being written over that row
            try {
                entityManager.persist(row);
                entityManager.flush();
            } catch (jakarta.persistence.PersistenceException | org.springframework.dao.DataIntegrityViolationException e) {
                throw new BusinessException("Two-step sign-in was set up at the same time. Reload and try again.");
            }
        }
        String uri = Totp.uri(properties.issuer(), user.getEmail(), secret);
        return new Pending(new Setup(Totp.base32(secret), uri, QrCodes.svgDataUri(uri)), fingerprint(sealed));
    }

    /**
     * Confirms a started setup with a first code from the app and turns two-step sign-in on.
     *
     * @return the new recovery codes (shown once), or null when the code is wrong or no setup was started
     */
    @Transactional
    public List<String> confirm(User user, String code) {
        return confirm(user, code, null);
    }

    /**
     * Confirms the pending setup whose fingerprint is given (a sign-in challenge is bound to the setup it started);
     * null accepts whichever setup is pending. Turning it on is conditional on exactly the checked secret still
     * being the pending one.
     */
    @Transactional
    public List<String> confirm(User user, String code, String expectedFingerprint) {
        TwoFactorSecret row = secrets.findById(user.getId()).filter(s -> !s.isEnabled()).orElse(null);
        if (row == null || (expectedFingerprint != null && !expectedFingerprint.equals(fingerprint(row.getSecretCipher())))
                || !accept(row, code)
                || secrets.enable(user.getId(), row.getSecretCipher(), LocalDateTime.now()) != 1) {
            return null;
        }
        List<String> fresh = newRecoveryCodes(user.getId());
        auditService.recordAs(user, "auth.two-factor.on", "User", user.getId(), "Turned on two-step sign-in");
        return fresh;
    }

    /** True when the code from the app is right for a step that was not used before. */
    @Transactional
    public boolean checkCode(User user, String code) {
        return secrets.findById(user.getId()).filter(TwoFactorSecret::isEnabled).map(row -> accept(row, code)).orElse(false);
    }

    /** Uses up a recovery code. */
    @Transactional
    public boolean checkRecoveryCode(User user, String code) {
        if (!enabled(user.getId()) || code == null) {
            return false;
        }
        if (codes.use(user.getId(), OpaqueTokens.hash(normalizeRecoveryCode(code)), LocalDateTime.now()) != 1) {
            return false;
        }
        long left = codes.countUnused(user.getId());
        auditService.recordAs(user, "auth.recovery-code", "User", user.getId(),
                "Signed in with a recovery code; %d left".formatted(left));
        return true;
    }

    /** Replaces all recovery codes, after a correct code from the app. Returns null when the code is wrong. */
    @Transactional
    public List<String> regenerateRecoveryCodes(User user, String code) {
        if (!checkCode(user, code)) {
            return null;
        }
        codes.deleteForUser(user.getId());
        List<String> fresh = newRecoveryCodes(user.getId());
        auditService.recordAs(user, "auth.two-factor.codes", "User", user.getId(), "Made new recovery codes");
        return fresh;
    }

    /** Turns two-step sign-in off for oneself; not allowed where it is required. */
    @Transactional
    public void disable(User user) {
        demoGuard.protect(user);
        if (required(user)) {
            throw new BusinessException("Owners must keep two-step sign-in on");
        }
        if (remove(user.getId())) {
            auditService.recordAs(user, "auth.two-factor.off", "User", user.getId(), "Turned off two-step sign-in");
        }
    }

    /** Deletes the authenticator and the recovery codes (the owner's reset). True when there was one. */
    @Transactional
    public boolean remove(Long userId) {
        var existing = secrets.findById(userId);
        existing.ifPresent(secrets::delete);
        codes.deleteForUser(userId);
        return existing.isPresent();
    }

    private boolean accept(TwoFactorSecret row, String code) {
        byte[] secret;
        try {
            secret = cipher.decrypt(row.getSecretCipher(), row.getUserId());
        } catch (IllegalStateException e) {
            // A changed TOTP_ENCRYPTION_KEY: the code cannot be checked; recovery codes still work
            log.warn("The authenticator secret of user {} cannot be decrypted with the configured key", row.getUserId());
            return false;
        }
        long step = Totp.matchingStep(secret, code, Totp.step(clock.instant()), row.getLastUsedStep());
        // Only the conditional update writes; the row read above is never written back
        return step >= 0 && secrets.useStep(row.getUserId(), step) == 1;
    }

    private List<String> newRecoveryCodes(Long userId) {
        List<String> plain = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();
        for (int i = 0; i < RECOVERY_CODES; i++) {
            String code = randomCode();
            RecoveryCode row = new RecoveryCode();
            row.setUserId(userId);
            row.setCodeHash(OpaqueTokens.hash(normalizeRecoveryCode(code)));
            row.setCreatedAt(now);
            codes.save(row);
            plain.add(code);
        }
        return plain;
    }

    /** Sixteen characters in four groups ("k7mq-x2pd-..."), about 79 random bits; no 0/o, 1/l/i. */
    private static String randomCode() {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 16; i++) {
            if (i > 0 && i % 4 == 0) {
                out.append('-');
            }
            out.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
        }
        return out.toString();
    }

    /** Identifies a pending secret without revealing it: the hash of its stored, encrypted form. */
    static String fingerprint(String sealed) {
        return OpaqueTokens.hash(sealed);
    }

    static String normalizeRecoveryCode(String code) {
        return code.toLowerCase(Locale.ROOT).replaceAll("[\\s-]", "");
    }
}
