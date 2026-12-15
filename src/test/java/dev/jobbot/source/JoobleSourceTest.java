package dev.jobbot.source;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

class JoobleSourceTest {

    @Test
    void parsesJobsAndStripsHtml() throws Exception {
        var json = new ObjectMapper().readTree("{\"totalCount\":2,\"jobs\":["
                + "{\"title\":\"Junior <b>Java</b> Developer\",\"location\":\"Warszawa\",\"snippet\":\"We need &nbsp;<b>Java</b> and Spring\","
                + "\"salary\":\"8000 PLN\",\"source\":\"example.com\",\"link\":\"https://jooble.org/desc/1\",\"company\":\"Acme\"},"
                + "{\"title\":\"\",\"link\":\"https://jooble.org/desc/2\"}]}");
        List<Job> jobs = JoobleSource.parse(json);
        assertEquals(1, jobs.size());
        Job j = jobs.get(0);
        assertEquals("Junior Java Developer", j.title());
        assertEquals("Acme", j.company());
        assertEquals("Warszawa", j.location());
        assertNull(j.level());
        assertTrue(j.description().contains("Java and Spring") && j.description().contains("8000 PLN"));
    }
}
