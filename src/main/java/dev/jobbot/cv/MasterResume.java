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
