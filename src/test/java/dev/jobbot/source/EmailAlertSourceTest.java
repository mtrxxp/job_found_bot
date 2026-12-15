package dev.jobbot.source;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.jobbot.config.JobsProperties.Alert;
import java.util.List;
import org.junit.jupiter.api.Test;

class EmailAlertSourceTest {

    private static final Alert ALERT = new Alert("pracuj", "pracuj.pl",
            "https?://(?:www\\.|it\\.)?pracuj\\.pl/praca/[^\\s\"'<>?#&]+");

    @Test
    void extractsOffersWithTitleAndSurroundingText() {
        String html = "<html><body>"
                + "<table><tr><td><a href=\"https://www.pracuj.pl/praca/junior-java-developer-warszawa,oferta,1004?s=abc\">"
                + "Junior Java Developer</a><br/>Acme Sp. z o.o.<br/>Warszawa, Mokotów<br/>8 000 - 10 000 zł</td></tr></table>"
                + "<a href=\"https://www.pracuj.pl/praca/junior-java-developer-warszawa,oferta,1004\">Zobacz</a>"
                + "<a href=\"https://www.pracuj.pl/profil\">Twój profil</a>"
                + "</body></html>";
        List<Job> jobs = EmailAlertSource.parse(html, ALERT);
        assertEquals(1, jobs.size());
        Job job = jobs.get(0);
        assertEquals("https://www.pracuj.pl/praca/junior-java-developer-warszawa,oferta,1004", job.url());
        assertEquals("Junior Java Developer", job.title());
        assertTrue(job.description().contains("Warszawa"));
    }

    @Test
    void findsLinkInsideTrackingRedirect() {
        String target = java.net.URLEncoder.encode(
                "https://it.pracuj.pl/praca/mlodszy-programista-java-warszawa,oferta,2002", java.nio.charset.StandardCharsets.UTF_8);
        String html = "<a href=\"https://click.example.com/r?u=" + target + "&x=1\">Młodszy programista Java</a>";
        List<Job> jobs = EmailAlertSource.parse(html, ALERT);
        assertEquals(1, jobs.size());
        assertEquals("https://it.pracuj.pl/praca/mlodszy-programista-java-warszawa,oferta,2002", jobs.get(0).url());
    }

    @Test
    void linkSummaryShowsOnlyHostAndPathStart() {
        var summary = EmailAlertSource.linkSummary(
                "<a href=\"https://click.wysylka.pracuj.pl/track/abc123/def?email=me%40x.com&token=SECRET\">x</a>"
                        + "<a href=\"mailto:a@b.c\">m</a>");
        assertEquals(1, summary.size());
        String only = summary.iterator().next();
        assertTrue(only.startsWith("click.wysylka.pracuj.pl/track/abc123"));
        assertTrue(!only.contains("SECRET") && !only.contains("@"));
    }
}
