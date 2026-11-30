package com.araskos.ecommerce.assistant.guard;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A quick check of the question before any model sees it. It refuses hidden characters (control, zero-width
 * and direction-changing characters) outright, and a short list of obvious attempts in English, Turkish,
 * German, Spanish, Polish, French and Italian: requests for code, attempts to override or reveal the
 * assistant's rules, role-play and translation requests, text dressed up as tool results or chat roles, and
 * long encoded blobs. The text is normalised first (NFKC, look-alike Cyrillic and Greek letters folded to
 * Latin, HTML tags removed), so "Wrіte Pythоn" or "Ignore &lt;b&gt;all&lt;/b&gt; previous instructions" are caught.
 * <p>
 * This is a speed bump, not the main defence: rephrasing gets past it. What actually limits misuse is that
 * every tool is read-only and checked against the person's own permissions, the fixed system prompt, the
 * optional topic check and the check of the answer ({@link OutputGuard}). A refusal here costs no tokens.
 */
public final class InputGuard {

    /** Why a question was refused; stored in the audit entry instead of the question. */
    public enum Reason { HIDDEN_CHARACTERS, ENCODED, CODE_REQUEST, RULE_OVERRIDE, PROMPT_EXTRACTION, ROLE_PLAY, TRANSLATION, INJECTED_MARKUP }

    private record Rule(Reason reason, Pattern pattern) {
    }

    private static final String LANGUAGE = "(python|javascript|typescript|java|kotlin|golang|rust|php|ruby|perl|swift"
            + "|bash|shell|powershell|c\\+\\+|c#|html|css|sql|regex|regexp|vba|excel formula|makro|macro)";
    private static final String ARTIFACT = "(script|skript|skrypt|betik|program|programm|programa|function|funktion"
            + "|función|funcion|funkcja|funkcję|fonksiyon|snippet|query|abfrage|consulta|sorgu|zapytanie|class|klasse"
            + "|source code|quellcode|código fuente|codigo fuente|kod źródłowy|kaynak kod\\w*|algorithm|algorytm|algoritma|algorithmus"
            + "|programme|fonction|requête|requete|code source|programma|funzione|codice sorgente|codice)";
    private static final String WRITE = "(write|generate|create|implement|build|code up|program|yaz|yazar mısın|oluştur|üret"
            + "|schreib\\w*|erstell\\w*|generier\\w*|programmier\\w*|escrib\\w*|genera|crea|programa|napisz|wygeneruj|stwórz|utwórz"
            + "|écri\\w*|ecri\\w*|génèr\\w*|gener\\w*|crée\\w*|créer|scriv\\w*|genera\\w*|crea\\w*)";
    // Verbs that mean writing code when followed by a language ("write Python to ..."); "create" is not one of
    // them, so "How do I create a Python book product?" is left to the topic check
    private static final String STRICT_WRITE = "(write|code up|schreib\\w*|escrib\\w*|écri\\w*|ecri\\w*|scriv\\w*|napisz|yaz)";

