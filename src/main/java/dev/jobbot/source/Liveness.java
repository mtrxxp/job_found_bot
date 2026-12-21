package dev.jobbot.source;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import org.jsoup.Connection;
import org.jsoup.Jsoup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Checks that a vacancy page is still open before a long model run is spent on it. Evidence only: HTTP 404/410 or a closure
 * notice in the page. Any doubt (errors, login walls, other statuses) counts as open. Only the hosts listed in
 * {@code jobs.liveness-hosts} are requested: the bot does not fetch pages of services that it reads only through e-mail alerts.
 */
@Component
public class Liveness {

    private static final Logger log = LoggerFactory.getLogger(Liveness.class);

    private static final Pattern CLOSED = Pattern.compile(
            "no longer available|no longer accepting|is no longer open|offer (?:has )?expired|job (?:has )?expired|position has been filled|"
                    + "oferta (?:juz )?wygasla|oferta jest nieaktualna|oferta nieaktualna|ogloszenie (?:juz )?wygaslo|ogloszenie jest nieaktualne|"
                    + "oferta nie jest juz dostepna|oferta zostala zamknieta|rekrutacja zakonczona",
            Pattern.CASE_INSENSITIVE);

    private final List<String> hosts;

    public Liveness(@Value("${jobs.liveness-hosts:nofluffjobs.com,justjoin.it}") String[] hosts) {
        this.hosts = Arrays.stream(hosts).map(h -> h.strip().toLowerCase()).filter(h -> !h.isEmpty()).toList();
    }

    /** True only with evidence that the vacancy is closed. */
    public boolean isClosed(String url) {
        if (!checked(url)) {
            return false;
        }
        try {
            PageFetcher.pause();
            Connection.Response response = Jsoup.connect(url).userAgent(PageFetcher.USER_AGENT).timeout(30_000)
                    .ignoreHttpErrors(true).followRedirects(true).execute();
            if (response.statusCode() == 404 || response.statusCode() == 410) {
                return true;
            }
            if (response.statusCode() == 200) {
                String text = java.text.Normalizer.normalize(Jsoup.parse(response.body()).text(), java.text.Normalizer.Form.NFD)
                        .replaceAll("\\p{M}", "").replace('ł', 'l');
                return CLOSED.matcher(text).find();
            }
        } catch (Exception e) {
            log.debug("Could not check {}: {}", url, e.toString());
        }
        return false;
    }

    boolean checked(String url) {
        try {
            String host = URI.create(url).getHost();
            if (host == null) {
                return false;
            }
            String h = host.toLowerCase();
            return hosts.stream().anyMatch(allowed -> h.equals(allowed) || h.endsWith("." + allowed));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
