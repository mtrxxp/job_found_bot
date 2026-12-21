package dev.jobbot.cv;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
 * Runs {@link CvTailor} against a fake Ollama. The prompt carries facts, not the ready summary paragraph (the model copied
 * it), and the model's text is used as written.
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
        CvTailor tailor = new CvTailor(ChatClient.builder(model), master);
        tailor.setThinking(false);
        return tailor;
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
                "keySkills", List.of("Spring Boot", "Docker")));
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
    void repeatedSummaryIsRetriedWithAHintAndStillUsedAtTheEnd() throws Exception {
        String json = JSON.writeValueAsString(Map.of("summary", SUMMARY));
        Fake fake = fakeOllama(json);
        try {
            CvTailoring result = tailorFor(fake).tailor("Junior Java Developer", "Acme", "Spring Boot", List.of());

            assertNotNull(result, "a repetitive summary is better than none");
            assertEquals(3, fake.requests().size());
            assertFalse(userMessage(fake.requests().get(0)).contains("too close to an earlier one"));
            assertTrue(userMessage(fake.requests().get(1)).contains("too close to an earlier one"));
        } finally {
            fake.server().stop(0);
        }
    }

    @Test
    void modelTextIsUsedAsWritten() throws Exception {
        String summary = "Shipped a Kafka pipeline for 10 million events as a senior engineer.";
        String json = JSON.writeValueAsString(Map.of("summary", summary,
                "keySkills", List.of("Kafka"),
                "addedSkills", List.of("Kafka", "kafka", "Docker", "Kubernetes", " ")));
        Fake fake = fakeOllama(json);
        try {
            CvTailoring result = tailorFor(fake).tailor("Junior Java Developer", "Acme", "Spring Boot", List.of("Kafka"));

            assertEquals(summary, result.summary());
            assertEquals(List.of("Kafka", "Kubernetes"), result.addedSkills(), "duplicates and resume skills are not additions");
        } finally {
            fake.server().stop(0);
        }
    }

    @Test
    void nextVacancyGetsAnotherOpeningAndSeesEarlierSummaries() throws Exception {
        String summary = "Built a licensing backend in Spring Boot and put it on AWS. Likes payment flows.";
        Fake fake = fakeOllama(JSON.writeValueAsString(Map.of("summary", summary)));
        try {
            CvTailor tailor = tailorFor(fake);
            tailor.tailor("Junior Java Developer", "Acme", "Spring Boot", List.of());
            tailor.tailor("Java Developer", "Other", "Docker", List.of());

            String first = userMessage(fake.requests().get(0));
            String second = userMessage(fake.requests().get(1));
            assertFalse(first.contains(summary));
            assertTrue(second.contains(summary), "earlier summaries are shown so they are not repeated");
            assertNotEquals(opening(first), opening(second));
        } finally {
            fake.server().stop(0);
        }
    }

    @Test
    void templateWordsTriggerARetry() throws Exception {
        Fake fake = fakeOllama(JSON.writeValueAsString(Map.of("summary",
                "Engineered robust and scalable payment systems, ensuring reliable cloud deployment of a licensing backend.")));
        try {
            CvTailoring result = tailorFor(fake).tailor("Java Developer", "Acme", "Spring Boot", List.of());

            assertNotNull(result, "used after the last attempt");
            assertEquals(3, fake.requests().size());
            assertTrue(userMessage(fake.requests().get(0)).contains("FOCUS: besides the projects, stress"));
        } finally {
            fake.server().stop(0);
        }
    }

    private static String opening(String message) {
        return message.lines().filter(l -> l.startsWith("OPENING:")).findFirst().orElseThrow();
    }

    @Test
    void thinkingIsOnByDefaultAndTheSummaryMustCoverTheProjects() throws Exception {
        Fake fake = fakeOllama(JSON.writeValueAsString(Map.of("summary", "Wrote a bot in Spring Boot that scores vacancies with a local model.")));
        try {
            OllamaApi api = OllamaApi.builder().baseUrl("http://127.0.0.1:" + fake.server().getAddress().getPort()).build();
            OllamaChatModel model = OllamaChatModel.builder().ollamaApi(api)
                    .defaultOptions(OllamaChatOptions.builder().model("qwen3:8b").build()).build();
            new CvTailor(ChatClient.builder(model), master).tailor("Java Developer", "Acme", "Spring Boot", List.of());

            JsonNode request = fake.requests().get(0);
            assertTrue(request.path("think").asBoolean(false), "thinking is on by default");
            assertEquals(7000, request.path("options").path("num_predict").asInt());
            assertEquals(12288, request.path("options").path("num_ctx").asInt());
            assertTrue(request.toString().contains("THE SUMMARY IS WHERE THE WORK AND THE PROJECTS GO"));
            assertTrue(request.toString().contains("exactly 5 sentences"));
            assertTrue(request.toString().contains("letterParagraphs"), "the cover letter is asked for in the same call");
            assertTrue(request.toString().contains("Name: Jane Doe"), "the letter needs the name");
            assertFalse(request.toString().contains("\\\"experience\\\""), "no experience field is asked for");
            assertTrue(request.toString().contains("ENTRY 1 of 1: Developer, Acme"), "entries are numbered in the facts");
        } finally {
            fake.server().stop(0);
        }
    }

    @Test
    void coverLetterIsKeptAndAvoidedWordsTriggerARetry() throws Exception {
        String json = JSON.writeValueAsString(Map.of(
                "summary", "Built a licensing backend in Spring Boot and a YouTube data collector for a client project.",
                "letterGreeting", " Dear Acme Team, ",
                "letterParagraphs", List.of("I like backend work.", " ", "I built a licensing backend that leverages Spring Boot.", "Let us talk.")));
        Fake fake = fakeOllama(json);
        try {
            CvTailor tailor = tailorFor(fake);
            tailor.setSummaryAvoid("youtube, scrap");
            tailor.setSummaryFocus("Stress the licensing backend.");
            CvTailoring result = tailor.tailor("Java Developer", "Acme", "Spring Boot", List.of());

            assertEquals(3, fake.requests().size(), "the avoided word makes the summary be asked for again");
            assertEquals("Dear Acme Team,\n\nI like backend work.\n\nI built a licensing backend that uses Spring Boot.\n\nLet us talk.\n\nJane Doe",
                    result.coverLetter(), "assembled from the parts, blank paragraphs dropped, filler cleaned");
            String user = userMessage(fake.requests().get(0));
            assertTrue(user.contains("NEVER mention these in the summary: youtube, scrap"), user);
            assertTrue(user.contains("GUIDANCE FROM THE CANDIDATE: Stress the licensing backend."), user);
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
