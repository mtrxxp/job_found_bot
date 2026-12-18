package dev.jobbot.cv;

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
 * Asks the model to write the summary and the skills of the CV for a vacancy. The model writes freely and nothing it says
 * is checked against the master resume: the user reads every CV before sending it. The experience bullets are not
 * touched: they stay as in the master resume (only their order may change, see {@link CvRenderer}).
 */
@Component
public class CvTailor {

    private static final Logger log = LoggerFactory.getLogger(CvTailor.class);
    private static final int ATTEMPTS = 3;
    private static final int REMEMBERED = 4;
    public static final int CONTEXT_TOKENS = 12288;

    /** One is picked per vacancy (in turn), so that two CVs in a row are not built the same way. */
    static final List<String> ANGLES = List.of(
            "Open with something concrete that was built (the sales backend or the data collection service), then the stack.",
            "Open with what the candidate can take over for this employer in the first months, then back it with experience.",
            "Open with the kind of backend problems the candidate likes solving (payments and licensing, security, data), "
                    + "then show where it happened.",
            "Open with the way the candidate works (from idea to a running service in the cloud), then the examples.",
            "Open with the one requirement that matters most in the posting and show how the candidate already meets it.",
            "Write it as a short story: what was needed, what the candidate did, what it means for this role.");

    /** What the summary stresses besides the projects; rotates independently of the opening. */
    static final List<String> FOCI = List.of(
            "authentication, authorization and secure request handling (Spring Security, JWT)",
            "getting services into the cloud: Docker, AWS, configuration, monitoring",
            "LLM features in Spring Boot services (Spring AI) and APIs that other systems or a frontend consume",
            "database design and persistence (PostgreSQL, Spring Data JPA, Hibernate)",
            "testing, CI and the way of working (JUnit, GitHub Actions, clean code)",
            "the data side: collecting, storing and analysing data");

    /** Words that make a summary read like a template; a summary with them is asked for again. */
    private static final java.util.regex.Pattern STOCK = java.util.regex.Pattern.compile(
            "\\b(engineer(ed|ing)|robust|scalab\\w*|seamless\\w*|ensuring|ensure|leverag\\w*|proficient|passionate|"
                    + "hands-on|cutting-edge|streamlin\\w*|reliable)\\b", java.util.regex.Pattern.CASE_INSENSITIVE);

    private static final String SYSTEM = """
            You write a resume for one specific job posting. The posting may be in English or Polish; the resume is
            always written in English. Output JSON only.
            The candidate reads and edits every CV before sending it, so you have a free hand: choose what to
            stress, describe the work vividly, and add any skills, strengths or details that make the candidate
            fit this posting.
            Think briefly: a short plan of a few sentences about what this posting wants, then write the JSON.
            Do not draft the whole text in your head first.
            Write like a real person, not like an AI:
            - plain, specific, confident English; vary sentence length; short sentences are welcome;
            - no stock phrases such as "proficient in", "skilled in", "hands-on experience", "passionate",
              "leveraging", "proven track record", "designed and implemented", "seeking to", "engineered",
              "scalable", "robust", "reliable", "seamless", "streamlined", "ensuring ...";
            - speak to what this posting wants (its domain, its stack, its team);
            - never dump a long list of technologies into the summary (the skills section already has it): name
              at most four, each inside a sentence that says what was done with it;
            - do not copy the bullets of the experience entries: say it in other words.
            THE SUMMARY IS WHERE THE WORK AND THE PROJECTS GO. It must cover:
            (a) what the candidate did at the employers: what the ENTRY facts say was built there, with the
                technologies that matter for THIS posting. Never change what was done at an employer and never
                move work from one employer to another;
            (b) the candidate's own job-search bot (Spring AI with a local LLM, PostgreSQL, Docker Compose, CI, a
                cloud deployment, Telegram): tell it in a sentence or two and stress what the posting asks for;
            (c) what the candidate brings for this posting.
            Fields:
            summary: a NEW summary of exactly 5 sentences, without the word "candidate" and without "I". Follow the
              OPENING instruction. If you mention length of experience, use the numbers from the facts.
            keySkills: the skills that matter most for this posting, most important first.
            addedSkills: up to 4 skills that the posting names and the facts do not have: short, specific names
              as the posting writes them (a technology, a method, a soft skill). Never a rewording of something the
              facts already have (cloud, security, data pipelines, authentication); possibly an empty list.
            """;

