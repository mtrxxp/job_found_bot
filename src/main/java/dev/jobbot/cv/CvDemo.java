package dev.jobbot.cv;

import dev.jobbot.llm.JobReviewer;
import dev.jobbot.llm.Review;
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
 * CV tailoring demo (profile cvdemo): takes real junior Java vacancies, reviews and tailors them
 * and saves PDFs to out/. Writes nothing to the database and sends nothing to Telegram.
 */
@Component
@Profile("cvdemo")
public class CvDemo implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CvDemo.class);
    private static final Pattern JUNIOR_JAVA =
            Pattern.compile("(?i)\\bjava\\b.*\\b(junior|trainee|intern)\\b|\\b(junior|trainee|intern)\\b.*\\bjava\\b");

    private final List<JobSource> sources;
    private final JobReviewer reviewer;
    private final CvTailor tailor;
    private final CvRenderer renderer;
    private final int limit;

    public CvDemo(List<JobSource> sources, JobReviewer reviewer, CvTailor tailor, CvRenderer renderer,
                  @Value("${cvdemo.limit:3}") int limit) {
        this.sources = sources;
        this.reviewer = reviewer;
        this.tailor = tailor;
        this.renderer = renderer;
        this.limit = limit;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        List<Job> jobs = new ArrayList<>();
        for (JobSource s : sources) {
            try {
                s.fetch().stream().filter(j -> JUNIOR_JAVA.matcher(j.title()).find())
                        .limit(limit).map(s::enrich).forEach(jobs::add);
            } catch (Exception e) {
                log.warn("Source {}: {}", s.name(), e.toString());
            }
        }
        Files.createDirectories(Path.of("out"));
        StringBuilder md = new StringBuilder("# CV tailoring demo\n\n");
        int n = 0;
        for (Job job : jobs.stream().limit(limit * 2L).toList()) {
            n++;
            Review review = reviewer.review(job.title(), job.company(), job.description());
            CvTailoring t = tailor.tailor(job.title(), job.company(), job.description(), review.missing());
            byte[] pdf = renderer.render(t, job.title() + " " + job.description());
            Files.write(Path.of("out", "cv-demo-" + n + ".pdf"), pdf);
            md.append("## ").append(n).append(". ").append(job.title()).append(" (").append(job.company())
                    .append(")\nScore: ").append(review.score()).append(" | missing: ").append(review.missing())
                    .append("\n\n");
            if (t == null) {
                md.append("**Tailoring was rejected by the guard: CV built from the master with reordered skills.**\n\n");
            } else {
                md.append("**Summary:** ").append(t.summary()).append("\n\n**Key skills:** ").append(t.keySkills())
                        .append("\n\n**Added skills (verify!):** ").append(t.addedSkills())
                        .append("\n\n**Experience accepted from the model:** ").append(t.experience()).append("\n\n");
            }
            log.info("[{}] {} -> cv-demo-{}.pdf, tailoring {}", n, job.title(), n, t == null ? "REJECTED" : "accepted");
        }
        Files.writeString(Path.of("out", "cv-demo.md"), md.toString());
        log.info("Done: out/cv-demo.md");
        System.exit(0);
    }
}
