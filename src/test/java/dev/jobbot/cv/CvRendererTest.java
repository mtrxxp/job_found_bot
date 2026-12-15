package dev.jobbot.cv;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.jobbot.cv.MasterResume.Education;
import dev.jobbot.cv.MasterResume.Experience;
import dev.jobbot.cv.MasterResume.SkillGroup;
import java.util.List;
import org.junit.jupiter.api.Test;

class CvRendererTest {

    private final CvRenderer renderer = new CvRenderer(new MasterResume(
            "Jane Doe", "Junior Java Backend Developer", "Warsaw", "Base summary",
            List.of(new SkillGroup("Backend", List.of("Spring Boot", "JWT", "Hibernate")),
                    new SkillGroup("Cloud", List.of("AWS", "Docker"))),
            List.of(new Experience("Dev", "Acme & Co", "2025", List.of("Did <things>"))),
            List.of(new Education("BSc", "AFiB", "2024")),
            "English", "consent"));

    @Test
    void ordersMentionedSkillsFirst() {
        List<SkillGroup> ordered = renderer.orderSkills("We use Docker, Docker and Hibernate daily", List.of());
        assertEquals("Cloud", ordered.get(0).name());
        assertEquals("Docker", ordered.get(0).items().get(0));
        assertEquals("Hibernate", ordered.get(1).items().get(0));
    }

    @Test
    void rendersPdf() {
        byte[] pdf = renderer.render(null, "Java Docker");
        assertTrue(pdf.length > 1000);
        assertEquals("%PDF", new String(pdf, 0, 4));
    }
}
