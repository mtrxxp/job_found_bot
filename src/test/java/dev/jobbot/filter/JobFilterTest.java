package dev.jobbot.filter;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.jobbot.config.JobsProperties;
import dev.jobbot.source.Job;
import java.util.List;
import org.junit.jupiter.api.Test;

class JobFilterTest {

    private final JobFilter filter = new JobFilter(new JobsProperties("0 0 18 * * *", 6, 10, List.of(), List.of(), null, null,
            new JobsProperties.Filter(
                    List.of("java"),
                    List.of("junior", "trainee", "młodszy", "stażysta"),
                    List.of("java developer", "programista java"),
                    List.of("senior", "lead", "starszy"),
                    List.of("warsaw", "warszawa", "warszawie", "remote", "zdalnie"))));

    private Job job(String title, String description) {
        return new Job("test", "https://example.com/" + title.hashCode(), title, "Acme", description);
    }

    private Job job(String title, String description, String level, String location) {
        return new Job("test", "https://example.com/" + title.hashCode(), title, "Acme", description,
                level, location);
    }

    @Test
    void acceptsJuniorJavaInWarsaw() {
        assertTrue(filter.accept(job("Junior Java Developer", "Warsaw, hybrid")));
    }

    @Test
    void acceptsPlainJavaDeveloperByTitle() {
        assertTrue(filter.accept(job("Java Developer @ Acme", "Warsaw")));
    }

    @Test
    void rejectsSenior() {
        assertFalse(filter.accept(job("Senior Java Developer", "Warsaw, junior friendly")));
    }

    @Test
    void rejectsJavascript() {
        assertFalse(filter.accept(job("Junior JavaScript Developer", "Warsaw")));
    }

    @Test
    void rejectsOtherCity() {
        assertFalse(filter.accept(job("Junior Java Developer", "Gdansk, onsite")));
    }

    @Test
    void knownMidLevelOverridesJavaDeveloperTitle() {
        assertFalse(filter.accept(job("Java Developer", "Java, Spring", "Mid", "Warszawa")));
    }

    @Test
    void knownJuniorLevelAcceptsJavaDeveloperTitle() {
        assertTrue(filter.accept(job("Java Developer / Support Engineer", "Java", "Junior", "Warszawa")));
    }

    @Test
    void acceptsPolishJuniorTitlesWithAndWithoutDiacritics() {
        assertTrue(filter.accept(job("Młodszy programista Java", "Warszawa, praca hybrydowa")));
        assertTrue(filter.accept(job("Mlodszy Programista Java", "Praca w Warszawie")));
        assertTrue(filter.accept(job("Stażysta Java Developer", "Praca zdalnie")));
    }

    @Test
    void acceptsPolishProgramistaJavaTitle() {
        assertTrue(filter.accept(job("Programista Java", "Warszawa")));
    }

    @Test
    void rejectsPolishSenior() {
        assertFalse(filter.accept(job("Starszy programista Java", "Warszawa, młodszy zespół")));
    }

    @Test
    void rejectsPolishPostingFromOtherCity() {
        assertFalse(filter.accept(job("Młodszy programista Java", "Kraków, praca stacjonarna")));
    }
}
