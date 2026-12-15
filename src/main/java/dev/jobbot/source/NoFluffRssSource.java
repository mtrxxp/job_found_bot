package dev.jobbot.source;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** NoFluffJobs: the list comes from RSS; text, technologies and level come from the vacancy page (rendered on the server). */
public class NoFluffRssSource extends RssJobSource {

    private static final Logger log = LoggerFactory.getLogger(NoFluffRssSource.class);

    public NoFluffRssSource(String name, String url) {
        super(name, url);
    }

    @Override
    public Job enrich(Job job) {
        try {
            Document doc = PageFetcher.get(job.url());
            Element details = doc.selectFirst("nfj-posting-details");
            if (details == null) {
                return job;
            }
            Element level = details.selectFirst("common-posting-seniority");
            details.select("nfj-posting-similar, nfj-posting-recommend, nfj-posting-buttons, script, style").remove();
            String text = details.text();
            if (text.length() > 8000) {
                text = text.substring(0, 8000);
            }
            return job.withDetails(null, text, level == null ? null : level.text().trim(), null);
        } catch (Exception e) {
            log.warn("Could not load page {}: {}", job.url(), e.toString());
            return job;
        }
    }
}
