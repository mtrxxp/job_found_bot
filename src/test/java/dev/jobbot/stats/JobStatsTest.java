package dev.jobbot.stats;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.jobbot.storage.JobRow;
import dev.jobbot.storage.JobStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class JobStatsTest {

    private static final Instant NOW = Instant.parse("2026-12-20T18:00:00Z");

    private static JobRow row(JobStatus status, String stage, Integer score, String source, String missing, int daysAgo) {
        return new JobRow(status, stage, score, source, missing, NOW.minus(Duration.ofDays(daysAgo)));
    }

    @Test
    void countsTheFunnelAndTheConversion() {
        String text = JobStats.render(List.of(
                row(JobStatus.REJECTED, null, 3, "justjoin", "Kafka", 1),
                row(JobStatus.SENT, "APPLIED", 9, "justjoin", "-", 1),
                row(JobStatus.SENT, "INTERVIEW", 10, "nofluffjobs", "React", 2),
                row(JobStatus.SENT, "OFFER", 10, "nofluffjobs", "", 3),
                row(JobStatus.SENT, "SKIPPED", 7, "email", "Kafka, React", 4),
                row(JobStatus.SENT, "REFUSED", 8, "email", "React", 20),
                row(JobStatus.SENT, null, 8, "email", "React", 40)), NOW);

        assertTrue(text.contains("Вакансий в базе: 7 (за 7 дней: 5)"), text);
        assertTrue(text.contains("Бот отклонил: 1, прислал вам: 6"), text);
        assertTrue(text.contains("• откликнулись: 4"), text);          // applied, interview, offer, refused
        assertTrue(text.contains("• пропустили: 1"), text);
        assertTrue(text.contains("• ещё не отметили: 1"), text);
        assertTrue(text.contains("собеседований 2, офферов 1, отказов 1"), text);
        assertTrue(text.contains("Отклик → собеседование: 50%"), text);
        assertTrue(text.contains("10/10: 2 / 2 / 2"), text);
        assertTrue(text.contains("email: 3 / 1 / 0"), text);
    }

    @Test
    void namesTheMostOftenMissingSkillsOfTheLastMonth() {
        List<JobRow> rows = List.of(
                row(JobStatus.SENT, null, 8, "a", "React, kafka", 1),
                row(JobStatus.SENT, null, 8, "a", "react", 2),
                row(JobStatus.REJECTED, null, 4, "a", "React, Go", 3),
                row(JobStatus.REJECTED, null, 4, "a", "Rust", 60),       // too old
                row(JobStatus.NEW, null, null, "a", "Zig", 1));           // not reviewed yet
        assertEquals("React (3), kafka (1), Go (1)", JobStats.topMissing(rows, NOW.minus(Duration.ofDays(30)), 6));
    }

    @Test
    void worksWithoutData() {
        assertTrue(JobStats.render(List.of(), NOW).contains("Пока нет ни одной вакансии"));
        assertTrue(JobStats.render(List.of(row(JobStatus.SENT, null, 8, "a", "", 1)), NOW).contains("Нажимайте кнопки"));
    }
}
