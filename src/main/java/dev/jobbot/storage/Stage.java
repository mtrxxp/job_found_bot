package dev.jobbot.storage;

import java.util.Arrays;
import java.util.Optional;

/** What the user did with a vacancy that was sent to Telegram. Stored as text (no database enum), so it is easy to extend. */
public enum Stage {
    APPLIED("a", "✅ Откликнулся"),
    SKIPPED("s", "⏭ Пропустил"),
    INTERVIEW("i", "📞 Собеседование"),
    REFUSED("r", "❌ Отказали"),
    OFFER("o", "🎉 Оффер");

    private final String code;
    private final String label;

    Stage(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String code() { return code; }

    public String label() { return label; }

    public static Optional<Stage> byCode(String code) {
        return Arrays.stream(values()).filter(s -> s.code.equals(code)).findFirst();
    }

    /** The user applied: pressing a later stage implies it. */
    public boolean impliesApplied() {
        return this != SKIPPED;
    }

    public boolean reachedInterview() {
        return this == INTERVIEW || this == OFFER;
    }
}
