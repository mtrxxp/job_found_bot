package dev.jobbot.llm;

import dev.jobbot.cv.MasterResume;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.stereotype.Component;

/** Scores a vacancy against the candidate profile with a local model (Ollama). */
@Component
public class JobReviewer {

    private static final Logger log = LoggerFactory.getLogger(JobReviewer.class);
    private static final int ATTEMPTS = 3;

    /** Qwen3 reasoning before the answer: a better score, but several times slower on a CPU (llm.thinking.review). */
    @org.springframework.beans.factory.annotation.Value("${llm.thinking.review:true}")
    private boolean thinking = true;

    public void setThinking(boolean thinking) {
        this.thinking = thinking;
    }

    private static final String SYSTEM = """
            You evaluate how well a job posting fits a candidate. The posting may be written in
            English or Polish; understand both. If it requires a language level (e.g. fluent Polish,
            German B2) that the profile does not state, list that language in missing.
            Use ONLY facts from the candidate profile. Never invent skills, experience or projects.
            Answer with a JSON object with fields:
            score: integer 1-10 (10 = ideal fit for this junior candidate),
            reason: 1-2 sentences, ALWAYS written in Russian, explaining the score,
            missing: technologies explicitly named in the posting that are absent from the profile.
            Never list anything that appears in the profile. Use an empty list if there are none,
            cvSummary: always an empty string (the resume is tailored separately).
            Think briefly (a few sentences), then output the JSON object only, nothing else.
            """;

    private final ChatClient client;
    private final String profile;

    public JobReviewer(ChatClient.Builder builder, MasterResume master) {
        this.client = builder.defaultSystem(SYSTEM).build();
        this.profile = master.asProfileText();
    }

    /** Uses the default model (spring.ai.ollama.chat.options.model). */
    public Review review(String title, String company, String description) {
        return review(null, title, company, description);
    }

    /** With retries: small models sometimes return broken JSON. */
    public Review review(String model, String title, String company, String description) {
        RuntimeException last = null;
        for (int i = 1; i <= ATTEMPTS; i++) {
            try {
                return call(model, title, company, description);
            } catch (RuntimeException e) {
                last = e;
                log.warn("Could not parse the model answer (attempt {}/{}): {} | {}", i, ATTEMPTS, title, shorten(e));
            }
        }
        throw last;
    }

    private Review call(String model, String title, String company, String description) {
        String full = description == null ? "" : description;
        String text = full.length() > 6000 ? full.substring(0, 6000) : full;
        // With thinking Qwen3 spends 1000+ tokens on reasoning (minutes on a CPU) before the JSON answer. numPredict caps
        // thinking plus answer, so that a runaway generation cannot block the run.
        OllamaChatOptions.Builder options = OllamaChatOptions.builder().format("json")
                .numPredict(thinking ? 3500 : 600)
                .numCtx(dev.jobbot.cv.CvTailor.CONTEXT_TOKENS); // same as in CvTailor, so the model is not reloaded
        if (thinking) {
            options.enableThinking();
        } else {
            options.disableThinking();
        }
        if (model != null) {
            options.model(model);
        }
        return client.prompt()
                .options(options.build())
                .user(u -> u.text("""
                        CANDIDATE PROFILE:
                        {profile}

                        JOB POSTING:
                        Title: {title}
                        Company: {company}
                        {description}
                        """)
                        .param("profile", profile)
                        .param("title", title)
                        .param("company", company == null ? "" : company)
                        .param("description", text))
                .call()
                .entity(Review.class);
    }

    private static String shorten(Exception e) {
        String m = e.toString().replaceAll("\\s+", " ");
        return m.length() > 220 ? m.substring(0, 220) + "..." : m;
    }
}
