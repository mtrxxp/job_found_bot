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

    private static final String SYSTEM = """
            You tailor a candidate's resume to a specific job posting. The posting may be in English or
            Polish; the resume is always written in English. Output JSON only.
            HARD RULES:
            - Use ONLY facts, technologies and numbers present in the candidate resume. Never add a
              technology, tool, methodology, number, seniority claim or kind of experience that is not
              in the resume, even if the posting asks for it.
            - Do not claim experience with anything listed in MISSING.
            - Do not write words like commercial, senior, expert, extensive, advanced. Do not copy
              responsibilities, domains, industries or soft-skill claims (teamwork, collaboration,
              migration, legacy, finance, etc.) from the posting: the summary describes ONLY what the
              resume says. You may name the posting's role title and technologies the resume has.
            Fields:
            summary: 3-4 sentences in English, resume style without the word "candidate" and without
              pronouns. The first sentence starts with "Junior Java Backend Developer with 14 months of
              hands-on experience across 2 backend roles" and then names the technologies from the resume
              that the posting asks for FIRST. Do not repeat the posting's job title. Keep the numbers
              from the resume. Do not add adjectives such as scalable, robust, reliable or production-grade.
              It must differ in focus and wording from the original summary, not just copy it.
            keySkills: up to 8 skills from the resume's skills list that matter most for this posting, most important first.
            experience: for EACH experience entry, in the same order as in the resume, an object
              {"bullets": [...]} with ALL of that entry's bullets: put the ones most relevant to the
              posting first and reword them to emphasize technologies the posting names, but only
              technologies already in that bullet or the resume. Keep every fact. Same number of bullets.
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
                CvTailoring t = call(title, company, description, missing);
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

    private CvTailoring call(String title, String company, String description, List<String> missing) {
        String full = description == null ? "" : description;
        String text = full.length() > 5000 ? full.substring(0, 5000) : full;
        return client.prompt()
                // thinking off (see JobReviewer); numPredict caps the answer length
                .options(OllamaChatOptions.builder().format("json").temperature(0.3).numPredict(1500).disableThinking().build())
                .user(u -> u.text("""
                        CANDIDATE RESUME:
                        {resume}

                        JOB POSTING:
                        Title: {title}
                        Company: {company}
                        {description}

                        MISSING (candidate does NOT have these): {missing}
                        """)
                        .param("resume", resumeForPrompt())
                        .param("title", title)
                        .param("company", company == null ? "" : company)
                        .param("description", text)
                        .param("missing", missing == null || missing.isEmpty() ? "none" : String.join(", ", missing)))
                .call()
                .entity(CvTailoring.class);
    }

    private String resumeForPrompt() {
        StringBuilder sb = new StringBuilder(master.asProfileText());
        return sb.toString();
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
        List<String> bad = guard.violations(summary, missing, title, jobText);
        if (!bad.isEmpty()) {
            log.info("Not allowed in the summary: {}", bad);
            return null;
        }
        List<String> keySkills = new ArrayList<>();
        if (t.keySkills() != null) {
            for (String s : t.keySkills()) {
                master.skills().stream().flatMap(g -> g.items().stream())
                        .filter(item -> item.equalsIgnoreCase(s == null ? "" : s.strip()))
                        .findFirst().ifPresent(item -> {
                            if (!keySkills.contains(item)) {
                                keySkills.add(item);
                            }
                        });
            }
        }
        return new CvTailoring(summary, keySkills, validBullets(t.experience(), missing, title, jobText));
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
