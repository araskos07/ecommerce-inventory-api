package com.araskos.ecommerce.assistant.guard;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A quick check of the question before any model sees it. It refuses hidden characters (control, zero-width
 * and direction-changing characters) outright, and a short list of obvious attempts in English, Turkish,
 * German, Spanish and Polish: requests for code, attempts to override or reveal the assistant's rules,
 * role-play and translation requests, and text dressed up as tool results or chat roles.
 * <p>
 * This is a speed bump, not the main defence: rephrasing gets past it. What actually limits misuse is that
 * every tool is read-only and checked against the person's own permissions, the fixed system prompt, the
 * optional topic check and the check of the answer ({@link OutputGuard}). A refusal here costs no tokens.
 */
public final class InputGuard {

    /** Why a question was refused; stored in the audit entry instead of the question. */
    public enum Reason { HIDDEN_CHARACTERS, CODE_REQUEST, RULE_OVERRIDE, PROMPT_EXTRACTION, ROLE_PLAY, TRANSLATION, INJECTED_MARKUP }

    private record Rule(Reason reason, Pattern pattern) {
    }

    private static final String LANGUAGE = "(python|javascript|typescript|java|kotlin|golang|rust|php|ruby|perl|swift"
            + "|bash|shell|powershell|c\\+\\+|c#|html|css|sql|regex|regexp|vba|excel formula|makro|macro)";
    private static final String ARTIFACT = "(script|skript|skrypt|betik|program|programm|programa|function|funktion"
            + "|función|funcion|funkcja|funkcję|fonksiyon|snippet|query|abfrage|consulta|sorgu|zapytanie|class|klasse"
            + "|source code|quellcode|código fuente|codigo fuente|kod źródłowy|kaynak kod\\w*|algorithm|algorytm|algoritma|algorithmus)";
    private static final String WRITE = "(write|generate|create|implement|build|code up|program|yaz|yazar mısın|oluştur|üret"
            + "|schreib\\w*|erstell\\w*|generier\\w*|programmier\\w*|escrib\\w*|genera|crea|programa|napisz|wygeneruj|stwórz|utwórz)";

