package dev.jobbot.filter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.jobbot.source.Job;
import dev.jobbot.source.Salary;
import org.junit.jupiter.api.Test;

class PreFilterTest {

    private final PreFilter filter = new PreFilter(2, 8000);

    private static Job job(String text) {
        return new Job("test", "https://x/1", "Java Developer", "Acme", text);
    }

    private String reason(String text) {
        return filter.rejectReason(job(text), Salary.find(text).orElse(null)).orElse(null);
    }

    @Test
    void rejectsMoreYearsThanTheCandidateHas() {
        assertEquals("requires 3+ years of experience", reason("We need 3+ years of commercial experience with Java."));
        assertEquals("requires 5+ years of experience", reason("Requirements: minimum 5 years of professional experience."));
        assertEquals("requires 4+ years of experience", reason("Wymagamy: min. 4 lata doświadczenia w Javie."));
        assertEquals("requires 3+ years of experience", reason("Oczekujemy 3+ lat doświadczenia komercyjnego."));
    }

    @Test
    void acceptsUpToTwoYearsAndUnclearTexts() {
        assertEquals(null, reason("1-2 years of experience with Java is welcome."));
        assertEquals(null, reason("2+ years of experience with Spring."));
        assertEquals(null, reason("Junior position, we will teach you."));
        assertEquals(null, reason("Our company has 10 years of experience on the market."), "the company's age is not a requirement");
        assertEquals(null, reason(""));
    }

    @Test
    void polishIsNeverAReasonButOtherLanguagesAre() {
        assertEquals(null, reason("Fluent Polish and good English are required."));
        assertEquals(null, reason("Biegła znajomość języka polskiego."));
        assertEquals("requires german", reason("Fluent German is required for communication with clients."));
        assertEquals("requires niemiecki", reason("Wymagany język niemiecki na poziomie B2."));
        assertEquals(null, reason("German is a plus."));
        assertEquals(null, reason("Znajomość niemieckiego mile widziana."));
    }

    @Test
    void rejectsOnlyAKnownSalaryBelowTheMinimum() {
        assertTrue(reason("Salary: 5000 - 7000 PLN / month").contains("below the minimum"));
        assertEquals(null, reason("Salary: 9 000 - 12 000 PLN"));
        assertEquals(null, reason("No salary in this text."));
        assertEquals(null, new PreFilter(2, 0).rejectReason(job("Salary: 1000 - 2000 PLN"), Salary.find("Salary: 1000 - 2000 PLN").get()).orElse(null),
                "the minimum is off by default");
    }
}
