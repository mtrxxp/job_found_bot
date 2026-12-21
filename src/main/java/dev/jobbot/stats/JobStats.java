package dev.jobbot.stats;

import dev.jobbot.storage.JobRow;
import dev.jobbot.storage.JobStatus;
import dev.jobbot.storage.Stage;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** The text of the /stats command (Russian on purpose: it is read by the user). */
public final class JobStats {

    private JobStats() {}

    public static String render(List<JobRow> rows, Instant now) {
        Instant week = now.minus(Duration.ofDays(7));
        long total = rows.size();
        long lastWeek = rows.stream().filter(r -> r.createdAt() != null && r.createdAt().isAfter(week)).count();
        long rejectedByBot = rows.stream().filter(r -> r.status() == JobStatus.REJECTED).count();
        List<JobRow> sent = rows.stream().filter(r -> r.status() == JobStatus.SENT).toList();

        long skipped = count(sent, s -> s == Stage.SKIPPED);
        long applied = count(sent, s -> s != null && s.impliesApplied());
        long interviews = count(sent, s -> s != null && s.reachedInterview());
        long offers = count(sent, s -> s == Stage.OFFER);
        long refused = count(sent, s -> s == Stage.REFUSED);
        long undecided = sent.stream().filter(r -> stage(r) == null).count();

        StringBuilder sb = new StringBuilder("📊 Статистика\n");
        sb.append("Вакансий в базе: ").append(total).append(" (за 7 дней: ").append(lastWeek).append(")\n");
        sb.append("Бот отклонил: ").append(rejectedByBot).append(", прислал вам: ").append(sent.size()).append("\n\n");
        sb.append("Ваши решения по присланным:\n");
        sb.append("• откликнулись: ").append(applied).append("\n");
        sb.append("• пропустили: ").append(skipped).append("\n");
        sb.append("• ещё не отметили: ").append(undecided).append("\n");
        sb.append("Дальше по откликам: собеседований ").append(interviews).append(", офферов ").append(offers)
                .append(", отказов ").append(refused).append("\n");
        if (applied > 0) {
            sb.append("Отклик → собеседование: ").append(percent(interviews, applied)).append("\n");
        }

        Map<Integer, long[]> byScore = new TreeMap<>(Comparator.reverseOrder());
        Map<String, long[]> bySource = new LinkedHashMap<>();
        for (JobRow r : sent) {
            Stage s = stage(r);
            add(byScore.computeIfAbsent(r.score() == null ? 0 : r.score(), k -> new long[3]), s);
            add(bySource.computeIfAbsent(r.source() == null ? "?" : r.source(), k -> new long[3]), s);
        }
        if (!byScore.isEmpty()) {
            sb.append("\nПо оценке (прислано / откликов / собеседований):\n");
            byScore.forEach((score, c) -> sb.append(score).append("/10: ").append(c[0]).append(" / ").append(c[1])
                    .append(" / ").append(c[2]).append("\n"));
            sb.append("\nПо источникам (прислано / откликов / собеседований):\n");
            bySource.forEach((source, c) -> sb.append(source).append(": ").append(c[0]).append(" / ").append(c[1])
                    .append(" / ").append(c[2]).append("\n"));
        }

        String gaps = topMissing(rows, now.minus(Duration.ofDays(30)), 6);
        if (!gaps.isEmpty()) {
            sb.append("\nЧаще всего не хватало за 30 дней: ").append(gaps).append("\n");
        }
        if (total == 0) {
            sb.append("\nПока нет ни одной вакансии.");
        } else if (sent.isEmpty()) {
            sb.append("\nПока ни одна вакансия не дошла до вас.");
        } else if (undecided == sent.size()) {
            sb.append("\nНажимайте кнопки под вакансиями («Откликнулся», «Пропустил» и другие): без них статистика по откликам пуста.");
        }
        return sb.toString().strip();
    }

    /** The skills named as missing most often, e.g. "React (7), Kafka (5)". */
    static String topMissing(List<JobRow> rows, Instant since, int limit) {
        Map<String, Long> counts = new LinkedHashMap<>();
        Map<String, String> shown = new LinkedHashMap<>();
        for (JobRow r : rows) {
            if (r.score() == null || r.missing() == null || r.createdAt() == null || r.createdAt().isBefore(since)) {
                continue;
            }
            for (String raw : r.missing().split(",")) {
                String m = raw.strip();
                if (m.length() < 2 || m.equals("-")) {
                    continue;
                }
                String key = m.toLowerCase();
                shown.putIfAbsent(key, m);
                counts.merge(key, 1L, Long::sum);
            }
        }
        return counts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(limit)
                .map(e -> shown.get(e.getKey()) + " (" + e.getValue() + ")")
                .collect(Collectors.joining(", "));
    }

    private static Stage stage(JobRow r) {
        try {
            return r.stage() == null ? null : Stage.valueOf(r.stage());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static long count(List<JobRow> rows, java.util.function.Predicate<Stage> test) {
        return rows.stream().filter(r -> test.test(stage(r))).count();
    }

    private static void add(long[] counters, Stage s) {
        counters[0]++;
        if (s != null && s.impliesApplied()) {
            counters[1]++;
        }
        if (s != null && s.reachedInterview()) {
            counters[2]++;
        }
    }

    private static String percent(long part, long whole) {
        return Math.round(100.0 * part / whole) + "%";
    }
}
