package dev.jobbot;

import dev.jobbot.config.JobsProperties;
import dev.jobbot.cv.CvRenderer;
import dev.jobbot.cv.CvTailor;
import dev.jobbot.cv.CvTailoring;
import dev.jobbot.filter.JobFilter;
import dev.jobbot.llm.JobReviewer;
import dev.jobbot.llm.Review;
import dev.jobbot.notify.TelegramNotifier;
import dev.jobbot.source.Job;
import dev.jobbot.source.JobSource;
import dev.jobbot.storage.JobEntity;
import dev.jobbot.storage.JobRepository;
import dev.jobbot.storage.JobStatus;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("!compare & !cvdemo & !mailcheck")
public class JobScheduler {

    private static final Logger log = LoggerFactory.getLogger(JobScheduler.class);

    private final List<JobSource> sources;
    private final JobFilter filter;
    private final JobRepository repository;
    private final TelegramNotifier notifier;
    private final JobReviewer reviewer;
    private final JobsProperties props;
    private final CvRenderer cvRenderer;
    private final CvTailor cvTailor;
    private final boolean runOnStart;

    public JobScheduler(List<JobSource> sources, JobFilter filter, JobRepository repository,
                        TelegramNotifier notifier, JobReviewer reviewer, JobsProperties props,
                        CvRenderer cvRenderer, CvTailor cvTailor,
                        @Value("${jobs.run-on-start:false}") boolean runOnStart) {
        this.runOnStart = runOnStart;
        this.cvTailor = cvTailor;
        this.cvRenderer = cvRenderer;
        this.reviewer = reviewer;
        this.props = props;
        this.sources = sources;
        this.filter = filter;
        this.repository = repository;
        this.notifier = notifier;
    }

    @Scheduled(cron = "${jobs.cron:0 0 18 * * *}", zone = "${jobs.zone:Europe/Warsaw}")
    public void run() {
        for (JobSource source : sources) {
            try {
                collect(source);
            } catch (Exception e) {
                log.warn("Source {} is unavailable: {}", source.name(), e.toString());
            }
        }
        sendPending();
    }

    /** One-off run right after startup (jobs.run-on-start=true), on its own thread so startup is not delayed. */
    @EventListener(ApplicationReadyEvent.class)
    void onReady() {
        if (runOnStart) {
            log.info("jobs.run-on-start=true: running a cycle right away");
            new Thread(this::run, "job-run-on-start").start();
        }
    }

    private void collect(JobSource source) throws Exception {
        List<Job> jobs = source.fetch();
        int added = 0;
        int rejected = 0;
        int duplicates = 0;
        for (Job job : jobs) {
            if (!filter.accept(job) || repository.existsByUrl(job.url())) {
                continue;
            }
            // full text, level and city from the vacancy page; only for new vacancies that passed the first filter
            Job full = source.enrich(job);
            JobEntity entity = new JobEntity(full.url(), full.title(), full.company(), full.source(),
                    full.description());
            if (!filter.accept(full)) {
                entity.reject();
                rejected++;
            } else if (entity.getDedupeKey() != null && repository.existsByDedupeKey(entity.getDedupeKey())) {
                entity.reject(); // same company and title already seen (another site or a reposted ad)
                duplicates++;
            } else {
                added++;
            }
            repository.save(entity);
        }
        log.info("{}: fetched {}, new {}, rejected after the page check {}, duplicates {}",
                source.name(), jobs.size(), added, rejected, duplicates);
    }

    /** One vacancy at a time: LLM review, then Telegram when score >= the threshold. */
    private void sendPending() {
        for (JobEntity job : repository.findByStatus(JobStatus.NEW)) {
            try {
                Review review = reviewer.review(job.getTitle(), job.getCompany(), job.getDescription());
                job.applyReview(review.score(), review.reason(),
                        review.missing() == null ? "" : String.join(", ", review.missing()),
                        review.cvSummary());
                if (review.score() < props.minScore()) {
                    job.reject();
                    log.info("Rejected ({}): {}", review.score(), job.getTitle());
                } else {
                    CvTailoring tailoring = cvTailor.tailor(job.getTitle(), job.getCompany(),
                            job.getDescription(), review.missing());
                    job.setCvSummary(tailoring == null ? null : tailoring.summary());
                    byte[] cv = cvRenderer.render(tailoring, job.getTitle() + " " + job.getDescription());
                    notifier.send(message(job, review, tailoring));
                    notifier.sendDocument(cvFileName(job), cv, "CV: " + job.getTitle());
                    job.markSent();
                }
                repository.save(job);
            } catch (Exception e) {
                log.warn("Could not process {}: {}", job.getUrl(), e.toString());
            }
        }
    }

    private String cvFileName(JobEntity job) {
        String company = job.getCompany() == null ? "" : job.getCompany();
        String tag = (company.isBlank() ? "job" + job.getId() : company).replaceAll("[^A-Za-z0-9]+", "_");
        return cvRenderer.fileNamePrefix() + tag + ".pdf";
    }

    /** The Telegram text (Russian on purpose: it is read by the user). Added skills are flagged so they can be checked. */
    private static String message(JobEntity job, Review review, CvTailoring tailoring) {
        List<String> added = tailoring == null || tailoring.addedSkills() == null ? List.of() : tailoring.addedSkills();
        List<String> missing = CvTailor.remainingMissing(review.missing(), added);
        StringBuilder sb = new StringBuilder();
        sb.append(job.getTitle()).append("\nОценка: ").append(job.getScore()).append("/10\n").append(job.getReason());
        sb.append("\nНе хватает: ").append(missing.isEmpty() ? "-" : String.join(", ", missing));
        if (!added.isEmpty()) {
            sb.append("\nДобавлено ботом в резюме (проверьте, что это правда): ").append(String.join(", ", added));
        }
        sb.append("\n\nCV summary:\n").append(job.getCvSummary() == null
                ? "(адаптация не прошла проверку, CV собрано из мастера)" : job.getCvSummary());
        sb.append("\n\n").append(job.getUrl());
        return sb.toString();
    }
}
