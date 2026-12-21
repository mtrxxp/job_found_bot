package dev.jobbot.filter;

import dev.jobbot.source.Job;
import dev.jobbot.source.Salary;
import java.text.Normalizer;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * A cheap check without the model, before a vacancy gets a score: required years of experience above the candidate's, a
 * required foreign language (other than English, Polish, Ukrainian and Russian), a salary below the minimum. Every rule needs
 * evidence in the text: when the text is silent or unclear the vacancy goes on to the model.
 */
@Component
public class PreFilter {

    private static final Pattern YEARS = Pattern.compile(
            "(?:(\\d{1,2})\\s*(\\+)?\\s*(?:[-–]\\s*\\d{1,2}\\s*)?(?:years?|yrs?|lat|lata|roku|rok)\\b[^.\\n]{0,40}?\\b(?:experience|exp|doswiadcz\\w*)"
                    + "|(?:experience|doswiadcz\\w*)\\b[^.\\n]{0,40}?\\b(\\d{1,2})\\s*(\\+)?\\s*(?:years?|yrs?|lat|lata|roku|rok)\\b"
                    + "|(?:minimum|at least|min\\.?|co najmniej)\\s*(\\d{1,2})\\s*(\\+)?\\s*(?:years?|yrs?|lat|lata|roku|rok)\\b)",
            Pattern.CASE_INSENSITIVE);
    /** A sentence that talks about what the candidate must have, not about the company's own age. */
    private static final Pattern REQUIREMENT_CUE = Pattern.compile(
            "\\+|minimum|at least|\\bmin\\b|co najmniej|wymag|requir|expect|oczekuj|you (?:have|bring|will|should)|masz|posiadasz|kandydat|candidate|must",
            Pattern.CASE_INSENSITIVE);
    private static final String FOREIGN = "german|deutsch|niemieck\\w*|french|francais|francusk\\w*|dutch|niderlandzk\\w*|italian|wloski\\w*|"
            + "spanish|hiszpansk\\w*|swedish|norwegian|finnish|portuguese|japanese|chinese";
    private static final String LEVEL = "fluent|advanced|proficien\\w*|c1|c2|b2|native|biegl\\w*|zaawansowan\\w*|wymagan\\w*|required";
    private static final Pattern LANGUAGE = Pattern.compile(
            "\\b(?:" + LEVEL + ")\\b\\W+(?:\\w+\\W+){0,3}?\\b(?:" + FOREIGN + ")\\b"
                    + "|\\b(?:" + FOREIGN + ")\\b\\W+(?:\\w+\\W+){0,3}?\\b(?:" + LEVEL + ")\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern OPTIONAL_LANGUAGE = Pattern.compile(
            "plus|nice to have|advantage|asset|mile widzian|atut|dodatkow|opcjonaln|mozliwosc", Pattern.CASE_INSENSITIVE);

    private final int maxYears;
    private final double minSalaryPln;

    public PreFilter(@Value("${jobs.prefilter.max-years:2}") int maxYears,
                     @Value("${jobs.prefilter.min-salary-pln:0}") double minSalaryPln) {
        this.maxYears = maxYears;
        this.minSalaryPln = minSalaryPln;
    }

    /** @return why the vacancy is rejected, or empty when it goes on to the model */
    public Optional<String> rejectReason(Job job, Salary salary) {
        String text = fold(job.searchableText());
        int years = requiredYears(text);
        if (maxYears >= 0 && years > maxYears) {
            return Optional.of("requires " + years + "+ years of experience");
        }
        String language = requiredLanguage(text);
        if (language != null) {
            return Optional.of("requires " + language);
        }
        if (minSalaryPln > 0 && salary != null && salary.currency().equals("PLN") && salary.maxMonthly() < minSalaryPln) {
            return Optional.of("salary " + salary.text() + " is below the minimum");
        }
        return Optional.empty();
    }

    /** The largest number of years the posting asks for, 0 when it names none. */
    static int requiredYears(String foldedText) {
        int max = 0;
        for (String sentence : sentences(foldedText)) {
            Matcher m = YEARS.matcher(sentence);
            while (m.find()) {
                int[][] groups = {{1, 2}, {3, 4}, {5, 6}};
                for (int[] g : groups) {
                    if (m.group(g[0]) != null) {
                        boolean plus = m.group(g[1]) != null;
                        if (plus || REQUIREMENT_CUE.matcher(sentence).find()) {
                            max = Math.max(max, Integer.parseInt(m.group(g[0])));
                        }
                    }
                }
            }
        }
        return max;
    }

    /** The foreign language the posting requires (not "a plus"), or null. */
    static String requiredLanguage(String foldedText) {
        for (String sentence : sentences(foldedText)) {
            Matcher m = LANGUAGE.matcher(sentence);
            if (m.find() && !OPTIONAL_LANGUAGE.matcher(sentence).find()) {
                Matcher name = Pattern.compile("\\b(" + FOREIGN + ")\\b", Pattern.CASE_INSENSITIVE).matcher(m.group());
                return name.find() ? name.group(1).toLowerCase() : "a foreign language";
            }
        }
        return null;
    }

    /** Sentences, but "min. 4 lata" stays in one piece: a split needs a capital letter after the full stop. */
    private static String[] sentences(String text) {
        return text.split("(?<=[.!?])\\s+(?=\\p{Lu})|\\n");
    }

    private static String fold(String s) {
        return Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").replace('ł', 'l').replace('Ł', 'L');
    }
}
