package dev.jobbot.cv;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CvTailorTest {

    private static final String MASTER = "Junior Java Backend Developer with 14 months of hands-on experience across 2 backend roles. "
            + "Builds RESTful APIs with Java, Spring Boot, Spring Data JPA, Hibernate and PostgreSQL.";

    @Test
    void copyOfMasterIsTooSimilar() {
        assertTrue(CvTailor.tooSimilar(MASTER, MASTER, 0.6));
    }

    @Test
    void polishPostingsGetAPolishLetterLanguage() {
        assertTrue(CvTailor.isPolish("Poszukujemy Java Developera. Wymagania: znajomość Spring Boot, mile widziane doświadczenie. Oferujemy pracę w zespole."));
        assertFalse(CvTailor.isPolish("We are looking for a Java developer with Spring Boot. Our team offers remote work and you will grow."));
        assertFalse(CvTailor.isPolish(""));
    }

    @Test
    void deflateRemovesFillerWithoutBreakingTheSentence() {
        assertEquals("Built Job Bot, a Java app that uses local LLMs.", CvTailor.deflate("Built Job Bot, a Java app that leverages local LLMs."));
        assertEquals("Combined 14 months of experience with practice.", CvTailor.deflate("Combined 14 months of hands-on experience with practice."));
        assertEquals("Deployed an API with Docker.", CvTailor.deflate("Deployed a scalable API with Docker, ensuring reliable uptime."));
        assertEquals("I want to deliver solutions.", CvTailor.deflate("I want to deliver scalable solutions."));
    }

    @Test
    void reorderedAndRephrasedSummaryIsAccepted() {
        assertFalse(CvTailor.tooSimilar(
                "Junior Java Backend Developer, 14 months across 2 roles. Proficient in Docker, AWS, Spring Security and JWT; "
                        + "also PostgreSQL, Spring Boot and Java.", MASTER, 0.6));
    }
}
