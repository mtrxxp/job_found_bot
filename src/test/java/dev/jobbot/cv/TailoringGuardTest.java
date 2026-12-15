package dev.jobbot.cv;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.jobbot.cv.MasterResume.Education;
import dev.jobbot.cv.MasterResume.Experience;
import dev.jobbot.cv.MasterResume.SkillGroup;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

class TailoringGuardTest {

    private static final String JOB = "Java Developer. Migrating legacy logic in finance, collaborating with teams. Kafka, microservices.";

    private final TailoringGuard guard;

    TailoringGuardTest() throws IOException {
        guard = new TailoringGuard(new MasterResume("Max", "Junior Java Backend Developer", "Warsaw",
                "Junior Java developer with 14 months of experience across 2 roles.",
                List.of(new SkillGroup("Backend", List.of("Java", "Spring Boot", "Docker", "Hibernate"))),
                List.of(new Experience("Dev", "Acme", "2025", List.of("Built REST APIs with Spring Boot and Docker."))),
                List.of(new Education("BSc", "AFiB", "2024")), "English", "consent"));
    }

    @Test
    void acceptsTextBuiltFromResumeFacts() {
        assertTrue(guard.violations("Junior Java developer with 14 months of experience using Spring Boot, Docker and Hibernate.", List.of(), "Java Developer", JOB).isEmpty());
    }

    @Test
    void rejectsInventedTechnology() {
        assertFalse(guard.violations("Built microservices with Kafka.", List.of(), "Java Developer", JOB).isEmpty());
    }

    @Test
    void rejectsInventedNumbersAndOverclaims() {
        assertFalse(guard.violations("5 years of commercial experience with Java.", List.of(), "Java Developer", JOB).isEmpty());
    }

    @Test
    void rejectsSkillsTheModelItselfListedAsMissing() {
        assertFalse(guard.violations("Worked with Terraform-free pipelines and Quarkusish things.", List.of("pipelines"), "Java Developer", JOB).isEmpty());
    }

    @Test
    void allowsMissingTermOnlyIfPresentInResume() {
        assertTrue(guard.violations("Used Docker daily.", List.of("Docker"), "Java Developer", JOB).isEmpty());
    }

    @Test
    void rejectsWordsCopiedFromPosting() {
        assertFalse(guard.violations("Experience migrating legacy logic in finance.", List.of(), "Java Developer", JOB).isEmpty());
    }

    @Test
    void rejectsTeamworkClaims() {
        assertFalse(guard.violations("Collaborating with cross-functional teams.", List.of(), "Java Developer", "Java").isEmpty());
    }

    @Test
    void rejectsEmbellishments() {
        assertFalse(guard.violations("Deployed scalable services to production environments.", List.of(), "Java Developer", "Java").isEmpty());
    }

    @Test
    void declaredAdditionsAreAllowedInTheText() {
        var bad = guard.violations("Works in a team on microservices architecture.", List.of(), "Java Developer", JOB,
                List.of("microservices architecture", "teamwork"));
        assertTrue(bad.isEmpty(), bad.toString());
    }

    @Test
    void anUndeclaredTechnologyIsStillRejected() {
        assertFalse(guard.violations("Experience with Kafka.", List.of(), "Java Developer", JOB, List.of("microservices")).isEmpty());
    }

    @Test
    void seniorityAndExaggerationWordsAreNeverAllowedEvenIfDeclared() {
        assertFalse(guard.violations("Senior engineer.", List.of(), "Java Developer", JOB, List.of("senior")).isEmpty());
        assertTrue(guard.isHardBlocked("senior"));
        assertTrue(guard.isHardBlocked("Java 21"));
        assertFalse(guard.isHardBlocked("teamwork"));
    }
}
