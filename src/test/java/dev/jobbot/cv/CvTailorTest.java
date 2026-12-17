package dev.jobbot.cv;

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
    void reorderedAndRephrasedSummaryIsAccepted() {
        assertFalse(CvTailor.tooSimilar(
                "Junior Java Backend Developer, 14 months across 2 roles. Proficient in Docker, AWS, Spring Security and JWT; "
                        + "also PostgreSQL, Spring Boot and Java.", MASTER, 0.6));
    }
}
