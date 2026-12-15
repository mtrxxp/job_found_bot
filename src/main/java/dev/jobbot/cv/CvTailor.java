package dev.jobbot.cv;

import dev.jobbot.cv.CvTailoring.ExperienceBullets;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.stereotype.Component;

/** Asks the model to tailor the summary, key skills and the order/emphasis of experience bullets to a vacancy. */
@Component
public class CvTailor {

    private static final Logger log = LoggerFactory.getLogger(CvTailor.class);
    private static final int ATTEMPTS = 3;
    private static final int MAX_ADDED = 6;

    private static final String SYSTEM = """
            You tailor a candidate's resume to a specific job posting. The posting may be in English or
            Polish; the resume is always written in English. Output JSON only.
            The candidate reviews every CV personally before it is sent, so you may adjust the skills and the
            summary to the posting. Rules:
            - Experience bullets and every number (months, years, counts) come ONLY from the facts. Never
              invent what the candidate did at an employer, a degree, a certificate, a job title or a number.
            - Never claim seniority and never exaggerate: do not write senior, lead, expert, extensive, advanced,
              commercial, scalable, robust, reliable or production-grade.
            - SKILLS THE POSTING NAMES THAT ARE NOT IN THE FACTS (they are listed under MISSING): you may add a
              few (at most 6) to "addedSkills" when they are soft skills (teamwork, communication), general
              practices or methods (agile, code review, microservices architecture) or technologies closely
              related to the candidate's stack that a developer with these skills plausibly knows. Only add
              things the posting itself names. Do NOT add a core requirement that is far from the candidate's
              stack (another programming language, another cloud platform, a specific product): leave it out, it
              stays in MISSING and the candidate sees it as a gap.
            - Items in addedSkills may appear in the summary and in keySkills. Mention nothing else that is not
              in the facts.
            Fields:
            summary: write a NEW summary of 3-4 sentences in English, resume style, without the word
              "candidate" and without pronouns. Sentence 1: the role and the experience facts (keep every
              number exactly as in the facts). Sentence 2: the technologies the posting asks for that the
              candidate has (or that you added), named explicitly, the most important for this posting first.
              Sentences 3-4: one or two concrete things the candidate did (from the experience) that matter for
              this posting. Never copy a sentence from the facts: rephrase and reorder. Do not repeat the
              posting's job title.
            keySkills: up to 8 skills from the facts' skills list or from addedSkills that matter most for this
              posting, most important first.
            addedSkills: the skills you added (see the rules), possibly an empty list.
            experience: for EACH experience entry, in the same order as in the resume, an object
              {"bullets": [...]} with ALL of that entry's bullets: put the ones most relevant to the
              posting first and reword them to emphasize technologies the posting names, but only
              technologies already in that bullet or the facts. Keep every fact. Same number of bullets.
            """;

    private final ChatClient client;
    private final MasterResume master;
    private final TailoringGuard guard;

    public CvTailor(ChatClient.Builder builder, MasterResume master, TailoringGuard guard) {
        this.client = builder.defaultSystem(SYSTEM).build();
        this.master = master;
        this.guard = guard;
    }

    /** @return checked edits, or null (then the CV is built from the master with a deterministic order) */
    public CvTailoring tailor(String title, String company, String description, List<String> missing) {
        for (int i = 1; i <= ATTEMPTS; i++) {
            try {
                CvTailoring t = call(title, company, description, missing, i);
                CvTailoring checked = validate(t, missing, title, description);
                if (checked != null) {
                    return checked;
                }
                log.warn("CV tailoring rejected by the guard (attempt {}/{}): {}", i, ATTEMPTS, title);
            } catch (RuntimeException e) {
                log.warn("Could not use the model's CV answer (attempt {}/{}): {} | {}", i, ATTEMPTS, title, shortMessage(e));
            }
        }
        return null;
    }

    private CvTailoring call(String title, String company, String description, List<String> missing, int attempt) {
        String full = description == null ? "" : description;
        String text = full.length() > 5000 ? full.substring(0, 5000) : full;
        // after a rejection the model gets a hint and a higher temperature, otherwise it tends to repeat itself
        String hint = attempt == 1 ? "" : "NOTE: your previous answer was rejected. Write the summary from scratch: lead with the "
                + "technologies the posting asks for, do not reuse any sentence from the facts, and mention nothing outside the facts.";
        double temperature = attempt == 1 ? 0.3 : 0.7;
        return client.prompt()
                // thinking off (see JobReviewer); numPredict caps the answer length
                .options(OllamaChatOptions.builder().format("json").temperature(temperature).numPredict(1500)
                        .disableThinking().build())
                .user(u -> u.text("""
                        CANDIDATE FACTS:
                        {resume}

                        JOB POSTING:
                        Title: {title}
                        Company: {company}
                        {description}

                        MISSING (the posting names these, the candidate's resume does NOT have them): {missing}
                        {hint}
                        """)
                        .param("resume", resumeForPrompt())
                        .param("title", title)
                        .param("company", company == null ? "" : company)
                        .param("description", text)
                        .param("missing", missing == null || missing.isEmpty() ? "none" : String.join(", ", missing))
                        .param("hint", hint))
                .call()
                .entity(CvTailoring.class);
    }

    private String resumeForPrompt() {
        return master.asFactsText();
    }

