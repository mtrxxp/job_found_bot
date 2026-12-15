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
 * Guard against model inventions. The tailored text must not contain:
 * 1) technologies, claim words (commercial, senior, collaborat*...) or numbers that are not in the master resume;
 * 2) skills the model itself listed as missing;
 * 3) words copied from the vacancy that are not in the master (except words of the vacancy title and generic words).
 */
@Component
public class TailoringGuard {

    private static final Pattern NUMBER = Pattern.compile("\\d+");
    private static final Pattern WORD = Pattern.compile("[a-z][a-z\\-]{4,}");
    private static final int STEM = 6;
    /** Generic words that appear in almost any vacancy and are harmless. */
    private static final Set<String> GENERIC = Set.of("applic", "develo", "softwa", "engine", "soluti",
            "projec", "busine", "system", "servic", "securi", "backen", "design", "implem", "experi");

    private final String masterText;
    private final Set<String> masterStems;
    private final List<Pattern> lexicon;

    public TailoringGuard(MasterResume master) throws IOException {
        this.masterText = (master.asProfileText() + " " + master.education() + " " + master.title()).toLowerCase();
        this.masterStems = stems(masterText);
        try (InputStream in = TailoringGuard.class.getResourceAsStream("/tech-lexicon.txt")) {
            this.lexicon = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .map(String::strip)
                    .filter(l -> !l.isEmpty() && !l.startsWith("#"))
                    .map(TailoringGuard::termPattern)
                    .toList();
        }
    }

    /**
     * @param alsoForbidden skills the model listed as missing
     * @param jobTitle      vacancy title (its words are allowed)
     * @param jobText       full vacancy text (words from it that are not in the master are forbidden)
     * @return list of violations; empty if the text is safe
     */
    public List<String> violations(String text, Collection<String> alsoForbidden, String jobTitle, String jobText) {
        List<String> bad = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return List.of("empty");
        }
        String low = text.toLowerCase();
        Matcher m = NUMBER.matcher(low);
        while (m.find()) {
            if (!contains(masterText, m.group())) {
                bad.add("number " + m.group());
            }
        }
        for (Pattern term : lexicon) {
            Matcher t = term.matcher(low);
            if (t.find() && !term.matcher(masterText).find()) {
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

    /** "term" is a whole word, "term*" is any word starting with it. */
    private static Pattern termPattern(String line) {
        boolean prefix = line.endsWith("*");
        String term = prefix ? line.substring(0, line.length() - 1) : line;
        return Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(term)
                + (prefix ? "[\\p{L}\\-]*" : "(?![\\p{L}\\p{N}])"));
    }

    private static boolean contains(String text, String term) {
        return Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(term) + "(?![\\p{L}\\p{N}])")
                .matcher(text).find();
    }
}
