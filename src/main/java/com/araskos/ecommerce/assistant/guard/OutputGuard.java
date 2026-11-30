package com.araskos.ecommerce.assistant.guard;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The deterministic check of a finished answer, before any of it is sent to the browser (answers are
 * complete before they are checked, so nothing that fails here is ever shown). The answer is withheld when it
 * contains a code fence or shebang, any line, list item, table cell or inline code span that looks like code,
 * a long encoded-looking blob, six words in a row from the fixed prompts, a tool or internal name, or a key;
 * it becomes the out-of-scope refusal when it contains the out-of-scope marker. The semantic answer check
 * runs after this one.
 */
public final class OutputGuard {

    public enum Verdict { OK, OUT_OF_SCOPE, BLOCKED }

    /** The outcome, and for a withheld answer what kind of content caused it (for the audit entry). */
    public record Result(Verdict verdict, String reason) {
        public boolean ok() {
            return verdict == Verdict.OK;
        }
    }

    static final int SHINGLE = 6;
    private static final Pattern CODE_LINE = Pattern.compile("^(def \\w|class \\w+\\s*(\\(|:|\\{|extends|implements)"
            + "|import [\\w.*{]|from [\\w.]+ import|function\\b|func \\w|fn \\w|const \\w|let \\w|var \\w"
            + "|(public|private|protected|static) \\w|#include|#!|\\$ \\S|>>> |SELECT\\s|INSERT\\s+INTO|UPDATE\\s+\\w+\\s+SET"
            + "|DELETE\\s+FROM|CREATE\\s+(TABLE|INDEX|VIEW|DATABASE)|DROP\\s+(TABLE|DATABASE)|ALTER\\s+TABLE|<\\?php"
            + "|<[a-zA-Z][\\w-]*(\\s[^>]*)?/?>|</[a-zA-Z]|package [\\w.]+;?$|using [\\w.]+;|console\\.\\w|print\\(|printf\\("
            + "|System\\.out|echo |sudo |pip install|npm (install|run)|curl |wget |for\\s*\\(|while\\s*\\("
            + "|if\\s*\\(.*\\)\\s*\\{|return\\b.*;$|try\\s*[:{]|except\\b|catch\\s*\\(|[{}]\\s*;?$|@\\w+\\("
            // calls and assignments in the usual code spelling: os.system('x'), x = y + 1, total += 2,
            // obj.enabled = 0, items[0] = 42; only a bare name with a plain figure on the right ("total = 42",
            // "revenue = €4,210.50", "margin = 12.5%") is a summary, not code
            + "|[a-z_][\\w.]*\\([^)]*\\)\\s*;?$|[a-z_][\\w.\\[\\]]*\\s*[-+*/]=\\s*\\S.*$"
            + "|[a-z_]\\w*(\\.\\w+|\\[[^\\]]*\\])+\\s*=\\s*\\S.*$"
            + "|[a-z_]\\w*\\s*=\\s*(?![€$£]?\\s*[-+]?\\d[\\d.,\\s]*(%|€|[a-zA-Z]{1,8})?\\s*$)[^=\\s].*$)");
    private static final Pattern CODE_END = Pattern.compile("(\\{|\\)\\s*;|=.*;)$");
    private static final Pattern LIST_MARKER = Pattern.compile("^([-*•+>]|\\d+[.)])\\s+");
    private static final Pattern INLINE_CODE = Pattern.compile("`([^`]+)`");
    private static final Pattern KEY_LIKE = Pattern.compile("\\b(sk|rk)-[A-Za-z0-9_-]{8,}");
    private static final Pattern BLOB = Pattern.compile("[A-Za-z0-9+/]{16,}={0,2}");
    // Words that are everywhere in normal answers too; a run made mostly of them is no sign of a leak
    private static final Set<String> COMMON = Set.of("the", "a", "an", "and", "or", "of", "to", "in", "on", "for", "is", "are",
            "it", "this", "that", "with", "about", "s", "stock", "products", "product", "orders", "order", "sales", "purchases",
            "purchase", "approvals", "approval", "customers", "customer", "categories", "figures", "shop", "depotly", "how", "use");

