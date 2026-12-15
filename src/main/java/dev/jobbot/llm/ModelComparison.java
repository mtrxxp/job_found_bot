package dev.jobbot.llm;

import dev.jobbot.source.Job;
import dev.jobbot.source.JobSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Compares models on real vacancies: run with the compare profile.
 * Writes nothing to the database and sends nothing to Telegram; the result goes to out/compare.md.
 */
@Component
@Profile("compare")
public class ModelComparison implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ModelComparison.class);
    private static final Pattern JUNIOR_JAVA =
            Pattern.compile("(?i)\\bjava\\b.*\\b(junior|trainee|intern)\\b|\\b(junior|trainee|intern)\\b.*\\bjava\\b");

    private final List<JobSource> sources;
    private final JobReviewer reviewer;
    private final List<String> models;
    private final int limit;

    public ModelComparison(List<JobSource> sources, JobReviewer reviewer,
                           @Value("${compare.models:llama3.2:3b,qwen3:8b}") List<String> models,
                           @Value("${compare.limit:10}") int limit) {
        this.sources = sources;
        this.reviewer = reviewer;
        this.models = models;
        this.limit = limit;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        List<Job> jobs = new ArrayList<>();
        for (JobSource s : sources) {
            try {
                s.fetch().stream().filter(j -> JUNIOR_JAVA.matcher(j.title()).find()).limit(limit)
                        .map(s::enrich).forEach(jobs::add);
            } catch (Exception e) {
                log.warn("Source {}: {}", s.name(), e.toString());
            }
        }
        List<Job> sample = jobs.stream().limit(limit).toList();
        StringBuilder md = new StringBuilder("# Model comparison\n\n");
        for (String model : models) {
            md.append("## ").append(model).append("\n\n| Vacancy | Score | Seconds | Reason / error |\n|---|---|---|---|\n");
            int failed = 0;
            long total = 0;
            for (Job j : sample) {
                long t0 = System.currentTimeMillis();
                String score;
                String note;
                try {
                    Review r = reviewer.review(model, j.title(), j.company(), j.description());
                    score = String.valueOf(r.score());
                    note = r.reason() + " | missing: " + r.missing();
                } catch (Exception e) {
                    failed++;
                    score = "-";
                    note = "ERROR: " + e.getClass().getSimpleName();
                }
                long sec = (System.currentTimeMillis() - t0) / 1000;
                total += sec;
                md.append("| ").append(j.title().replace("|", "/")).append(" | ").append(score).append(" | ")
                        .append(sec).append(" | ").append(note.replace("|", "/").replace("\n", " ")).append(" |\n");
                log.info("[{}] {} -> {} ({} c)", model, j.title(), score, sec);
            }
            md.append("\nParse errors: ").append(failed).append(" of ").append(sample.size())
                    .append(", total ").append(total).append(" s\n\n");
        }
        Files.createDirectories(Path.of("out"));
        Files.writeString(Path.of("out", "compare.md"), md.toString());
        log.info("Done: out/compare.md");
        System.exit(0);
    }
}
