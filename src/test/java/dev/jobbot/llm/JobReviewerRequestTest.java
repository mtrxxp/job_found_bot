package dev.jobbot.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.jobbot.cv.MasterResume;
import dev.jobbot.cv.MasterResume.Education;
import dev.jobbot.cv.MasterResume.Experience;
import dev.jobbot.cv.MasterResume.SkillGroup;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;

/**
 * Talks to a fake Ollama and checks the request the bot really sends: the think flag is explicit and the length of
 * thinking plus answer is capped, so a runaway generation cannot block the run.
 */
class JobReviewerRequestTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void sendsThinkFalseJsonFormatAndAnswerLimit() throws Exception {
        JsonNode request = send(null);
        assertEquals(false, request.get("think").asBoolean(true), "thinking must be switched off");
        assertEquals(600, request.path("options").path("num_predict").asInt());
    }

    @Test
    void thinkingCanBeSwitchedOnWithALargerLimit() throws Exception {
        JsonNode request = send(true);
        assertEquals(true, request.get("think").asBoolean(false), "thinking is on when asked for");
        assertEquals(3500, request.path("options").path("num_predict").asInt());
        assertEquals(12288, request.path("options").path("num_ctx").asInt(), "default 4096 would cut thinking off");
    }

    private JsonNode send(Boolean thinking) throws Exception {
        AtomicReference<String> body = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String content = "{\\\"score\\\":8,\\\"reason\\\":\\\"fits\\\",\\\"missing\\\":[],\\\"cvSummary\\\":\\\"\\\"}";
            byte[] response = ("{\"model\":\"qwen3:8b\",\"created_at\":\"2026-12-15T00:00:00Z\","
                    + "\"message\":{\"role\":\"assistant\",\"content\":\"" + content + "\"},\"done\":true}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        try {
            OllamaApi api = OllamaApi.builder().baseUrl("http://127.0.0.1:" + server.getAddress().getPort()).build();
            OllamaChatModel model = OllamaChatModel.builder().ollamaApi(api)
                    .defaultOptions(OllamaChatOptions.builder().model("qwen3:8b").build()).build();
            MasterResume master = new MasterResume("Jane Doe", "Junior Java Developer", "Warsaw", "Summary",
                    List.of(new SkillGroup("Backend", List.of("Java"))),
                    List.of(new Experience("Dev", "Acme", "2025", List.of("Built APIs."))),
                    List.of(new Education("BSc", "Uni", "2024")), "English", "consent");

            JobReviewer reviewer = new JobReviewer(ChatClient.builder(model), master);
            if (thinking != null) {
                reviewer.setThinking(thinking);
            }
            Review review = reviewer.review("Junior Java Developer", "Acme", "Spring Boot, PostgreSQL");

            assertEquals(8, review.score());
            JsonNode request = JSON.readTree(body.get());
            assertTrue(request.has("think"), "request must carry the think field");
            assertEquals("json", request.path("format").asText());
            assertEquals("qwen3:8b", request.path("model").asText());
            assertEquals(false, request.path("stream").asBoolean(true));
            return request;
        } finally {
            server.stop(0);
        }
    }
}
