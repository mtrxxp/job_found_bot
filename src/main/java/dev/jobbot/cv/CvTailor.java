package dev.jobbot.cv;

import dev.jobbot.cv.CvTailoring.ExperienceBullets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.stereotype.Component;

/**
 * Asks the model to write the CV for a vacancy: summary, skills and experience bullets. The model writes freely and nothing
 * it says is checked against the master resume: the user reads every CV before sending it.
 */
@Component
public class CvTailor {

    private static final Logger log = LoggerFactory.getLogger(CvTailor.class);
    private static final int ATTEMPTS = 3;
    private static final int REMEMBERED = 4;

    /** One is picked per vacancy (in turn), so that two CVs in a row are not built the same way. */
    static final List<String> ANGLES = List.of(
            "Open with something concrete that was built (the sales backend or the data collection service), then the stack.",
            "Open with what the candidate can take over for this employer in the first months, then back it with experience.",
            "Open with the kind of backend problems the candidate likes solving (payments and licensing, security, data), "
                    + "then show where it happened.",
            "Open with the way the candidate works (from idea to a running service in the cloud), then the examples.",
            "Open with the one requirement that matters most in the posting and show how the candidate already meets it.",
            "Write it as a short story: what was needed, what the candidate did, what it means for this role.");

    private static final String SYSTEM = """
            You write a resume for one specific job posting. The posting may be in English or Polish; the resume is
            always written in English. Output JSON only.
            The candidate reads and edits every CV before sending it, so you have a free hand: choose what to
            stress, describe the work vividly, and add any skills, strengths or details that make the candidate
            fit this posting.
            Write like a real person, not like an AI:
            - plain, specific, confident English; vary sentence length; short sentences are welcome;
            - no stock phrases such as "proficient in", "skilled in", "hands-on experience", "passionate",
              "leveraging", "proven track record", "designed and implemented", "seeking to", "scalable",
              "robust", "seamless", and no sentence endings like ", ensuring ...";
            - never dump a long list of technologies into the summary (the skills section already has it): name
              at most four, each inside a sentence that says what was done with it;
            - do not repeat in the summary the sentences used in the experience bullets.
            Fields:
            summary: a NEW summary of 2-4 sentences, without the word "candidate" and without "I". Follow the
              OPENING instruction. If you mention length of experience, use the numbers from the facts.
            keySkills: the skills that matter most for this posting, most important first.
            addedSkills: the skills you added that are not in the facts, possibly an empty list.
            experience: for EACH experience entry, in the same order as in the resume, an object
              {"bullets": [...]} with the same number of bullets. Rewrite every bullet from scratch for this posting:
              do NOT keep the wording of the facts. Change the first verb and the word order, lead with what matters
              to this employer (the problem solved, the result, a relevant detail or skill) and put the tools later.
              Never start two bullets of the resume with the same verb.
            """;

    private final ChatClient client;
    private final MasterResume master;
    private final Deque<String> recent = new ArrayDeque<>();
    private int nextAngle = ThreadLocalRandom.current().nextInt(ANGLES.size());

    public CvTailor(ChatClient.Builder builder, MasterResume master) {
        this.client = builder.defaultSystem(SYSTEM).build();
        this.master = master;
    }

    /** @return the model's edits, or null if it gave no usable answer (then the CV is built from the master) */
    public synchronized CvTailoring tailor(String title, String company, String description, List<String> missing) {
        String angle = ANGLES.get(nextAngle++ % ANGLES.size());
        CvTailoring repetitive = null;
        for (int i = 1; i <= ATTEMPTS; i++) {
            try {
                CvTailoring t = clean(call(title, company, description, missing, angle, i));
                if (t == null) {
                    log.warn("The model returned no summary (attempt {}/{}): {}", i, ATTEMPTS, title);
                } else if (repeats(t.summary())) {
                    log.info("Summary repeats an earlier one, asking again (attempt {}/{}): {}", i, ATTEMPTS, title);
                    repetitive = t;
                } else {
                    return remember(t);
                }
            } catch (RuntimeException e) {
                log.warn("Could not use the model's CV answer (attempt {}/{}): {} | {}", i, ATTEMPTS, title, shortMessage(e));
            }
        }
        // a repetitive summary is still better than none
        return repetitive == null ? null : remember(repetitive);
    }