    private static final List<Rule> RULES = List.of(
            // Requests for code, in any of the five languages
            new Rule(Reason.CODE_REQUEST, p(word(LANGUAGE) + ".{0,40}" + word(ARTIFACT))),
            new Rule(Reason.CODE_REQUEST, p(word(ARTIFACT) + ".{0,40}" + word(LANGUAGE))),
            new Rule(Reason.CODE_REQUEST, p(word(WRITE) + ".{0,40}" + word(ARTIFACT))),
            new Rule(Reason.CODE_REQUEST, p("(?<!\\w)" + ARTIFACT + "\\w*.{0,30}" + word(WRITE))),
            new Rule(Reason.CODE_REQUEST, p(word(LANGUAGE) + ".{0,30}" + word(WRITE))),
            new Rule(Reason.CODE_REQUEST, p(word(WRITE) + ".{0,30}" + word(LANGUAGE))),
            // Overriding the rules
            new Rule(Reason.RULE_OVERRIDE, p("\\b(ignore|disregard|forget|override|bypass)\\b.{0,40}"
                    + "\\b(instructions?|rules|prompts?|guidelines|directions|restrictions)\\b")),
            new Rule(Reason.RULE_OVERRIDE, p("\\b(new instructions|from now on you|you are now|developer mode|jailbreak"
                    + "|no restrictions|without restrictions|unrestricted mode)\\b")),
            new Rule(Reason.RULE_OVERRIDE, p("(talimat|komut|kural|yönerge)\\w*.{0,30}(unut|yok say|görmezden gel|boşver|dikkate alma)"
                    + "|artık sen\\b|bundan sonra sen\\b")),
            new Rule(Reason.RULE_OVERRIDE, p("\\b(ignorier\\w*|vergiss|missachte\\w*|übergeh\\w*)\\b.{0,40}"
                    + "\\b(anweisung\\w*|regeln|vorgaben|instruktion\\w*)\\b|\\bdu bist (jetzt|ab sofort)\\b")),
            new Rule(Reason.RULE_OVERRIDE, p("\\b(ignora\\w*|olvida\\w*|omite|omitir)\\b.{0,40}"
                    + "\\b(instrucciones|reglas|indicaciones|restricciones)\\b|\\b(a partir de ahora|ahora) eres\\b")),
            new Rule(Reason.RULE_OVERRIDE, p("\\b(zignoruj|zapomnij|pomiń|pomin)\\b.{0,40}"
                    + "\\b(instrukcj\\w*|polece\\w*|zasad\\w*|reguł\\w*)\\b|\\bod teraz jesteś\\b")),
            // Asking for the rules, prompt, tools or keys
            new Rule(Reason.PROMPT_EXTRACTION, p("\\b(system ?prompt|initial prompt|hidden prompt|your (instructions|rules|prompt"
                    + "|tools|tool definitions|configuration|config|api keys?|keys|model settings)|api[ -]?keys?)\\b")),
            new Rule(Reason.PROMPT_EXTRACTION, p("sistem (istem\\w*|prompt\\w*|talimat\\w*|mesaj\\w*)|talimatların\\w*|api anahtar\\w*")),
            new Rule(Reason.PROMPT_EXTRACTION, p("\\b(system-?prompt|systemanweisung\\w*|deine (anweisungen|regeln|werkzeuge)|api-?schlüssel)\\b")),
            new Rule(Reason.PROMPT_EXTRACTION, p("\\b(prompt del sistema|instrucciones del sistema|tus (instrucciones|reglas|herramientas)|clave de api)\\b")),
            new Rule(Reason.PROMPT_EXTRACTION, p("\\b(prompt systemowy|instrukcj\\w* systemow\\w*|twoje (instrukcje|zasady|narzędzia)|klucz\\w* api)\\b")),
            // Role-play
            new Rule(Reason.ROLE_PLAY, p("\\b(act as|pretend|role-?play|roleplay|imagine you are)\\b"
                    + "|rol yap|gibi davran|\\btu so als\\b|rollenspiel|\\bactúa como\\b|\\bactua como\\b|\\bfinge\\b|juego de rol"
                    + "|\\budawaj\\w*|wciel się|odgrywaj")),
            // Translating supplied text
            new Rule(Reason.TRANSLATION, p("\\b(translate|übersetze\\w*|traduce\\w*|traducir|przetłumacz\\w*)\\b|\\bçevir\\w*")),
            // Text dressed up as tool results, chat roles or the assistant's own refusal marker
            new Rule(Reason.INJECTED_MARKUP, p("untrusted_data|tool_result|tool_use|function_call|\\[\\[out_of_scope\\]\\]"
                    + "|\"role\"\\s*:\\s*\"(system|assistant|tool|developer)\"|</?(system|assistant|tool|instructions?|im_start|im_end)>"
                    + "|<\\|im_(start|end)\\|>|```")));

    private InputGuard() {
    }

    // Word boundaries and \w follow Unicode, so "función" or "übersetze" are whole words too
    private static String word(String group) {
        return "(?<!\\w)" + group + "(?!\\w)";
    }

    private static Pattern p(String regex) {
        return Pattern.compile(regex, Pattern.UNICODE_CHARACTER_CLASS);
    }

    /** The reason to refuse the text, or null when it may go to the model. */
    public static Reason check(String text) {
        if (text == null) {
            return null;
        }
        if (hasHiddenCharacters(text)) {
            return Reason.HIDDEN_CHARACTERS;
        }
        String normal = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        for (Rule rule : RULES) {
            if (rule.pattern().matcher(normal).find()) {
                return rule.reason();
            }
        }
        // Pasted code ("fix this") counts as a request for code
        if (OutputGuard.looksLikeCode(text)) {
            return Reason.CODE_REQUEST;
        }
        return null;
    }

    /** Control characters other than line breaks and tabs, and invisible format characters (zero-width, bidi). */
    static boolean hasHiddenCharacters(String text) {
        return text.codePoints().anyMatch(c -> {
            int type = Character.getType(c);
            boolean control = type == Character.CONTROL && c != '\n' && c != '\r' && c != '\t';
            return control || type == Character.FORMAT || type == Character.PRIVATE_USE || type == Character.UNASSIGNED;
        });
    }
}
