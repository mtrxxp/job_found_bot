package dev.jobbot.source;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jobbot.config.JobsProperties.JustJoinList;
import java.util.List;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;

class JustJoinSourceTest {

    private static final JustJoinList LIST = new JustJoinList("https://x", "Junior", "Warszawa", 1);

    @Test
    void parsesItemListFromJsonLd() {
        String html = "<html><head><script type=\"application/ld+json\">"
                + "{\"@type\":\"CollectionPage\",\"mainEntity\":{\"@type\":\"ItemList\",\"itemListElement\":["
                + "{\"url\":\"https://justjoin.it/job-offer/a\",\"name\":\"Junior Java Developer\"},"
                + "{\"url\":\"https://justjoin.it/job-offer/b\",\"name\":\"Java Developer\"}]}}"
                + "</script></head><body></body></html>";
        List<Job> jobs = JustJoinSource.parseList(Jsoup.parse(html), LIST);
        assertEquals(2, jobs.size());
        assertEquals("Junior", jobs.get(0).level());
        assertEquals("Warszawa", jobs.get(1).location());
    }

    @Test
    void appliesJobPosting() throws Exception {
        var posting = new ObjectMapper().readTree("{\"@type\":\"JobPosting\","
                + "\"description\":\"<p>Spring <b>Boot</b> and Docker</p>\","
                + "\"hiringOrganization\":{\"name\":\"BNP\"},"
                + "\"jobLocation\":{\"address\":{\"addressLocality\":\"Warszawa\"}}}");
        Job base = new Job("justjoin", "https://x/a", "Junior Java Developer", null, null, "Junior", "Warszawa");
        Job full = JustJoinSource.applyPosting(base, posting);
        assertEquals("BNP", full.company());
        assertTrue(full.description().contains("Spring Boot and Docker"));
        assertEquals("Junior", full.level());
    }
}
