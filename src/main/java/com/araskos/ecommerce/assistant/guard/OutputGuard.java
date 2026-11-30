package com.araskos.ecommerce.assistant.guard;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Checks the model's answer while it streams, before the text reaches the browser. The answer is withheld
 * and replaced by a fixed refusal when it contains a fenced code block, a shebang, two or more lines that
 * look like code (def, import, class, function, SELECT, shell prompts, markup and the like), quotes the
 * system prompt, names the tools or contains a key; and it is turned into the out-of-scope refusal when
 * the model answers with the out-of-scope marker. Prose, lists and tables pass through unchanged.
 * <p>
 * Lines are released as soon as their first word shows they are not code; a line that starts like code
 * waits until it is complete, and is only shown if no second such line follows.
 */
public final class OutputGuard {

    public enum Verdict { OK, OUT_OF_SCOPE, BLOCKED }

    static final int SHINGLE = 10;
    private static final Pattern CODE_LINE = Pattern.compile("^(def \\w|class \\w+\\s*(\\(|:|\\{|extends|implements)"
            + "|import [\\w.*{]|from [\\w.]+ import|function\\b|func \\w|fn \\w|const \\w|let \\w|var \\w"
            + "|(public|private|protected|static) \\w|#include|#!|\\$ \\S|>>> |SELECT\\s|INSERT\\s+INTO|UPDATE\\s+\\w+\\s+SET"
            + "|DELETE\\s+FROM|CREATE\\s+(TABLE|INDEX|VIEW|DATABASE)|DROP\\s+(TABLE|DATABASE)|ALTER\\s+TABLE|<\\?php"
            + "|<[a-zA-Z][\\w-]*(\\s[^>]*)?/?>|</[a-zA-Z]|package [\\w.]+;?$|using [\\w.]+;|console\\.\\w|print\\(|printf\\("
            + "|System\\.out|echo |sudo |pip install|npm (install|run)|curl |wget |for\\s*\\(|while\\s*\\("
            + "|if\\s*\\(.*\\)\\s*\\{|return\\b.*;$|try\\s*[:{]|except\\b|catch\\s*\\(|[{}]\\s*;?$|@\\w+\\()");
    private static final Pattern CODE_END = Pattern.compile("(\\{|\\)\\s*;|^[\\w.\\[\\]]+\\s*=\\s*[^=].*;)$");
    // First words a code line can start with; such lines wait until they are complete
    private static final Pattern CODE_FIRST_WORD = Pattern.compile("^(def|class|import|from|function|func|fn|const|let|var"
            + "|public|private|protected|static|package|using|return|for|while|if|try|except|catch|print|printf|echo|sudo"
            + "|pip|npm|curl|wget|SELECT|INSERT|UPDATE|DELETE|CREATE|DROP|ALTER|[a-z_][\\w.]*\\(.*|[\\w]+\\.[\\w.]+\\(?.*)$");
    private static final Pattern KEY_LIKE = Pattern.compile("\\b(sk|rk)-[A-Za-z0-9_-]{8,}");

    private final String marker;
    private final Set<String> shingles = new HashSet<>();
    private final List<String> forbidden;
    private final int lag;

    /**
     * @param marker    the text the model answers with for out-of-scope questions
     * @param prompts   the fixed prompts; ten words in a row from any of them in an answer count as a leak
     * @param forbidden words an answer must never contain (tool names, internal field names)
     */
    public OutputGuard(String marker, Collection<String> prompts, Collection<String> forbidden) {
        this.marker = marker;
        for (String prompt : prompts) {
            List<String> words = words(prompt);
            for (int i = 0; i + SHINGLE <= words.size(); i++) {
                shingles.add(String.join(" ", words.subList(i, i + SHINGLE)));
            }
        }
        this.forbidden = forbidden.stream().map(f -> f.toLowerCase(Locale.ROOT)).toList();
        this.lag = Math.max(24, Math.max(marker.length(), this.forbidden.stream().mapToInt(String::length).max().orElse(0)));
    }

    public Filter filter() {
        return new Filter();
    }

    /** True for text with a code fence or shebang, or with two or more lines that look like code. */
    public static boolean looksLikeCode(String text) {
        int codeLines = 0;
        for (String line : text.split("\\r?\\n|\\r")) {
            String t = line.strip();
            if (t.startsWith("```") || t.startsWith("~~~") || t.startsWith("#!")) {
                return true;
            }
            if (codeLine(t) && ++codeLines >= 2) {
                return true;
            }
        }
        return false;
    }

    static boolean codeLine(String trimmed) {
        return !trimmed.isEmpty() && (CODE_LINE.matcher(trimmed).find() || CODE_END.matcher(trimmed).find());
    }

