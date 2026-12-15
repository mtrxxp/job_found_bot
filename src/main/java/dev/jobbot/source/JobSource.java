package dev.jobbot.source;

import java.util.List;

public interface JobSource {

    String name();

    /** The list of vacancies (fast, without the full text). */
    List<Job> fetch() throws Exception;

    /**
     * Adds the full text, level and city from the vacancy page.
     * Called only for new vacancies that passed the first filter. On an error it returns the vacancy unchanged.
     */
    default Job enrich(Job job) {
        return job;
    }
}
