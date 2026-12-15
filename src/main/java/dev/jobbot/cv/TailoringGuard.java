package dev.jobbot.cv;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Guard against model inventions in a tailored CV.
 *
 * <p>Always forbidden (unless the master resume already has it): numbers that are not in the master, seniority and
 * exaggeration words (the "!" entries of tech-lexicon.txt) and skills the posting asks for that the model chose to leave as
 * missing.
 *
 * <p>Forbidden unless the model declared it as an <em>added skill</em> that the posting names: technologies, methods and
 * soft-skill words from tech-lexicon.txt, and any other word copied from the vacancy. The candidate reviews every CV and the
 * additions are listed in the Telegram message, so a small, flagged addition is allowed, a silent one is not.
 */
@Component
public class TailoringGuard {

    private static final Pattern NUMBER = Pattern.compile("\\d+");
    private static final Pattern WORD = Pattern.compile("[a-z][a-z\\-]{4,}");
    private static final int STEM = 6;
    /** Generic words that appear in almost any vacancy and are harmless. */
    private static final Set<String> GENERIC = Set.of("applic", "develo", "softwa", "engine", "soluti",
            "projec", "busine", "system", "servic", "securi", "backen", "design", "implem", "experi");

    /** A lexicon entry: the plain term (without the "*"), its pattern and whether it is a hard (never allowed) entry. */
    private record Entry(String term, Pattern pattern, boolean hard) {}

    private final String masterText;
    private final Set<String> masterStems;
    private final List<Entry> lexicon;

    public TailoringGuard(MasterResume master) throws IOException {
        this.masterText = (master.asProfileText() + " " + master.education() + " " + master.title()).toLowerCase();
        this.masterStems = stems(masterText);
        try (InputStream in = TailoringGuard.class.getResourceAsStream("/tech-lexicon.txt")) {
            this.lexicon = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .map(String::strip)
                    .filter(l -> !l.isEmpty() && !l.startsWith("#"))
                    .map(TailoringGuard::entry)
                    .toList();
        }
    }

    /** Strict check: nothing new is allowed (used for experience bullets, which describe work at named employers). */
    public List<String> violations(String text, Collection<String> alsoForbidden, String jobTitle, String jobText) {
        return violations(text, alsoForbidden, jobTitle, jobText, List.of());
    }

    /**
     * @param alsoForbidden    skills the posting asks for that the model left as missing
     * @param jobTitle         vacancy title (its words are allowed)
     * @param jobText          full vacancy text (words from it that are not in the master are forbidden)
     * @param allowedAdditions skills the model declared as added and the posting names (they may appear in the text)
     * @return list of violations; empty if the text is safe
     */
    public List<String> violations(String text, Collection<String> alsoForbidden, String jobTitle, String jobText,
                                   Collection<String> allowedAdditions) {
        List<String> bad = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return List.of("empty");
        }
        List<String> additions = allowedAdditions == null ? List.of()
                : allowedAdditions.stream().filter(a -> a != null).map(a -> a.strip().toLowerCase()).toList();
        String low = text.toLowerCase();
        Matcher m = NUMBER.matcher(low);
        while (m.find()) {
            if (!contains(masterText, m.group())) {
                bad.add("number " + m.group());
            }
        }
        for (Entry e : lexicon) {
            Matcher t = e.pattern().matcher(low);
            if (t.find() && !e.pattern().matcher(masterText).find()
                    && (e.hard() || !coveredByAddition(e, additions))) {
                bad.add(t.group().strip());
            }
        }
        if (alsoForbidden != null) {
            for (String term : alsoForbidden) {
                String t = term == null ? "" : term.strip().toLowerCase();
                if (t.length() > 1 && contains(low, t) && !contains(masterText, t)) {
                    bad.add(t);
                }
            }
        }
        Set<String> allowed = new HashSet<>(masterStems);
        allowed.addAll(GENERIC);
        allowed.addAll(stems(jobTitle == null ? "" : jobTitle.toLowerCase()));
        for (String a : additions) {
            allowed.addAll(stems(a));
        }
        Set<String> inPosting = stems(jobText == null ? "" : jobText.toLowerCase());
        Matcher w = WORD.matcher(low);
        while (w.find()) {
            String stem = stem(w.group());
            if (inPosting.contains(stem) && !allowed.contains(stem)) {
                bad.add("from the vacancy: " + w.group());
            }
        }
        return bad;
    }

    /** True if the term can never be an added skill: it contains a digit or a seniority/exaggeration word. */
    public boolean isHardBlocked(String term) {
        String low = term == null ? "" : term.toLowerCase();
        if (NUMBER.matcher(low).find()) {
            return true;
        }
        return lexicon.stream().anyMatch(e -> e.hard() && e.pattern().matcher(low).find()
                && !e.pattern().matcher(masterText).find());
    }

    /** True if the master resume already contains the term. */
    public boolean inMaster(String term) {
        return term != null && !term.isBlank() && contains(masterText, term.strip().toLowerCase());
    }

    private static boolean coveredByAddition(Entry e, List<String> additions) {
        return additions.stream().anyMatch(a -> a.length() >= 3 && (a.contains(e.term()) || e.term().contains(a)));
    }

    private static Set<String> stems(String text) {
        Set<String> result = new HashSet<>();
        Matcher m = WORD.matcher(text);
        while (m.find()) {
            result.add(stem(m.group()));
        }
        return result;
    }

    private static String stem(String word) {
        return word.length() > STEM ? word.substring(0, STEM) : word;
    }

    /** "term" is a whole word, "term*" is any word starting with it, a leading "!" marks a hard entry. */
    private static Entry entry(String line) {
        boolean hard = line.startsWith("!");
        String body = hard ? line.substring(1) : line;
        boolean prefix = body.endsWith("*");
        String term = prefix ? body.substring(0, body.length() - 1) : body;
        Pattern pattern = Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(term)
                + (prefix ? "[\\p{L}\\-]*" : "(?![\\p{L}\\p{N}])"));
        return new Entry(term, pattern, hard);
    }

    private static boolean contains(String text, String term) {
        return Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(term) + "(?![\\p{L}\\p{N}])")
                .matcher(text).find();
    }
}
