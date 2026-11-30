package com.araskos.ecommerce.approval;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * The rolling window over which one person's actions are added up before they are compared with the
 * approval limits (ADR 0009), and the lock that makes that check safe when the same person sends two
 * actions at once.
 */
@Component
public class ApprovalWindow {

    public static final Duration LENGTH = Duration.ofHours(24);

    private final JdbcTemplate jdbc;
    private final String table;
    private final Clock clock;

    @Autowired
    public ApprovalWindow(JdbcTemplate jdbc, @Value("${spring.jpa.properties.hibernate.default_schema:}") String schema) {
        this(jdbc, schema, Clock.systemDefaultZone());
    }

    ApprovalWindow(JdbcTemplate jdbc, String schema, Clock clock) {
        this.jdbc = jdbc;
        this.table = schema == null || schema.isBlank() ? "approval_window_locks" : schema.trim() + ".approval_window_locks";
        this.clock = clock;
    }

    /**
     * The oldest moment that still counts, as a timestamp in the server's zone (the zone creation times are
     * written in). The 24 hours are taken on the instant time line. Because stored times carry no offset, the
     * wall clock goes back after an autumn change: a row written in the repeated hour can show an earlier time
     * than the cutoff although it is younger. The cutoff is therefore the earliest wall time of any moment
     * between it and now, so the window is never shorter than 24 hours; around an autumn change it can be up
     * to an hour longer.
     */
    public LocalDateTime start() {
        Instant now = clock.instant();
        Instant cutoff = now.minus(LENGTH);
        ZoneRules rules = clock.getZone().getRules();
        LocalDateTime earliest = LocalDateTime.ofInstant(cutoff, clock.getZone());
        for (ZoneOffsetTransition t = rules.nextTransition(cutoff); t != null && !t.getInstant().isAfter(now);
             t = rules.nextTransition(t.getInstant())) {
            if (t.isOverlap() && t.getDateTimeAfter().isBefore(earliest)) {
                earliest = t.getDateTimeAfter();
            }
        }
        return earliest;
    }

    /**
     * Locks the row of one person and product, or person and supplier, until the caller's transaction ends.
     * A second action with the same key waits here and then sees the first one's movement, purchase or
     * request. Taken before any stock row is read, always one key per action, so it cannot deadlock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(String scope, Long userId, Object subject) {
        String key = scope + ":" + userId + ":" + subject;
        jdbc.update("insert into " + table + " (lock_key) values (?) on conflict do nothing", key);
        List<String> locked = jdbc.queryForList("select lock_key from " + table + " where lock_key = ? for update", String.class, key);
        if (locked.isEmpty()) {
            throw new ConcurrencyFailureException("Approval window lock " + key + " is missing");
        }
    }

    // Latin look-alikes from Cyrillic and Greek, both cases, so "Асmе" (Cyrillic) is the same supplier as "Acme"
    private static final String LOOKALIKE_FROM = "аеорсухіјѕһԁԛԝӏɡıАВЕКМНОРСТХУІЈЅαοριεκντυχΑΒΕΗΙΚΜΝΟΡΤΧΥΖ";
    private static final String LOOKALIKE_TO = "aeopcyxijshdqwlgiABEKMHOPCTXYIJSaopiekvtuxABEHIKMNOPTXYZ";

    /**
     * A supplier name as it is grouped, the same in every server language: compatibility forms unified (NFKC,
     * so full-width "Ａcme" is "Acme"), look-alike letters replaced by their Latin twins, case folded (upper,
     * then lower case, so "Straße" is "STRASSE") with the Greek final sigma folded to σ, and everything but letters and digits removed (spaces, punctuation and
     * combining marks), so "Acme Ltd", "ACME  ltd." and "ΟΣ"/"οσ" each group together. Stored as the
     * SHA-256 of that text in hex: always 64 characters, however much NFKC expands a valid name.
     */
    public static String supplierKey(String supplierName) {
        String grouped = groupedName(supplierName);
        // A name of only punctuation still gets a key of its own, normalised and folded the same way
        String text = grouped.isEmpty()
                ? fold(Normalizer.normalize(supplierName, Normalizer.Form.NFKC)).replaceAll("(?U)\\s+", "")
                : grouped;
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is part of every Java runtime", e);
        }
    }

    static String groupedName(String supplierName) {
        String compatible = Normalizer.normalize(supplierName, Normalizer.Form.NFKC);
        String lower = fold(lookalikes(compatible));
        StringBuilder key = new StringBuilder(lower.length());
        lookalikes(lower).codePoints()
                .map(c -> c == 'ς' ? 'σ' : c)
                .filter(Character::isLetterOrDigit)
                .forEach(key::appendCodePoint);
        return key.toString();
    }

    // Full case folding: upper case first, so "ß" and "SS" (and other one-to-many letters) end up the same
    private static String fold(String text) {
        return text.toUpperCase(Locale.ROOT).toLowerCase(Locale.ROOT);
    }

    private static String lookalikes(String text) {
        StringBuilder out = new StringBuilder(text.length());
        text.codePoints().forEach(c -> {
            int at = c < Character.MIN_SUPPLEMENTARY_CODE_POINT ? LOOKALIKE_FROM.indexOf(c) : -1;
            out.appendCodePoint(at >= 0 ? LOOKALIKE_TO.charAt(at) : c);
        });
        return out.toString();
    }
}
