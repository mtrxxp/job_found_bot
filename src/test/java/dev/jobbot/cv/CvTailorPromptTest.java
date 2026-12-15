package dev.jobbot.cv;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.jobbot.cv.MasterResume.Education;
import dev.jobbot.cv.MasterResume.Experience;
import dev.jobbot.cv.MasterResume.SkillGroup;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;

/**
 * Runs {@link CvTailor} against a fake Ollama. Real runs showed that the model copied the summary it was shown as a ready
 * paragraph, so every tailoring was rejected as "almost identical". The prompt now carries facts, not the paragraph.
 */
class CvTailorPromptTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SUMMARY = "Junior Java Backend Developer with 14 months of hands-on experience across 2 backend roles. "
            + "Builds RESTful APIs with Java, Spring Boot and PostgreSQL. Deploys containerized services with Docker to AWS. "
            + "Applies clean code practices.";

    private final MasterResume master = new MasterResume("Jane Doe", "Junior Java Backend Developer", "Warsaw", SUMMARY,
            List.of(new SkillGroup("Backend", List.of("Java", "Spring Boot", "PostgreSQL", "Docker", "AWS"))),
            List.of(new Experience("Developer", "Acme", "2025", List.of("Built APIs with Spring Boot.", "Deployed to AWS with Docker."))),
            List.of(new Education("BSc", "Uni", "2024")), "English", "consent");

    private record Fake(HttpServer server, List<JsonNode> requests) {}

    private Fake fakeOllama(String tailoringJson) throws Exception {
        List<JsonNode> requests = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            requests.add(JSON.readTree(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            byte[] response = JSON.writeValueAsBytes(Map.of("model", "qwen3:8b", "created_at", "2026-12-15T00:00:00Z",
                    "message", Map.of("role", "assistant", "content", tailoringJson), "done", true));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        return new Fake(server, requests);
    }

    private CvTailor tailorFor(Fake fake) throws Exception {
        OllamaApi api = OllamaApi.builder().baseUrl("http://127.0.0.1:" + fake.server().getAddress().getPort()).build();
        OllamaChatModel model = OllamaChatModel.builder().ollamaApi(api)
                .defaultOptions(OllamaChatOptions.builder().model("qwen3:8b").build()).build();
        return new CvTailor(ChatClient.builder(model), master, new TailoringGuard(master));
    }

    private static String userMessage(JsonNode request) {
        for (JsonNode m : request.path("messages")) {
            if ("user".equals(m.path("role").asText())) {
                return m.path("content").asText();
            }
        }
        return "";
    }

    @Test
    void promptCarriesFactsNotTheReadyParagraph() throws Exception {
        List<String> facts = master.summaryFacts();
        assertEquals(4, facts.size());
        String json = JSON.writeValueAsString(Map.of(
                "summary", "Junior Java Backend Developer with 14 months of experience in 2 backend roles. Works with Spring Boot "
                        + "and Docker, the stack named in the posting, and PostgreSQL for persistence. Built APIs and deployed "
                        + "containerized services to AWS.",
                "keySkills", List.of("Spring Boot", "Docker"),
                "experience", List.of(Map.of("bullets", List.of("Built APIs with Spring Boot.", "Deployed to AWS with Docker.")))));
        Fake fake = fakeOllama(json);
        try {
            CvTailoring result = tailorFor(fake).tailor("Junior Java Developer", "Acme", "Spring Boot and Docker", List.of());

            assertNotNull(result, "a genuine rewrite must be accepted");
            assertEquals(List.of("Spring Boot", "Docker"), result.keySkills());
            assertEquals(1, fake.requests().size());
            String user = userMessage(fake.requests().get(0));
            assertFalse(user.contains(SUMMARY), "the ready summary paragraph must not be in the prompt");
            assertTrue(user.contains("CANDIDATE FACTS"));
            assertTrue(user.contains("- Builds RESTful APIs with Java, Spring Boot and PostgreSQL"), "summary sentences are listed as facts");
            assertFalse(fake.requests().get(0).path("think").asBoolean(true), "thinking must be off");
        } finally {
            fake.server().stop(0);
        }
    }

    @Test
    void copyOfTheMasterIsRejectedAndRetriedWithAHint() throws Exception {
        String json = JSON.writeValueAsString(Map.of("summary", SUMMARY, "keySkills", new ArrayList<String>(), "experience", new ArrayList<String>()));
        Fake fake = fakeOllama(json);
        try {
            CvTailoring result = tailorFor(fake).tailor("Junior Java Developer", "Acme", "Spring Boot and Docker", List.of());

            assertNull(result, "a copy of the master must not count as tailoring");
            assertEquals(3, fake.requests().size());
            assertFalse(userMessage(fake.requests().get(0)).contains("previous answer was rejected"));
            assertTrue(userMessage(fake.requests().get(1)).contains("previous answer was rejected"), "the retry carries a hint");
            assertEquals(0.7, fake.requests().get(1).path("options").path("temperature").asDouble(), 0.001);
        } finally {
            fake.server().stop(0);
        }
    }

    private static final String NEW_SUMMARY = "Junior Java Backend Developer with 14 months of experience in 2 backend roles. "
            + "Works with Spring Boot, Docker and PostgreSQL, and brings teamwork and microservices architecture knowledge. "
            + "Built APIs and deployed containerized services to AWS.";

    @Test
    void addedSkillsNamedInThePostingAreKeptAndTheRestIsDropped() throws Exception {
        String json = JSON.writeValueAsString(Map.of(
                "summary", NEW_SUMMARY,
                "keySkills", List.of("Spring Boot", "Teamwork", "Rust"),
                "addedSkills", List.of("Microservices architecture", "Teamwork", "Rust", "Senior engineer", "Java 21", "Docker"),
                "experience", new ArrayList<String>()));
        Fake fake = fakeOllama(json);
        try {
            CvTailoring result = tailorFor(fake).tailor("Junior Java Developer", "Acme",
                    "We use microservices. Teamwork matters.", List.of("Microservices", "Teamwork"));

            assertNotNull(result);
            assertEquals(List.of("Microservices architecture", "Teamwork"), result.addedSkills(),
                    "Rust is not in the posting, 'Senior engineer' and 'Java 21' are hard-blocked, Docker is already in the resume");
            assertEquals(List.of("Spring Boot", "Teamwork"), result.keySkills());
        } finally {
            fake.server().stop(0);
        }
    }

    @Test
    void aSkillOutsideTheDeclaredAdditionsIsStillRejectedInTheSummary() throws Exception {
        String json = JSON.writeValueAsString(Map.of(
                "summary", "Junior Java Backend Developer with 14 months of experience in 2 backend roles. Works with Spring Boot, "
                        + "Docker and Kafka, and PostgreSQL for persistence. Built APIs and deployed containerized services to AWS.",
                "keySkills", new ArrayList<String>(), "addedSkills", new ArrayList<String>(), "experience", new ArrayList<String>()));
        Fake fake = fakeOllama(json);
        try {
            assertNull(tailorFor(fake).tailor("Junior Java Developer", "Acme", "We use Spring Boot.", List.of()));
        } finally {
            fake.server().stop(0);
        }
    }

    @Test
    void remainingMissingDropsWhatWasAdded() {
        assertEquals(List.of("Kafka"), CvTailor.remainingMissing(List.of("Microservices", "Kafka"), List.of("microservices architecture")));
        assertEquals(List.of(), CvTailor.remainingMissing(null, List.of("x")));
    }
}
