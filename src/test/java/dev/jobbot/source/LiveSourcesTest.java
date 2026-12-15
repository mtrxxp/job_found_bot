package dev.jobbot.source;

import dev.jobbot.config.JobsProperties;
import dev.jobbot.config.JobsProperties.JustJoinList;
import dev.jobbot.filter.JobFilter;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Live source check: mvn test -Dlive=true -Dtest=LiveSourcesTest. No DB, Telegram or LLM. */
@EnabledIfSystemProperty(named = "live", matches = "true")
class LiveSourcesTest {

    private final JobFilter filter = new JobFilter(loadConfig());

    private static JobsProperties loadConfig() {
        try {
            var sources = new org.springframework.core.env.MutablePropertySources();
            new org.springframework.boot.env.YamlPropertySourceLoader()
                    .load("app", new org.springframework.core.io.ClassPathResource("application.yml"))
                    .forEach(sources::addLast);
            return new org.springframework.boot.context.properties.bind.Binder(
                    org.springframework.boot.context.properties.source.ConfigurationPropertySources.from(sources),
                    new org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver(sources))
                    .bind("jobs", JobsProperties.class).get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void check(JobSource source, int enrichLimit) throws Exception {
        List<Job> all = source.fetch();
        List<Job> first = all.stream().filter(filter::accept).toList();
        System.out.println("### " + source.name() + ": fetched " + all.size() + ", after the first filter " + first.size());
        int accepted = 0;
        for (Job j : first.stream().limit(enrichLimit).toList()) {
            Job full = source.enrich(j);
            boolean ok = filter.accept(full);
            if (ok) {
                accepted++;
            }
            int len = full.description() == null ? 0 : full.description().length();
            System.out.println("  " + (ok ? "OK  " : "DROP") + " | " + full.title() + " | company=" + full.company()
                    + " | level=" + full.level() + " | loc=" + full.location() + " | text=" + len);
        }
        System.out.println("  accepted after the page check: " + accepted + " of " + Math.min(enrichLimit, first.size()));
    }

    @Test
    void justJoin() throws Exception {
        check(new JustJoinSource(List.of(
                new JustJoinList("https://justjoin.it/job-offers/warszawa/java?experience-level=junior", "Junior", "Warszawa", 1),
                new JustJoinList("https://justjoin.it/job-offers/remote/java?experience-level=junior", "Junior", "Remote", 1))), 4);
    }

    @Test
    void noFluff() throws Exception {
        check(new NoFluffRssSource("nofluffjobs", "https://nofluffjobs.com/rss"), 6);
    }


    @Test
    void jooble() throws Exception {
        var queries = loadConfig().jooble().queries();
        check(new JoobleSource(new JobsProperties.Jooble(System.getenv("JOOBLE_API_KEY"), queries)), 8);
    }
}
