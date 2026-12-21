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
            "Open with something concrete that was built (the marketing and sales website or the candidate's own project), then the stack.",
            "Open with what the candidate can take over for this employer in the first months, then back it with experience.",
            "Open with the kind of backend problems the candidate likes solving (licensing, security, AI features), "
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
            "the long self-directed practice and how it grew into professional work and own projects");

    /** Words that make a summary read like a template and cannot be cleaned up by {@link #deflate}: the summary is asked for again. */
    private static final java.util.regex.Pattern STOCK = java.util.regex.Pattern.compile(
            "\\b(engineer(ed|ing)|proficient|passionate|streamlin\\w*)\\b", java.util.regex.Pattern.CASE_INSENSITIVE);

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
            (a) the work at the employers, as the ENTRY facts say, with the technologies that matter for THIS
                posting. Never change what was done at an employer and never move work from one employer to another;
            (b) the candidate's own projects from the facts: tell them in a sentence or two and stress what the
                posting asks for;
            (c) the experience: professional months and the years of self-directed practice, with the numbers from
                the facts, and what the candidate brings for this posting.
            Follow the GUIDANCE FROM THE CANDIDATE in the user message (it applies to the summary and to the cover letter), it
            overrides the defaults above.
            Fields:
            summary: a NEW summary of exactly 5 sentences, without the word "candidate" and without "I". Follow the
              OPENING instruction.
            keySkills: the skills that matter most for this posting, most important first.
            addedSkills: up to 4 skills that the posting names and the facts do not have: short, specific names
              as the posting writes them (a technology, a method, a soft skill). Never a rewording of something the
              facts already have (cloud, security, data pipelines, authentication); possibly an empty list.
            letterGreeting: the greeting of a cover letter for this job, in the LETTER LANGUAGE named in the user message
              (English: "Dear Hiring Team," or "Dear Acme Team," when the company is known; Polish: "Szanowni
              Państwo," or "Szanowny Zespole Acme,").
            letterParagraphs: exactly 3 paragraphs of 2-3 COMPLETE sentences each (130-180 words in total), ALL in the
              LETTER LANGUAGE, never mixing languages. 1) why this role and this company, using only what the posting
              says (do not guess the company's stack, offices, city or plans). 2) what the candidate built that fits:
              the work and the own project from the facts, naming two technologies inside sentences; attribute every
              piece of work to the right place exactly as the facts do (the own project is not work for an employer).
              3) the experience in numbers from the facts and an invitation to talk. Every sentence has a subject and
              a verb, no fragments. Plain and human: no "proven", "eager", "excited", "thrilled", "thrive", "deep",
              "expertise", "I am writing to apply", no flattery.
            """;

    private final ChatClient client;
    private final MasterResume master;
    private final Deque<String> recent = new ArrayDeque<>();
    /** Qwen3 reasoning before the answer: better text, but several times slower on a CPU (see {@code llm.thinking.tailor}). */
    @org.springframework.beans.factory.annotation.Value("${llm.thinking.tailor:true}")
    private boolean thinking = true;
    /** Words that must not appear in the summary and a free-text guidance, both from the user's private config ({@code cv.*}). */
    @org.springframework.beans.factory.annotation.Value("${cv.summary-avoid:}")
    private String summaryAvoid = "";
    @org.springframework.beans.factory.annotation.Value("${cv.summary-focus:}")
    private String summaryFocus = "";
    private int nextAngle = ThreadLocalRandom.current().nextInt(ANGLES.size());
    private int nextFocus = ThreadLocalRandom.current().nextInt(FOCI.size());

    public CvTailor(ChatClient.Builder builder, MasterResume master) {
        this.client = builder.defaultSystem(SYSTEM).build();
        this.master = master;
    }

    public void setThinking(boolean thinking) {
        this.thinking = thinking;
    }

    public void setSummaryAvoid(String summaryAvoid) {
        this.summaryAvoid = summaryAvoid;
    }

    public void setSummaryFocus(String summaryFocus) {
        this.summaryFocus = summaryFocus;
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

    /** What the model returns; the cover letter is assembled from its parts so that the structure is always right. */
    record Answer(String summary, List<String> keySkills, List<String> addedSkills, String letterGreeting,
                  List<String> letterParagraphs) {}

    private Answer call(String title, String company, String description, List<String> missing, String angle,
                             String focus, int attempt) {
        String full = description == null ? "" : description;
        String text = full.length() > 5000 ? full.substring(0, 5000) : full;
        String hint = attempt == 1 ? "" : "Your previous summary was too close to an earlier one or used template words. Use a "
                + "completely different first sentence, structure and plain vocabulary.";
        String earlier = recent.isEmpty() ? "none" : String.join("\n", recent);
        return client.prompt()
                // numPredict caps thinking plus answer, so that a runaway generation cannot block the run
                .options(thinkingOptions(OllamaChatOptions.builder().format("json")
                        .temperature(attempt == 1 ? 0.9 : 1.1).topP(0.95), thinking ? 7000 : 2600).build())
                .user(u -> u.text("""
                        CANDIDATE FACTS:
                        {resume}

                        JOB POSTING:
                        Title: {title}
                        Company: {company}
                        {description}

                        The posting names these, the resume does not have them: {missing}

                        GUIDANCE FROM THE CANDIDATE: {guidance}
                        NEVER mention these in the summary: {avoid}

                        LETTER LANGUAGE: {letterLanguage}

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
                        .param("guidance", summaryFocus == null || summaryFocus.isBlank() ? "none" : summaryFocus.strip())
                        .param("avoid", avoidWords().isEmpty() ? "nothing special" : String.join(", ", avoidWords()))
                        .param("letterLanguage", isPolish(title + " " + text) ? "Polish" : "English")
                        .param("angle", angle)
                        .param("focus", focus)
                        .param("earlier", earlier)
                        .param("hint", hint))
                .call()
                .entity(Answer.class);
    }

    private OllamaChatOptions.Builder thinkingOptions(OllamaChatOptions.Builder b, int numPredict) {
        // the context holds the prompt plus thinking plus the answer; Ollama's default 4096 would cut a long thought off.
        // The same value in every request, otherwise Ollama reloads the model when it changes.
        b.numPredict(numPredict).numCtx(CONTEXT_TOKENS);
        return thinking ? b.enableThinking() : b.disableThinking();
    }

    /** Only tidies the answer (blank entries, duplicates); the content is left as the model wrote it. */
    private CvTailoring clean(Answer t) {
        if (t == null || t.summary() == null || t.summary().isBlank()) {
            return null;
        }
        Set<String> inResume = new HashSet<>();
        master.skills().forEach(g -> g.items().forEach(item -> inResume.add(item.toLowerCase())));
        List<String> added = distinct(t.addedSkills()).stream().filter(s -> !inResume.contains(s.toLowerCase())).toList();
        return new CvTailoring(deflate(t.summary()), distinct(t.keySkills()), added, letter(t));
    }

    /** Greeting, the paragraphs and the candidate's name, or null when the model gave no usable letter. */
    private String letter(Answer t) {
        List<String> paragraphs = distinct(t.letterParagraphs());
        if (paragraphs.isEmpty()) {
            return null;
        }
        String greeting = t.letterGreeting() == null || t.letterGreeting().isBlank() ? "Dear Hiring Team," : t.letterGreeting().strip();
        String body = paragraphs.stream().map(CvTailor::deflate).collect(java.util.stream.Collectors.joining("\n\n"));
        String letter = greeting + "\n\n" + body + "\n\n" + master.name();
        return letter.length() > 3500 ? letter.substring(0, 3500) : letter;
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

    /**
     * Cheap clean-up of the filler words the model likes, instead of an expensive new attempt: "leverages" becomes "uses",
     * "hands-on", "robust", "scalable", "reliable" and the like are dropped, as is a trailing ", ensuring ..." clause.
     */
    static String deflate(String text) {
        String s = text.strip()
                .replaceAll("(?i)[,;]?\\s+(?:ensuring|ensures|ensure)\\b[^.\\n]*(?=[.\\n]|$)", "")
                .replaceAll("(?i)\\bleverag(?:es|e)\\b", "uses")
                .replaceAll("(?i)\\bleveraged\\b", "used")
                .replaceAll("(?i)\\bleveraging\\b", "using")
                .replaceAll("(?i)\\b(a)\\s+(?:robust|scalable|reliable|seamless|cutting-edge)\\s+(?=[aeiou])", "$1n ")
                .replaceAll("(?i)\\b(?:robust|scalable|reliable|seamless|seamlessly|cutting-edge|hands-on)\\s+", "");
        return s.replaceAll(" {2,}", " ");
    }

    private static final java.util.Set<String> POLISH_WORDS = java.util.Set.of("oraz", "się", "jest", "dla", "wymagania", "oferujemy",
            "doświadczenie", "doświadczenia", "praca", "pracy", "zespół", "zespole", "będziesz", "nasz", "naszym", "mile", "widziane",
            "znajomość", "stanowisko", "obowiązki", "firma", "firmie", "poszukujemy", "czym", "będzie", "lub", "przy", "oferta", "wymagamy");
    private static final java.util.Set<String> ENGLISH_WORDS = java.util.Set.of("and", "the", "with", "you", "our", "we", "your", "will",
            "experience", "team", "requirements", "are", "for", "to", "of", "in", "have", "work", "looking", "offer");

    /** True when the posting is written in Polish (more Polish than English common words): the letter then is Polish too. */
    static boolean isPolish(String text) {
        int pl = 0;
        int en = 0;
        for (String w : text.toLowerCase().split("[^\\p{L}]+")) {
            if (POLISH_WORDS.contains(w)) {
                pl++;
            } else if (ENGLISH_WORDS.contains(w)) {
                en++;
            }
        }
        return pl > en;
    }

    private List<String> avoidWords() {
        if (summaryAvoid == null) {
            return List.of();
        }
        return java.util.Arrays.stream(summaryAvoid.split("[,;]")).map(w -> w.strip().toLowerCase()).filter(w -> !w.isEmpty()).toList();
    }

    private boolean repeats(String summary) {
        String low = summary.toLowerCase();
        return avoidWords().stream().anyMatch(low::contains) || STOCK.matcher(summary).find() || tooSimilar(summary, master.summary(), 0.6) || recent.stream().anyMatch(r -> tooSimilar(summary, r, 0.6));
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
