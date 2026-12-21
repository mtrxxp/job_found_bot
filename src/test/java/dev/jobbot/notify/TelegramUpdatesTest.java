package dev.jobbot.notify;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.jobbot.config.TelegramProperties;
import dev.jobbot.storage.JobEntity;
import dev.jobbot.storage.JobRepository;
import dev.jobbot.storage.JobRow;
import dev.jobbot.storage.JobStatus;
import dev.jobbot.storage.Stage;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The bot against a fake Telegram API: buttons change the stage, /stats answers, strangers are ignored. */
class TelegramUpdatesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<String> calls = new CopyOnWriteArrayList<>();
    private final List<JsonNode> bodies = new CopyOnWriteArrayList<>();
    private volatile String updatesAnswer = "{\"ok\":true,\"result\":[]}";
    private HttpServer server;
    private JobRepository repository;
    private TelegramUpdates updates;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String query = exchange.getRequestURI().getRawQuery();
            calls.add(path.replaceFirst("^/bot[^/]+", "") + (query == null ? "" : "?" + URLDecoder.decode(query, StandardCharsets.UTF_8)));
            byte[] in = exchange.getRequestBody().readAllBytes();
            if (in.length > 0) {
                bodies.add(JSON.readTree(in));
            }
            // like the real API: an update is delivered once, the next call (with a higher offset) gets nothing
            String answer = path.endsWith("/getUpdates") ? updatesAnswer : "{\"ok\":true,\"result\":true}";
            if (path.endsWith("/getUpdates")) {
                updatesAnswer = "{\"ok\":true,\"result\":[]}";
            }
            byte[] out = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
        TelegramProperties props = new TelegramProperties("TOKEN", "42");
        TelegramNotifier notifier = new TelegramNotifier(props, "http://127.0.0.1:" + server.getAddress().getPort());
        repository = mock(JobRepository.class);
        updates = new TelegramUpdates(notifier, props, repository);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static JobEntity job() {
        return new JobEntity("https://x/1", "Java Dev", "Acme", "justjoin", "text");
    }

    private static String callback(long updateId, String chat, String data) {
        return "{\"update_id\":" + updateId + ",\"callback_query\":{\"id\":\"cb" + updateId + "\",\"data\":\"" + data
                + "\",\"message\":{\"message_id\":7,\"chat\":{\"id\":" + chat + "}}}}";
    }

    @Test
    void aButtonPressSavesTheStageAndMarksTheButton() {
        JobEntity job = job();
        when(repository.findById(5L)).thenReturn(Optional.of(job));
        updatesAnswer = "{\"ok\":true,\"result\":[" + callback(100, "42", "st:5:a") + "]}";

        updates.poll();

        assertEquals(Stage.APPLIED, job.getStage());
        verify(repository).save(job);
        assertTrue(calls.contains("/answerCallbackQuery"), calls.toString());
        assertTrue(calls.contains("/editMessageReplyMarkup"), calls.toString());
        JsonNode edit = bodies.stream().filter(b -> b.has("reply_markup")).findFirst().orElseThrow();
        assertTrue(edit.toString().contains("● ✅ Откликнулся"), edit.toString());
        // the next poll confirms the handled update
        updatesAnswer = "{\"ok\":true,\"result\":[]}";
        updates.poll();
        assertTrue(calls.stream().anyMatch(c -> c.startsWith("/getUpdates?offset=101")), calls.toString());
    }

    @Test
    void pressingTheSameButtonAgainClearsTheStage() {
        JobEntity job = job();
        job.setStage(Stage.APPLIED);
        when(repository.findById(5L)).thenReturn(Optional.of(job));
        updatesAnswer = "{\"ok\":true,\"result\":[" + callback(100, "42", "st:5:a") + "]}";

        updates.poll();

        assertNull(job.getStage());
    }

    @Test
    void aStrangerCannotChangeAnything() {
        updatesAnswer = "{\"ok\":true,\"result\":[" + callback(100, "999", "st:5:a") + ","
                + "{\"update_id\":101,\"message\":{\"chat\":{\"id\":999},\"text\":\"/stats\"}}]}";

        updates.poll();

        verify(repository, never()).save(any());
        verify(repository, never()).statsRows();
        assertTrue(calls.stream().noneMatch(c -> c.startsWith("/sendMessage")), calls.toString());
    }

    @Test
    void statsCommandSendsTheStatistics() {
        when(repository.statsRows()).thenReturn(List.of(
                new JobRow(JobStatus.SENT, "APPLIED", 9, "justjoin", "React", Instant.now())));
        updatesAnswer = "{\"ok\":true,\"result\":[{\"update_id\":1,\"message\":{\"chat\":{\"id\":42},\"text\":\"/stats@my_bot\"}}]}";

        updates.poll();

        JsonNode sent = bodies.stream().filter(b -> b.has("text")).findFirst().orElseThrow();
        assertTrue(sent.path("text").asText().contains("📊 Статистика"), sent.toString());
        assertTrue(sent.path("text").asText().contains("• откликнулись: 1"), sent.toString());
    }

    @Test
    void getUpdatesAsksOnlyForButtonsAndMessages() {
        updates.poll();
        assertTrue(calls.stream().anyMatch(c -> c.contains("allowed_updates=[\"callback_query\",\"message\"]")), calls.toString());
    }

    @Test
    void sentVacancyMessageCarriesTheButtons() throws Exception {
        TelegramProperties props = new TelegramProperties("TOKEN", "42");
        new TelegramNotifier(props, "http://127.0.0.1:" + server.getAddress().getPort()).send("Vacancy", 5L);

        JsonNode body = bodies.get(0);
        assertEquals("42", body.path("chat_id").asText());
        assertEquals("st:5:a", body.path("reply_markup").path("inline_keyboard").get(0).get(0).path("callback_data").asText());
        assertEquals(5, body.path("reply_markup").path("inline_keyboard").findValues("callback_data").size());
    }
}
