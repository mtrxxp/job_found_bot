package dev.jobbot.source;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class LivenessTest {

    private HttpServer server(AtomicInteger hits) throws Exception {
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.createContext("/", exchange -> {
            hits.incrementAndGet();
            String path = exchange.getRequestURI().getPath();
            int status = path.equals("/gone") ? 404 : path.equals("/error") ? 500 : 200;
            String body = path.equals("/expired") ? "<html><body><h1>Ta oferta wygasła</h1></body></html>"
                    : "<html><body>Java Developer, apply now</body></html>";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        s.start();
        return s;
    }

    @Test
    void closedOnlyWithEvidence() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        HttpServer s = server(hits);
        try {
            String base = "http://127.0.0.1:" + s.getAddress().getPort();
            Liveness liveness = new Liveness(new String[] {"127.0.0.1"});
            assertTrue(liveness.isClosed(base + "/gone"), "404");
            assertTrue(liveness.isClosed(base + "/expired"), "closure notice in the page");
            assertFalse(liveness.isClosed(base + "/open"));
            assertFalse(liveness.isClosed(base + "/error"), "a server error is not evidence");
            assertFalse(liveness.isClosed("http://127.0.0.1:1/unreachable"), "an unreachable host is not evidence");
        } finally {
            s.stop(0);
        }
    }

    @Test
    void otherHostsAreNeverOpened() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        HttpServer s = server(hits);
        try {
            Liveness liveness = new Liveness(new String[] {"nofluffjobs.com", "justjoin.it"});
            assertFalse(liveness.isClosed("http://127.0.0.1:" + s.getAddress().getPort() + "/gone"));
            assertFalse(liveness.isClosed("https://www.linkedin.com/comm/jobs/view/1"));
            assertEquals(0, hits.get(), "no request to a host outside the list");
            assertTrue(liveness.checked("https://nofluffjobs.com/job/x"));
            assertTrue(liveness.checked("https://www.justjoin.it/job-offer/x"));
        } finally {
            s.stop(0);
        }
    }
}
