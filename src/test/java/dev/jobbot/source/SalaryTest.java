package dev.jobbot.source;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class SalaryTest {

    @Test
    void readsCommonFormats() {
        Salary a = Salary.find("Offer: 20 000 – 25 000 PLN net / month, B2B").orElseThrow();
        assertEquals("PLN", a.currency());
        assertEquals(20000, a.minMonthly(), 0.01);
        assertEquals(25000, a.maxMonthly(), 0.01);

        Salary b = Salary.find("15k-20k PLN").orElseThrow();
        assertEquals(15000, b.minMonthly(), 0.01);

        Salary c = Salary.find("Stawka 120 - 160 zł / godz").orElseThrow();
        assertEquals(120 * 168, c.minMonthly(), 0.01);

        Salary d = Salary.find("Salary: 6000 - 9000 EUR / month").orElseThrow();
        assertEquals("EUR", d.currency());

        Salary e = Salary.find("96 000 - 120 000 PLN / year").orElseThrow();
        assertEquals(8000, e.minMonthly(), 0.01);
    }

    @Test
    void findsNothingWhereThereIsNoRange() {
        assertTrue(Salary.find("2024 - 2025 was a great year").isEmpty());
        assertTrue(Salary.find("Competitive salary").isEmpty());
        assertTrue(Salary.find(null).isEmpty());
    }

    @Test
    void justJoinSalaryComesFromBaseSalary() throws Exception {
        var node = new ObjectMapper().readTree("{\"currency\":\"PLN\",\"value\":{\"minValue\":10000,\"maxValue\":14000,\"unitText\":\"MONTH\"}}");
        String line = JustJoinSource.salaryLine(node);
        assertEquals(" Salary: 10000 - 14000 PLN / month.", line);
        assertEquals(10000, Salary.find(line).orElseThrow().minMonthly(), 0.01);
        assertEquals("", JustJoinSource.salaryLine(new ObjectMapper().readTree("{}")));
    }
}
