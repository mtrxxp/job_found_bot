package dev.jobbot.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.jobbot.filter.JobFilter;
import dev.jobbot.source.Job;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.io.ClassPathResource;

/** Reads the real application.yml: catches config typos and checks the bilingual filter. */
class ApplicationYmlTest {

    private JobsProperties load() throws Exception {
        MutablePropertySources sources = new MutablePropertySources();
        new YamlPropertySourceLoader().load("app", new ClassPathResource("application.yml")).forEach(sources::addLast);
        return new Binder(ConfigurationPropertySources.from(sources),
                new org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver(sources))
                .bind("jobs", JobsProperties.class).get();
    }

    private static Job job(String title, String text) {
        return new Job("t", "https://x/" + title.hashCode(), title, "Acme", text);
    }

    @Test
    void realConfigFiltersEnglishAndPolish() throws Exception {
        JobFilter filter = new JobFilter(load());
        assertTrue(filter.accept(job("Junior Java Developer", "Warsaw")));
        assertTrue(filter.accept(job("Młodszy Programista Java", "Warszawa, praca hybrydowa")));
        assertTrue(filter.accept(job("Mlodszy programista Java", "praca w Warszawie")));
        assertTrue(filter.accept(job("Programista Java", "praca zdalna")));
        assertTrue(filter.accept(job("Java Intern / Praktykant", "Remote")));
        assertFalse(filter.accept(job("Starszy programista Java", "Warszawa")));
        assertFalse(filter.accept(job("Senior Java Developer", "Warsaw")));
        assertFalse(filter.accept(job("Młodszy programista Java", "Kraków")));
        assertFalse(filter.accept(job("Młodszy programista JavaScript", "Warszawa")));
    }

    @Test
    void pracujLinkPatternCompilesAndMatchesOfferUrls() throws Exception {
        JobsProperties props = load();
        assertEquals("pracuj", props.email().alerts().get(0).name());
        Pattern p = Pattern.compile(props.email().alerts().get(0).linkPattern());
        assertTrue(p.matcher("https://www.pracuj.pl/praca/junior-java-developer-warszawa,oferta,1004?s=x").find());
        assertFalse(p.matcher("https://www.pracuj.pl/profil").find());
    }

    @Test
    void emailSourceIsOffUntilCredentialsAreSet() {
        var alerts = List.of(new JobsProperties.Alert("pracuj", "pracuj.pl", "x"));
        assertFalse(new JobsProperties.Email("imap.gmail.com", 993, "", "", "INBOX", 3, alerts).configured());
        assertFalse(new JobsProperties.Email("imap.gmail.com", 993, "me@x", "", "INBOX", 3, alerts).configured());
        assertTrue(new JobsProperties.Email("imap.gmail.com", 993, "me@x", "pw", "INBOX", 3, alerts).configured());
    }

    @Test
    void linkedinAlertPatternMatchesJobViewLinks() throws Exception {
        var alert = load().email().alerts().stream().filter(a -> a.name().equals("linkedin")).findFirst().orElseThrow();
        Pattern p = Pattern.compile(alert.linkPattern());
        assertTrue(p.matcher("https://www.linkedin.com/comm/jobs/view/4012345678?trackingId=abc&refId=x").find());
        assertTrue(p.matcher("https://pl.linkedin.com/jobs/view/4012345678").find());
        assertFalse(p.matcher("https://www.linkedin.com/in/someone").find());
        assertEquals("https://www.linkedin.com/comm/jobs/view/4012345678",
                p.matcher("https://www.linkedin.com/comm/jobs/view/4012345678?trackingId=abc").results().findFirst().get().group());
    }

    @Test
    void pracujIsOnlyReachedThroughEmailAlerts() throws Exception {
        String yml = new String(new ClassPathResource("application.yml").getInputStream().readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        assertFalse(yml.lines().anyMatch(l -> l.matches("\\s*pracuj:\\s*")),
                "direct Pracuj.pl fetching is not supported: only e-mail alerts (the email block)");
    }

    @Test
    void runsDailyAtSixPmWarsawTime() throws Exception {
        var cron = org.springframework.scheduling.support.CronExpression.parse(load().cron());
        var after = java.time.ZonedDateTime.of(2026, 12, 15, 10, 0, 0, 0, java.time.ZoneId.of("Europe/Warsaw"));
        assertEquals(java.time.ZonedDateTime.of(2026, 12, 15, 18, 0, 0, 0, java.time.ZoneId.of("Europe/Warsaw")), cron.next(after));
        assertEquals(java.time.ZonedDateTime.of(2026, 12, 16, 18, 0, 0, 0, java.time.ZoneId.of("Europe/Warsaw")),
                cron.next(java.time.ZonedDateTime.of(2026, 12, 15, 18, 0, 0, 0, java.time.ZoneId.of("Europe/Warsaw"))));
    }

    @Test
    void exampleMasterResumeIsValid() throws Exception {
        var sources = new MutablePropertySources();
        new YamlPropertySourceLoader()
                .load("example", new org.springframework.core.io.FileSystemResource("data/master-resume.example.yml"))
                .forEach(sources::addLast);
        var resume = new Binder(ConfigurationPropertySources.from(sources))
                .bind("resume", dev.jobbot.cv.MasterResume.class).get();
        assertTrue(resume.skills().size() >= 3);
        assertTrue(resume.experience().stream().allMatch(e -> !e.bullets().isEmpty()));
        assertFalse(resume.summary().isBlank());
    }
}
