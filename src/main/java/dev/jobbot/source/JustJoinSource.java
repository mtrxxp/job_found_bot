package dev.jobbot.source;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jobbot.config.JobsProperties.JustJoinList;
import java.util.ArrayList;
import java.util.List;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * JustJoin.it without a browser: list and vacancy pages are rendered on the server and contain JSON-LD
 * (ItemList on the list page, JobPosting on the vacancy page). api.justjoin.it is disallowed in robots.txt and is not used.
 */
public class JustJoinSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(JustJoinSource.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int PAGE_SIZE = 50;

    private final List<JustJoinList> lists;

    public JustJoinSource(List<JustJoinList> lists) {
        this.lists = lists;
    }

    @Override
    public String name() {
        return "justjoin";
    }

    @Override
    public List<Job> fetch() throws Exception {
        List<Job> result = new ArrayList<>();
        for (JustJoinList list : lists) {
            int maxPages = list.maxPages() == null || list.maxPages() < 1 ? 1 : list.maxPages();
            for (int page = 1; page <= maxPages; page++) {
                String url = list.url() + (list.url().contains("?") ? "&" : "?") + "page=" + page;
                List<Job> jobs = parseList(PageFetcher.get(url), list);
                result.addAll(jobs);
                if (jobs.size() < PAGE_SIZE) {
                    break;
                }
            }
        }
        return result;
    }

    static List<Job> parseList(Document doc, JustJoinList list) {
        List<Job> jobs = new ArrayList<>();
        for (JsonNode node : jsonLd(doc)) {
            for (JsonNode item : node.path("mainEntity").path("itemListElement")) {
                String url = item.path("url").asText("");
                String title = item.path("name").asText("");
                if (!url.isBlank() && !title.isBlank()) {
                    jobs.add(new Job("justjoin", url, title, null, null, list.level(), list.location()));
                }
            }
        }
        return jobs;
    }

    @Override
    public Job enrich(Job job) {
        try {
            Document doc = PageFetcher.get(job.url());
            for (JsonNode node : jsonLd(doc)) {
                if ("JobPosting".equals(node.path("@type").asText())) {
                    return applyPosting(job, node);
                }
            }
        } catch (Exception e) {
            log.warn("Could not load page {}: {}", job.url(), e.toString());
        }
        return job;
    }

    static Job applyPosting(Job job, JsonNode posting) {
        String html = posting.path("description").asText("");
        String text = Jsoup.parse(html).text();
        if (text.length() > 8000) {
            text = text.substring(0, 8000);
        }
        text = (text + salaryLine(posting.path("baseSalary"))).strip();
        String company = posting.path("hiringOrganization").path("name").asText(null);
        JsonNode place = posting.path("jobLocation");
        if (place.isArray() && !place.isEmpty()) {
            place = place.get(0);
        }
        String locality = place.path("address").path("addressLocality").asText(null);
        String base = job.location() == null ? "" : job.location();
        String location = locality == null || locality.equalsIgnoreCase(base) ? base : (base + " " + locality).trim();
        return job.withDetails(company, text, null, location);
    }

    /** " Salary: 20000 - 25000 PLN / month" from the schema.org baseSalary, or an empty string. */
    static String salaryLine(JsonNode salary) {
        JsonNode value = salary.path("value");
        if (!value.has("minValue") || !value.has("maxValue")) {
            return "";
        }
        String unit = value.path("unitText").asText("MONTH").toLowerCase();
        return " Salary: " + value.path("minValue").asText() + " - " + value.path("maxValue").asText() + " "
                + salary.path("currency").asText("PLN") + " / " + unit + ".";
    }

    private static List<JsonNode> jsonLd(Document doc) {
        List<JsonNode> nodes = new ArrayList<>();
        for (Element script : doc.select("script[type=application/ld+json]")) {
            try {
                nodes.add(JSON.readTree(script.data()));
            } catch (Exception ignored) {
                // a foreign or broken block is skipped
            }
        }
        return nodes;
    }
}