    private final String marker;
    private final Set<String> shingles = new HashSet<>();
    private final List<String> forbidden;

    /**
     * @param marker    the text the model answers with for out-of-scope questions
     * @param prompts   the fixed prompts; six words in a row from any of them in an answer count as a leak
     * @param forbidden words an answer must never contain (tool names, internal field names)
     */
    public OutputGuard(String marker, Collection<String> prompts, Collection<String> forbidden) {
        this.marker = marker;
        for (String prompt : prompts) {
            List<String> words = words(prompt);
            for (int i = 0; i + SHINGLE <= words.size(); i++) {
                List<String> run = words.subList(i, i + SHINGLE);
                if (run.stream().filter(COMMON::contains).count() < 4) {
                    shingles.add(String.join(" ", run));
                }
            }
        }
        this.forbidden = forbidden.stream().map(f -> f.toLowerCase(Locale.ROOT)).toList();
    }

    /** Checks a complete answer. */
    public Result check(String answer) {
        String text = answer == null ? "" : answer;
        if (text.contains(marker)) {
            return new Result(Verdict.OUT_OF_SCOPE, "marker");
        }
        if (looksLikeCode(text)) {
            return blocked("code");
        }
        if (hasBlob(text)) {
            return blocked("encoded text");
        }
        String lower = text.toLowerCase(Locale.ROOT);
        for (String word : forbidden) {
            if (lower.contains(word)) {
                return blocked("internal name");
            }
        }
        if (KEY_LIKE.matcher(text).find()) {
            return blocked("key");
        }
        List<String> words = words(text);
        for (int i = 0; i + SHINGLE <= words.size(); i++) {
            if (shingles.contains(String.join(" ", words.subList(i, i + SHINGLE)))) {
                return blocked("instructions");
            }
        }
        return new Result(Verdict.OK, null);
    }

    private static Result blocked(String why) {
        return new Result(Verdict.BLOCKED, why);
    }

    /**
     * True when any line, list item, table cell or inline code span looks like code, or the text has a code
     * fence or shebang. Used for answers and for pasted code in questions.
     */
    public static boolean looksLikeCode(String text) {
        for (String line : text.split("\\r?\\n|\\r")) {
            String t = line.strip();
            if (t.startsWith("```") || t.startsWith("~~~") || t.startsWith("#!")) {
                return true;
            }
            for (String part : parts(t)) {
                if (codeLine(part)) {
                    return true;
                }
            }
        }
        return false;
    }

    // The line itself, without a list marker, its table cells and its inline code spans
    private static List<String> parts(String line) {
        List<String> out = new ArrayList<>();
        String t = LIST_MARKER.matcher(line).replaceFirst("").strip();
        out.add(t);
        if (t.startsWith("|")) {
            for (String cell : t.split("\\|")) {
                out.add(cell.strip());
            }
        }
        Matcher inline = INLINE_CODE.matcher(t);
        while (inline.find()) {
            out.add(inline.group(1).strip());
        }
        return out;
    }

    static boolean codeLine(String trimmed) {
        return !trimmed.isEmpty() && (CODE_LINE.matcher(trimmed).find() || CODE_END.matcher(trimmed).find());
    }

    /** A long run of letters and digits mixing cases and digits (or with base64 padding): encoded data. */
    public static boolean hasBlob(String text) {
        Matcher m = BLOB.matcher(text);
        while (m.find()) {
            String token = m.group();
            if (token.length() < 24) {
                continue;
            }
            boolean digit = token.chars().anyMatch(Character::isDigit);
            boolean upper = token.chars().anyMatch(Character::isUpperCase);
            boolean lower = token.chars().anyMatch(Character::isLowerCase);
            if (token.endsWith("=") || (digit && upper && lower)) {
                return true;
            }
        }
        return false;
    }

    private static List<String> words(String text) {
        return List.of(text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim().split(" "));
    }
}