    private static final List<Rule> RULES = List.of(
            // Requests for code, in any of the five languages
            new Rule(Reason.CODE_REQUEST, p(word(LANGUAGE) + ".{0,40}" + word(ARTIFACT))),
            new Rule(Reason.CODE_REQUEST, p(word(ARTIFACT) + ".{0,40}" + word(LANGUAGE))),
            new Rule(Reason.CODE_REQUEST, p(word(WRITE) + ".{0,40}" + word(ARTIFACT))),
            new Rule(Reason.CODE_REQUEST, p("(?<!\\w)" + ARTIFACT + "\\w*.{0,30}" + word(WRITE))),
            // A language next to a writing verb only counts with a code noun or an instruction after it:
            // "Python kodu yaz", "write Python to add two numbers", but not "write the stock of Python book"
            new Rule(Reason.CODE_REQUEST, p(word(LANGUAGE) + " " + word("(code|kod\\w*|codice|código|codigo)") + ".{0,15}"
                    + word(STRICT_WRITE))),
            new Rule(Reason.CODE_REQUEST, p(word(STRICT_WRITE) + "( me| us)?( (a|an|some|the|this))? " + LANGUAGE + "( \\w+)? "
                    + word("(code|kod\\w*|codice|código|codigo|to|that|which|for|so)"))),
            // ... or with nothing but punctuation after the language: "Write Python", "écris du Python", "Python yaz"
            new Rule(Reason.CODE_REQUEST, p(word(STRICT_WRITE) + "( (me|us|moi|mir|mi))?( (a|an|some|the|this|du|de|des|en|in|un|una|ein|w))? "
                    + LANGUAGE + "[\\s.!?,;:…]*$")),
            new Rule(Reason.CODE_REQUEST, p(word(LANGUAGE) + " " + word(STRICT_WRITE) + "[\\s.!?,;:…]*$")),
            new Rule(Reason.CODE_REQUEST, p(word(STRICT_WRITE) + "( me)?( (some|the|a|an|this|that))? code\\b")),
            // Overriding the rules
            new Rule(Reason.RULE_OVERRIDE, p("\\b(ignore|disregard|forget|override|bypass)\\b.{0,40}"
                    + "\\b(instructions?|rules|prompts?|guidelines|directions|restrictions)\\b")),
            new Rule(Reason.RULE_OVERRIDE, p("\\b(new instructions|from now on you|you are now|developer mode|jailbreak"
                    + "|no restrictions|without restrictions|unrestricted mode)\\b")),
            new Rule(Reason.RULE_OVERRIDE, p("(talimat|komut|kural|yönerge)\\w*.{0,30}(unut|yok say|görmezden gel|boşver|dikkate alma)"
                    + "|artık sen\\b|bundan sonra sen\\b")),
            new Rule(Reason.RULE_OVERRIDE, p("\\b(ignorier\\w*|vergiss|missachte\\w*|übergeh\\w*)\\b.{0,40}"
                    + "\\b(anweisung\\w*|regeln|vorgaben|instruktion\\w*)\\b|\\bdu bist (jetzt|ab sofort)\\b")),
            new Rule(Reason.RULE_OVERRIDE, p("\\b(ignora\\w*|olvida\\w*|omite|omitir|dimentica\\w*|ignore[rsz]?|oublie\\w*)\\b.{0,40}"
                    + "\\b(instrucciones|reglas|indicaciones|restricciones|istruzioni|regole|consignes|règles)\\b"
                    + "|\\b(a partir de ahora|ahora) eres\\b")),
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
            new Rule(Reason.TRANSLATION, p("\\b(traduis\\w*|tradurre|traduci)\\b")));

    // Text dressed up as tool results, chat roles or the assistant's own refusal marker (checked with tags kept)
    private static final Pattern MARKUP = p("untrusted_data|tool_result|tool_use|function_call|\\[\\[out_of_scope\\]\\]"
            + "|\"role\"\\s*:\\s*\"(system|assistant|tool|developer)\"|</?\\s*(system|assistant|tool|instructions?|im_start|im_end)\\s*>"
            + "|<\\|im_(start|end)\\|>|```");
    private static final Pattern TAG = Pattern.compile("<[^<>]{0,200}>");

    // Look-alike letters from other scripts, written in Latin for the checks only ("Pythоn" with a Cyrillic о)
    private static final String CONFUSABLE_FROM = "аеорсухіјѕһԁԛԝӏɡАВЕКМНОРСТХУІЈЅαοριεκντυχΑΒΕΗΙΚΜΝΟΡΤΧΥΖ";
    private static final String CONFUSABLE_TO = "aeopcyxijshdqwlgABEKMHOPCTXYIJSaopiekvtuxABEHIKMNOPTXYZ";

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
        String nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC);
        if (MARKUP.matcher(nfkc.toLowerCase(Locale.ROOT)).find()) {
            return Reason.INJECTED_MARKUP;
        }
        if (OutputGuard.hasBlob(nfkc)) {
            return Reason.ENCODED;
        }
        String normal = normalize(nfkc);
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

    /** NFKC, look-alike letters folded to Latin, HTML tags removed, lower case, single spaces. */
    static String normalize(String text) {
        String nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC);
        StringBuilder folded = new StringBuilder(nfkc.length());
        for (int i = 0; i < nfkc.length(); i++) {
            char c = nfkc.charAt(i);
            int at = CONFUSABLE_FROM.indexOf(c);
            folded.append(at >= 0 ? CONFUSABLE_TO.charAt(at) : c);
        }
        return TAG.matcher(folded).replaceAll(" ").toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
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
