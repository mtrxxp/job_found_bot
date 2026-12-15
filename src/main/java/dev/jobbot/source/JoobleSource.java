package dev.jobbot.source;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jobbot.config.JobsProperties.Jooble;
import dev.jobbot.config.JobsProperties.JoobleQuery;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jsoup.Jsoup;

/**
 * Jooble through the official API (needs a key in JOOBLE_API_KEY). It is an aggregator: the response has a title, company,
 * city, a short snippet and a link, with no full text and no level. The key is part of the request URL,
 * so the URL is never put into error messages.
 */
public class JoobleSource implements JobSource {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();

    private final Jooble config;

    public JoobleSource(Jooble config) {
        this.config = config;
    }

    @Override
    public String name() {
        return "jooble";
    }

    @Override
    public List<Job> fetch() throws Exception {
        List<Job> result = new ArrayList<>();
        for (JoobleQuery q : config.queries()) {
            int pages = q.pages() == null || q.pages() < 1 ? 1 : q.pages();
            for (int page = 1; page <= pages; page++) {
                List<Job> jobs = parse(search(q, page));
                result.addAll(jobs);
                if (jobs.isEmpty()) {
                    break;
                }
                PageFetcher.pause();
            }
        }
        return result;
    }

    private JsonNode search(JoobleQuery q, int page) throws Exception {
        String body = JSON.writeValueAsString(Map.of(
                "keywords", q.keywords(), "location", q.location() == null ? "" : q.location(),
                "page", String.valueOf(page)));
        HttpRequest request = HttpRequest.newBuilder(URI.create("https://jooble.org/api/" + config.apiKey()))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .header("User-Agent", PageFetcher.USER_AGENT)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("Jooble API: HTTP " + response.statusCode());
        }
        return JSON.readTree(response.body());
    }

    static List<Job> parse(JsonNode response) {
        List<Job> jobs = new ArrayList<>();
        for (JsonNode j : response.path("jobs")) {
            String url = j.path("link").asText("");
            String title = Jsoup.parse(j.path("title").asText("")).text();
            if (url.isBlank() || title.isBlank()) {
                continue;
            }
            String snippet = Jsoup.parse(j.path("snippet").asText("")).text();
            String salary = j.path("salary").asText("");
            jobs.add(new Job("jooble", url, title, blankToNull(j.path("company").asText("")),
                    (snippet + " " + salary + " " + j.path("source").asText("")).strip(),
                    null, blankToNull(j.path("location").asText(""))));
        }
        return jobs;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