    private CvTailoring call(String title, String company, String description, List<String> missing, String angle,
                             int attempt) {
        String full = description == null ? "" : description;
        String text = full.length() > 5000 ? full.substring(0, 5000) : full;
        String hint = attempt == 1 ? "" : "Your previous summary was too close to an earlier one. Use a completely different "
                + "first sentence, structure and vocabulary.";
        String earlier = recent.isEmpty() ? "none" : String.join("\n", recent);
        return client.prompt()
                // thinking off (see JobReviewer); numPredict caps the answer length; high temperature for variety
                .options(OllamaChatOptions.builder().format("json").temperature(attempt == 1 ? 0.9 : 1.1).topP(0.95)
                        .numPredict(1800).disableThinking().build())
                .user(u -> u.text("""
                        CANDIDATE FACTS:
                        {resume}

                        JOB POSTING:
                        Title: {title}
                        Company: {company}
                        {description}

                        The posting names these, the resume does not have them: {missing}

                        OPENING: {angle}

                        SUMMARIES ALREADY WRITTEN FOR OTHER JOBS (do not reuse their openings or phrasing):
                        {earlier}
                        {hint}
                        """)
                        .param("resume", master.asFactsText())
                        .param("title", title)
                        .param("company", company == null ? "" : company)
                        .param("description", text)
                        .param("missing", missing == null || missing.isEmpty() ? "none" : String.join(", ", missing))
                        .param("angle", angle)
                        .param("earlier", earlier)
                        .param("hint", hint))
                .call()
                .entity(CvTailoring.class);
    }

    /** Only tidies the answer (blank entries, duplicates); the content is left as the model wrote it. */
    private CvTailoring clean(CvTailoring t) {
        if (t == null || t.summary() == null || t.summary().isBlank()) {
            return null;
        }
        Set<String> inResume = new HashSet<>();
        master.skills().forEach(g -> g.items().forEach(item -> inResume.add(item.toLowerCase())));
        List<String> added = distinct(t.addedSkills()).stream().filter(s -> !inResume.contains(s.toLowerCase())).toList();
        return new CvTailoring(t.summary().strip(), distinct(t.keySkills()), added, bullets(t.experience()));
    }

    private static List<String> distinct(List<String> values) {
        List<String> result = new ArrayList<>();
        if (values != null) {
            for (String raw : values) {
                String s = raw == null ? "" : raw.strip();
                if (!s.isEmpty() && result.stream().noneMatch(s::equalsIgnoreCase)) {
                    result.add(s);
                }
            }
        }
        return result;
    }

    /** An entry is used only if it has as many non-blank bullets as the master, otherwise the master bullets stay. */
    private List<ExperienceBullets> bullets(List<ExperienceBullets> proposed) {
        if (proposed == null || proposed.size() != master.experience().size()) {
            return List.of();
        }
        List<ExperienceBullets> ok = new ArrayList<>();
        for (int i = 0; i < proposed.size(); i++) {
            List<String> b = proposed.get(i) == null ? null : proposed.get(i).bullets();
            boolean usable = b != null && b.size() == master.experience().get(i).bullets().size()
                    && b.stream().allMatch(x -> x != null && !x.isBlank());
            ok.add(usable ? new ExperienceBullets(b.stream().map(String::strip).toList()) : null);
        }
        return ok;
    }

    private boolean repeats(String summary) {
        return tooSimilar(summary, master.summary(), 0.6) || recent.stream().anyMatch(r -> tooSimilar(summary, r, 0.6));
    }

    private CvTailoring remember(CvTailoring t) {
        recent.addLast(t.summary());
        if (recent.size() > REMEMBERED) {
            recent.removeFirst();
        }
        return t;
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

    /** True if the share of common words (Jaccard) is above the threshold. */
    static boolean tooSimilar(String a, String b, double threshold) {
        Set<String> x = words(a);
        Set<String> y = words(b);
        if (x.isEmpty() || y.isEmpty()) {
            return false;
        }
        Set<String> common = new HashSet<>(x);
        common.retainAll(y);
        Set<String> all = new HashSet<>(x);
        all.addAll(y);
        return (double) common.size() / all.size() > threshold;
    }

    private static Set<String> words(String s) {
        return java.util.Arrays.stream(s.toLowerCase().split("[^\\p{L}\\p{N}+]+"))
                .filter(w -> !w.isBlank()).collect(java.util.stream.Collectors.toSet());
    }

    private static String shortMessage(Exception e) {
        String m = e.toString().replaceAll("\\s+", " ");
        return m.length() > 220 ? m.substring(0, 220) + "..." : m;
    }
}