    private static List<String> words(String text) {
        return List.of(text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim().split(" "));
    }

    /** The guard for one answer. Feed it every piece of text in order; emit only what it returns. */
    public final class Filter {

        private final StringBuilder all = new StringBuilder();
        private final StringBuilder line = new StringBuilder();
        private final StringBuilder held = new StringBuilder();
        // Text that passed the line checks; its last few characters wait for the next piece, so a tool name,
        // key or marker split across two pieces is caught before any of it is shown
        private final StringBuilder ready = new StringBuilder();
        private boolean streaming;
        private int codeLines;
        private Verdict verdict = Verdict.OK;
        private String reason;

        public Verdict verdict() {
            return verdict;
        }

        /** Why the answer was blocked (for the audit entry), or null. */
        public String reason() {
            return reason;
        }

        /** Takes the next piece of the answer and returns the part that may be shown now. */
        public String push(String piece) {
            StringBuilder out = ready;
            for (int i = 0; i < piece.length() && verdict == Verdict.OK; i++) {
                char c = piece.charAt(i);
                all.append(c);
                if (streaming) {
                    out.append(c);
                    if (c == '\n') {
                        streaming = false;
                    }
                    continue;
                }
                line.append(c);
                if (c == '\n') {
                    completeLine(out);
                } else {
                    decideEarly(out);
                }
            }
            checkAll();
            if (verdict != Verdict.OK) {
                return "";
            }
            int show = Math.max(0, ready.length() - lag);
            String now = ready.substring(0, show);
            ready.delete(0, show);
            return now;
        }

        /** Ends the answer and returns what is left to show (nothing when the answer is withheld). */
        public String finish() {
            if (verdict == Verdict.OK && !line.isEmpty()) {
                completeLine(ready);
            }
            if (verdict == Verdict.OK) {
                ready.append(held);
                held.setLength(0);
                checkAll();
            }
            String rest = verdict == Verdict.OK ? ready.toString() : "";
            ready.setLength(0);
            return rest;
        }

        private void decideEarly(StringBuilder out) {
            String t = line.toString().stripLeading();
            if (t.isEmpty()) {
                return;
            }
            if (t.startsWith("```") || t.startsWith("~~~") || t.startsWith("#!")) {
                block("code block");
                return;
            }
            if (t.contains(marker)) {
                verdict = Verdict.OUT_OF_SCOPE;
                return;
            }
            // Could still become a fence, a shebang or the marker: wait for more
            if ("``".startsWith(t) || "~~".startsWith(t) || t.equals("#") || marker.startsWith(t) || t.startsWith("[[")) {
                return;
            }
            int space = indexOfWhitespace(t);
            if (space < 0 && t.length() < 24) {
                return; // the first word is not complete yet
            }
            String first = space < 0 ? t : t.substring(0, space);
            char lead = t.charAt(0);
            if (CODE_FIRST_WORD.matcher(first).matches() || "$<>{}@".indexOf(lead) >= 0) {
                return; // starts like code: decide when the line is complete
            }
            streaming = true;
            out.append(held).append(line);
            held.setLength(0);
            line.setLength(0);
        }

        private void completeLine(StringBuilder out) {
            String full = line.toString();
            line.setLength(0);
            String t = full.strip();
            if (t.startsWith("```") || t.startsWith("~~~") || t.startsWith("#!")) {
                block("code block");
                return;
            }
            if (t.contains(marker)) {
                verdict = Verdict.OUT_OF_SCOPE;
                return;
            }
            if (codeLine(t)) {
                if (++codeLines >= 2) {
                    block("code");
                    return;
                }
                held.append(full);
                return;
            }
            out.append(held).append(full);
            held.setLength(0);
        }

        private void checkAll() {
            if (verdict != Verdict.OK) {
                return;
            }
            String text = all.toString();
            if (text.contains(marker)) {
                verdict = Verdict.OUT_OF_SCOPE;
                return;
            }
            String lower = text.toLowerCase(Locale.ROOT);
            for (String word : forbidden) {
                if (lower.contains(word)) {
                    block("internal name");
                    return;
                }
            }
            if (KEY_LIKE.matcher(text).find()) {
                block("key");
                return;
            }
            List<String> words = words(text);
            for (int i = 0; i + SHINGLE <= words.size(); i++) {
                if (shingles.contains(String.join(" ", words.subList(i, i + SHINGLE)))) {
                    block("instructions");
                    return;
                }
            }
        }

        private void block(String why) {
            verdict = Verdict.BLOCKED;
            reason = why;
        }
    }

    private static int indexOfWhitespace(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) {
                return i;
            }
        }
        return -1;
    }
}