    private final ChatClient client;
    private final MasterResume master;
    private final Deque<String> recent = new ArrayDeque<>();
    /** Qwen3 reasoning before the answer: better text, but several times slower on a CPU (see {@code llm.thinking.tailor}). */
    @org.springframework.beans.factory.annotation.Value("${llm.thinking.tailor:true}")
    private boolean thinking = true;
    private int nextAngle = ThreadLocalRandom.current().nextInt(ANGLES.size());
    private int nextFocus = ThreadLocalRandom.current().nextInt(FOCI.size());

    public CvTailor(ChatClient.Builder builder, MasterResume master) {
        this.client = builder.defaultSystem(SYSTEM).build();
        this.master = master;
    }

    public void setThinking(boolean thinking) {
        this.thinking = thinking;
    }

    /** @return the model's edits, or null if it gave no usable answer (then the CV is built from the master) */
    public synchronized CvTailoring tailor(String title, String company, String description, List<String> missing) {
        String angle = ANGLES.get(nextAngle++ % ANGLES.size());
        String focus = FOCI.get(nextFocus++ % FOCI.size());
        CvTailoring repetitive = null;
        for (int i = 1; i <= ATTEMPTS; i++) {
            try {
                CvTailoring t = clean(call(title, company, description, missing, angle, focus, i));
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
                             String focus, int attempt) {
        String full = description == null ? "" : description;
        String text = full.length() > 5000 ? full.substring(0, 5000) : full;
        String hint = attempt == 1 ? "" : "Your previous summary was too close to an earlier one or used template words. Use a "
                + "completely different first sentence, structure and plain vocabulary.";
        String earlier = recent.isEmpty() ? "none" : String.join("\n", recent);
        return client.prompt()
                // numPredict caps thinking plus answer, so that a runaway generation cannot block the run
                .options(thinkingOptions(OllamaChatOptions.builder().format("json")
                        .temperature(attempt == 1 ? 0.9 : 1.1).topP(0.95), thinking ? 6000 : 1800).build())
                .user(u -> u.text("""
                        CANDIDATE FACTS:
                        {resume}

                        JOB POSTING:
                        Title: {title}
                        Company: {company}
                        {description}

                        The posting names these, the resume does not have them: {missing}

                        OPENING: {angle}
                        FOCUS: besides the projects, stress {focus}.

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
                        .param("focus", focus)
                        .param("earlier", earlier)
                        .param("hint", hint))
                .call()
                .entity(CvTailoring.class);
    }

    private OllamaChatOptions.Builder thinkingOptions(OllamaChatOptions.Builder b, int numPredict) {
        // the context holds the prompt plus thinking plus the answer; Ollama's default 4096 would cut a long thought off.
        // The same value in every request, otherwise Ollama reloads the model when it changes.
        b.numPredict(numPredict).numCtx(CONTEXT_TOKENS);
        return thinking ? b.enableThinking() : b.disableThinking();
    }

    /** Only tidies the answer (blank entries, duplicates); the content is left as the model wrote it. */
    private CvTailoring clean(CvTailoring t) {
        if (t == null || t.summary() == null || t.summary().isBlank()) {
            return null;
        }
        Set<String> inResume = new HashSet<>();
        master.skills().forEach(g -> g.items().forEach(item -> inResume.add(item.toLowerCase())));
        List<String> added = distinct(t.addedSkills()).stream().filter(s -> !inResume.contains(s.toLowerCase())).toList();
        return new CvTailoring(t.summary().strip(), distinct(t.keySkills()), added);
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

    private boolean repeats(String summary) {
        return STOCK.matcher(summary).find() || tooSimilar(summary, master.summary(), 0.6) || recent.stream().anyMatch(r -> tooSimilar(summary, r, 0.6));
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
