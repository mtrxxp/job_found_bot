package dev.jobbot.source;

import java.io.IOException;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

/** Loads HTML pages with a polite pause between requests. */
final class PageFetcher {

    static final String USER_AGENT = "job-bot/0.1 (personal job search)";
    private static final long PAUSE_MS = 800;

    private PageFetcher() {}

    static Document get(String url) throws IOException {
        pause();
        return Jsoup.connect(url).userAgent(USER_AGENT).timeout(30_000).get();
    }

    static void pause() {
        try {
            Thread.sleep(PAUSE_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