    /** Returns the cleaned result, or null if the summary failed the checks. */
    CvTailoring validate(CvTailoring t, List<String> missing, String title, String jobText) {
        if (t == null || t.summary() == null) {
            return null;
        }
        String summary = t.summary().strip();
        if (summary.length() < 120 || summary.length() > 900) {
            return null;
        }
        if (tooSimilar(summary, master.summary())) {
            log.info("Summary is almost identical to the master, asking again");
            return null;
        }
        List<String> added = cleanAdded(t.addedSkills(), title, jobText);
        // a skill the model added is no longer "missing"; the skills it left out stay forbidden in the text
        List<String> bad = guard.violations(summary, remainingMissing(missing, added), title, jobText, added);
        if (!bad.isEmpty()) {
            log.info("Not allowed in the summary: {}", bad);
            return null;
        }
        List<String> keySkills = new ArrayList<>();
        if (t.keySkills() != null) {
            for (String s : t.keySkills()) {
                String wanted = s == null ? "" : s.strip();
                master.skills().stream().flatMap(g -> g.items().stream())
                        .filter(item -> item.equalsIgnoreCase(wanted))
                        .findFirst()
                        .or(() -> added.stream().filter(item -> item.equalsIgnoreCase(wanted)).findFirst())
                        .ifPresent(item -> {
                            if (!keySkills.contains(item)) {
                                keySkills.add(item);
                            }
                        });
            }
        }
        // experience bullets describe work at named employers: strict check, nothing added there
        return new CvTailoring(summary, keySkills, added, validBullets(t.experience(), missing, title, jobText));
    }

    /**
     * Keeps only additions that make sense: short, not already in the resume, no digits or seniority words, and named in
     * the posting itself (the bot may add what the posting asks for, not arbitrary skills).
     */
    private List<String> cleanAdded(List<String> proposed, String title, String jobText) {
        List<String> result = new ArrayList<>();
        if (proposed == null) {
            return result;
        }
        String posting = ((title == null ? "" : title) + " " + (jobText == null ? "" : jobText)).toLowerCase();
        for (String raw : proposed) {
            String s = raw == null ? "" : raw.strip();
            if (s.length() < 2 || s.length() > 40 || result.size() >= MAX_ADDED
                    || result.stream().anyMatch(s::equalsIgnoreCase)) {
                continue;
            }
            boolean inMaster = master.skills().stream().flatMap(g -> g.items().stream()).anyMatch(s::equalsIgnoreCase)
                    || guard.inMaster(s);
            if (inMaster) {
                continue; // already in the resume: not an addition
            }
            if (guard.isHardBlocked(s)) {
                log.info("Added skill rejected (digits or seniority wording): {}", s);
                continue;
            }
            if (!namedInPosting(posting, s)) {
                log.info("Added skill is not named in the posting, dropped: {}", s);
                continue;
            }
            result.add(s);
        }
        return result;
    }

    /** True if some word of the skill (4+ letters) occurs in the posting text. */
    private static boolean namedInPosting(String posting, String skill) {
        for (String word : skill.toLowerCase().split("[^\\p{L}\\p{N}+#.]+")) {
            if (word.length() >= 4 && posting.contains(word.substring(0, Math.min(6, word.length())))) {
                return true;
            }
        }
        return false;
    }

    /** The skills the posting names that are still not on the CV: the review's "missing" minus the added skills. */
    public static List<String> remainingMissing(List<String> missing, List<String> added) {
        if (missing == null) {
            return List.of();
        }
        List<String> addedLow = added == null ? List.of() : added.stream().map(a -> a.toLowerCase().strip()).toList();
        return missing.stream()
                .filter(m -> m != null && !m.isBlank())
                .filter(m -> {
                    String low = m.toLowerCase().strip();
                    return addedLow.stream().noneMatch(a -> a.equals(low)
                            || (a.length() >= 4 && low.contains(a)) || (low.length() >= 4 && a.contains(low)));
                })
                .toList();
    }

    /** Experience bullets are accepted only if the count matches the master and none contains invented facts. */
    private List<ExperienceBullets> validBullets(List<ExperienceBullets> proposed, List<String> missing,
                                                 String title, String jobText) {
        if (proposed == null || proposed.size() != master.experience().size()) {
            return List.of();
        }
        List<ExperienceBullets> ok = new ArrayList<>();
        for (int i = 0; i < proposed.size(); i++) {
            List<String> bullets = proposed.get(i) == null ? null : proposed.get(i).bullets();
            boolean good = bullets != null && bullets.size() == master.experience().get(i).bullets().size()
                    && bullets.stream().allMatch(b -> b != null && !b.isBlank()
                    && guard.violations(b, missing, title, jobText).isEmpty());
            ok.add(good ? new ExperienceBullets(bullets.stream().map(String::strip).toList()) : null);
        }
        return ok;
    }

    /** Share of common words (Jaccard) above 0.8: the model just copied the master. */
    static boolean tooSimilar(String a, String b) {
        java.util.Set<String> x = words(a);
        java.util.Set<String> y = words(b);
        if (x.isEmpty() || y.isEmpty()) {
            return false;
        }
        java.util.Set<String> common = new java.util.HashSet<>(x);
        common.retainAll(y);
        java.util.Set<String> all = new java.util.HashSet<>(x);
        all.addAll(y);
        return (double) common.size() / all.size() > 0.8;
    }

    private static java.util.Set<String> words(String s) {
        return java.util.Arrays.stream(s.toLowerCase().split("[^\\p{L}\\p{N}+]+"))
                .filter(w -> !w.isBlank()).collect(java.util.stream.Collectors.toSet());
    }

    private static String shortMessage(Exception e) {
        String m = e.toString().replaceAll("\\s+", " ");
        return m.length() > 220 ? m.substring(0, 220) + "..." : m;
    }
}
