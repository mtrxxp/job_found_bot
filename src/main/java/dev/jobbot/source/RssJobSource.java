package dev.jobbot.source;

import com.rometools.rome.feed.synd.SyndEntry;
import com.rometools.rome.feed.synd.SyndFeed;
import com.rometools.rome.io.SyndFeedInput;
import com.rometools.rome.io.XmlReader;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** A generic RSS source (NoFluffJobs or any other; the address comes from application.yml). */
public class RssJobSource implements JobSource {

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private final String name;
    private final String url;

    public RssJobSource(String name, String url) {
        this.name = name;
        this.url = url;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public List<Job> fetch() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("User-Agent", "job-bot/0.1 (personal job search)")
                .GET()
                .build();
        HttpResponse<InputStream> response = HTTP.send(request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("HTTP " + response.statusCode() + " from " + url);
        }
        try (InputStream body = response.body(); XmlReader reader = new XmlReader(body)) {
            SyndFeed feed = new SyndFeedInput().build(reader);
            List<Job> jobs = new ArrayList<>();
            for (SyndEntry entry : feed.getEntries()) {
                if (entry.getLink() == null || entry.getTitle() == null) {
                    continue;
                }
                String description = entry.getDescription() == null ? "" : entry.getDescription().getValue();
                jobs.add(new Job(name, entry.getLink(), entry.getTitle(), companyOf(entry), description));
            }
            return jobs;
        }
    }

    /** In a NoFluffJobs title the company follows " @ ". */
    private static String companyOf(SyndEntry entry) {
        if (entry.getAuthor() != null && !entry.getAuthor().isBlank()) {
            return entry.getAuthor();
        }
        String title = entry.getTitle();
        int at = title.lastIndexOf(" @ ");
        return at >= 0 ? title.substring(at + 3).trim() : null;
    }
}
