package dev.jobbot.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("jobs")
public record JobsProperties(String cron, int minScore, int llmTimeoutMinutes,
                             List<RssSource> rssSources, List<JustJoinList> justjoin,
                             Jooble jooble, Email email, Filter filter) {

    public JobsProperties {
        rssSources = rssSources == null ? List.of() : rssSources;
        justjoin = justjoin == null ? List.of() : justjoin;
    }

    public record RssSource(String name, String url) {}

    /** A JustJoin list page; level and location are known from the filters in the URL. */
    public record JustJoinList(String url, String level, String location, Integer maxPages) {}

    /** Jooble API: enabled when an apiKey is set and there are queries. */
    public record Jooble(String apiKey, List<JoobleQuery> queries) {

        public boolean configured() {
            return apiKey != null && !apiKey.isBlank() && queries != null && !queries.isEmpty();
        }
    }

    public record JoobleQuery(String keywords, String location, Integer pages) {}

    /**
     * Job-alert e-mails (Pracuj.pl, LinkedIn) read over IMAP from your own mailbox.
     * The sites themselves are not fetched. Enabled when host, username and password are set.
     */
    public record Email(String host, Integer port, String username, String password,
                        String folder, Integer maxAgeDays, List<Alert> alerts) {

        public boolean configured() {
            return host != null && !host.isBlank() && username != null && !username.isBlank()
                    && password != null && !password.isBlank() && alerts != null && !alerts.isEmpty();
        }
    }

    /** Which e-mails to read: from is part of the sender address, linkPattern is a regex for the vacancy link. */
    public record Alert(String name, String from, String linkPattern) {}

    public record Filter(
            List<String> requiredTech,
            List<String> requiredLevel,
            List<String> acceptedTitles,
            List<String> excludedLevel,
            List<String> locations) {}
}
