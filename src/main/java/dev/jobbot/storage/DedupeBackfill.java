package dev.jobbot.storage;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Sets the duplicate key on records saved before the key existed. */
@Component
@Profile("!mailcheck")
public class DedupeBackfill implements ApplicationRunner {

    private final JobRepository repository;

    public DedupeBackfill(JobRepository repository) {
        this.repository = repository;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (JobEntity job : repository.findByDedupeKeyIsNull()) {
            job.refreshDedupeKey();
            repository.save(job);
        }
    }
}
