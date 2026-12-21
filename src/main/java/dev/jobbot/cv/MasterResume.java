package dev.jobbot.cv;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("resume")
public record MasterResume(
        String name,
        String title,
        String contact,
        String summary,
        List<SkillGroup> skills,
        List<Experience> experience,
        List<Education> education,
        String languages,
        String consent) {

    public record SkillGroup(String name, List<String> items) {}

    public record Experience(String role, String company, String period, List<String> bullets) {}

    public record Education(String degree, String school, String period) {}

    /**
     * The resume as facts for the CV-tailoring prompt. The summary is split into separate sentences on purpose: when the
     * model sees the summary as one ready paragraph it copies it back, so the tailoring never changes anything.
     */
    public String asFactsText() {
        StringBuilder sb = new StringBuilder();
        sb.append("Name: ").append(name).append('\n');
        sb.append("Current role: ").append(title).append('\n');
        sb.append("Facts about the candidate (rephrase and reorder them, never repeat these sentences as they are):\n");
        for (String fact : summaryFacts()) {
            sb.append("- ").append(fact).append('\n');
        }
        sb.append("Skills:\n");
        skills.forEach(g -> sb.append("- ").append(g.name()).append(": ")
                .append(String.join(", ", g.items())).append('\n'));
        sb.append("Work experience (each entry is a separate employer; its bullets belong to it alone):\n");
        for (int i = 0; i < experience.size(); i++) {
            Experience e = experience.get(i);
            sb.append("- ENTRY ").append(i + 1).append(" of ").append(experience.size()).append(": ").append(e.role())
                    .append(", ").append(e.company()).append(" (").append(e.period()).append(")\n");
            e.bullets().forEach(b -> sb.append("  * ").append(b).append('\n'));
        }
        sb.append("Languages: ").append(languages).append('\n');
        return sb.toString();
    }

    /** The summary as separate sentences without the final period. */
    List<String> summaryFacts() {
        if (summary == null || summary.isBlank()) {
            return List.of();
        }
        return java.util.Arrays.stream(summary.strip().split("(?<=[.!?])\\s+(?=[A-Z])"))
                .map(s -> s.strip().replaceAll("[.!?]+$", ""))
                .filter(s -> !s.isBlank())
                .toList();
    }

    /** The master resume as a "candidate profile" text for the model prompt. */
    public String asProfileText() {
        StringBuilder sb = new StringBuilder();
        sb.append(title).append('\n').append(summary).append("\nSkills:\n");
        skills.forEach(g -> sb.append("- ").append(g.name()).append(": ")
                .append(String.join(", ", g.items())).append('\n'));
        sb.append("Experience:\n");
        experience.forEach(e -> {
            sb.append("- ").append(e.role()).append(", ").append(e.company())
                    .append(" (").append(e.period()).append(")\n");
            e.bullets().forEach(b -> sb.append("  * ").append(b).append('\n'));
        });
        sb.append("Languages: ").append(languages).append('\n');
        return sb.toString();
    }
}
