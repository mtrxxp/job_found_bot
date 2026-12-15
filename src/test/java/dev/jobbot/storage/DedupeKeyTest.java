package dev.jobbot.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class DedupeKeyTest {

    @Test
    void sameJobOnDifferentSitesHasSameKey() {
        assertEquals(
                DedupeKey.of("Netcompany Poland", "Junior Java Developer @ Netcompany Poland"),
                DedupeKey.of("Netcompany", "Junior Java Developer"));
    }

    @Test
    void ignoresGenderMarksAndLegalForms() {
        assertEquals(
                DedupeKey.of("VHV Informatyka Sp. z o.o.", "Java Developer (K/M) @ VHV Informatyka Sp. z o.o."),
                DedupeKey.of("VHV Informatyka", "Java Developer"));
    }

    @Test
    void differentTitlesDiffer() {
        assertNotEquals(DedupeKey.of("Acme", "Junior Java Developer"), DedupeKey.of("Acme", "Junior QA Engineer"));
    }

    @Test
    void unknownCompanyHasNoKey() {
        assertNull(DedupeKey.of(null, "Junior Java Developer"));
    }
}
