package dev.jobbot.cv;

import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import dev.jobbot.cv.MasterResume.Experience;
import dev.jobbot.cv.MasterResume.SkillGroup;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

/**
 * Builds the CV from the master resume. For each vacancy the summary, the key-skills line,
 * the skill order and the order/emphasis of experience bullets change. The facts come only from the master:
 * model edits pass {@link TailoringGuard}, otherwise a deterministic reorder is used.
 */
@Component
public class CvRenderer {

    private static final int KEY_SKILLS_LIMIT = 8;

    private final MasterResume master;

    public CvRenderer(MasterResume master) {
        this.master = master;
    }

    /** @param tailoring checked model edits, or null */
    public byte[] render(CvTailoring tailoring, String jobText) {
        String text = jobText == null ? "" : jobText;
        String summary = tailoring == null || tailoring.summary() == null ? master.summary() : tailoring.summary();
        List<String> key = keySkills(tailoring, text);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PdfRendererBuilder builder = new PdfRendererBuilder();
            List<SkillGroup> groups = new ArrayList<>(orderSkills(text, key));
            if (tailoring != null && tailoring.addedSkills() != null && !tailoring.addedSkills().isEmpty()) {
                groups.add(new SkillGroup("Additional skills", tailoring.addedSkills()));
            }
            builder.withHtmlContent(html(summary, key, groups, experience(tailoring, text)), null);
            builder.toStream(out);
            builder.run();
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Could not build the PDF", e);
        }
    }

    /** Start of the PDF file name: the name from the master resume, e.g. Jane_Doe_Resume_. */
    public String fileNamePrefix() {
        String name = master.name() == null ? "Resume" : master.name().replaceAll("[^A-Za-z0-9]+", "_");
        return name + "_Resume_";
    }

    /** Key skills for a vacancy: the model's picks first, then the others the vacancy mentions. */
    List<String> keySkills(CvTailoring tailoring, String jobText) {
        Set<String> result = new LinkedHashSet<>();
        if (tailoring != null && tailoring.keySkills() != null) {
            result.addAll(tailoring.keySkills());
        }
        master.skills().stream().flatMap(g -> g.items().stream())
                .filter(s -> mentions(s, jobText) > 0)
                .sorted(Comparator.comparingInt((String s) -> -mentions(s, jobText)))
                .forEach(result::add);
        return result.stream().limit(KEY_SKILLS_LIMIT).toList();
    }

    /** Skills named in the vacancy and the key skills come first (within a group and between groups). */
    List<SkillGroup> orderSkills(String jobText, List<String> key) {
        return master.skills().stream()
                .map(g -> new SkillGroup(g.name(), g.items().stream()
                        .sorted(Comparator.comparingInt((String s) -> -weight(s, jobText, key)))
                        .toList()))
                .sorted(Comparator.comparingInt((SkillGroup g) ->
                        -g.items().stream().mapToInt(s -> weight(s, jobText, key)).max().orElse(0)))
                .toList();
    }

    private static int weight(String skill, String jobText, List<String> key) {
        int idx = key.indexOf(skill);
        return mentions(skill, jobText) + (idx < 0 ? 0 : 100 - idx);
    }

    /** Experience bullets: the checked model version, or a reorder by relevance to the vacancy. */
    List<List<String>> experience(CvTailoring tailoring, String jobText) {
        List<List<String>> result = new ArrayList<>();
        for (int i = 0; i < master.experience().size(); i++) {
            Experience e = master.experience().get(i);
            List<String> proposed = null;
            if (tailoring != null && tailoring.experience() != null && i < tailoring.experience().size()
                    && tailoring.experience().get(i) != null) {
                proposed = tailoring.experience().get(i).bullets();
            }
            result.add(proposed != null ? proposed : reorderByRelevance(e.bullets(), jobText));
        }
        return result;
    }

    private List<String> reorderByRelevance(List<String> bullets, String jobText) {
        List<String> skills = master.skills().stream().flatMap(g -> g.items().stream())
                .filter(s -> mentions(s, jobText) > 0).toList();
        return bullets.stream()
                .sorted(Comparator.comparingInt((String b) ->
                        -(int) skills.stream().filter(s -> mentions(s, b) > 0).count()))
                .toList();
    }

    private static int mentions(String skill, String text) {
        var m = Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(skill) + "(?![\\p{L}\\p{N}])",
                Pattern.CASE_INSENSITIVE).matcher(text);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    private String html(String summary, List<String> key, List<SkillGroup> skills, List<List<String>> bullets) {
        StringBuilder sb = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE html PUBLIC "-//W3C//DTD XHTML 1.0 Strict//EN" "http://www.w3.org/TR/xhtml1/DTD/xhtml1-strict.dtd">
                <html xmlns="http://www.w3.org/1999/xhtml"><head><meta charset="UTF-8"/><style>
                @page { size: A4; margin: 16mm 16mm; }
                body { font-family: Helvetica, Arial, sans-serif; font-size: 10pt; color: #111; line-height: 1.35; }
                h1 { font-size: 20pt; margin: 0; }
                .title { font-size: 11pt; color: #333; margin: 2pt 0; }
                .contact { font-size: 9pt; color: #444; margin-bottom: 8pt; }
                h2 { font-size: 11pt; border-bottom: 1px solid #888; margin: 10pt 0 4pt; padding-bottom: 1pt; text-transform: uppercase; }
                .job { font-weight: bold; margin-top: 5pt; }
                .period { font-weight: normal; color: #444; }
                ul { margin: 2pt 0 0 14pt; padding: 0; }
                p { margin: 2pt 0; }
                .consent { font-size: 7.5pt; color: #555; margin-top: 12pt; }
                </style></head><body>
                """);
        sb.append("<h1>").append(esc(master.name())).append("</h1>");
        sb.append("<div class=\"title\">").append(esc(master.title())).append("</div>");
        sb.append("<div class=\"contact\">").append(esc(master.contact())).append("</div>");
        sb.append("<h2>Professional Summary</h2><p>").append(esc(summary)).append("</p>");
        sb.append("<h2>Technical Skills</h2>");
        if (!key.isEmpty()) {
            sb.append("<p><b>Key skills for this role:</b> ").append(esc(String.join(", ", key))).append("</p>");
        }
        skills.forEach(g -> sb.append("<p><b>").append(esc(g.name())).append(":</b> ")
                .append(esc(String.join(", ", g.items()))).append("</p>"));
        sb.append("<h2>Work Experience</h2>");
        for (int i = 0; i < master.experience().size(); i++) {
            Experience e = master.experience().get(i);
            sb.append("<div class=\"job\">").append(esc(e.role())).append(" | ").append(esc(e.company()))
                    .append(" <span class=\"period\">| ").append(esc(e.period())).append("</span></div><ul>");
            bullets.get(i).forEach(b -> sb.append("<li>").append(esc(b)).append("</li>"));
            sb.append("</ul>");
        }
        sb.append("<h2>Education</h2>");
        master.education().forEach(e -> sb.append("<p>").append(esc(e.degree())).append(" | ")
                .append(esc(e.school())).append(" | ").append(esc(e.period())).append("</p>"));
        sb.append("<h2>Languages</h2><p>").append(esc(master.languages())).append("</p>");
        if (master.consent() != null && !master.consent().isBlank()) {
            sb.append("<div class=\"consent\">").append(esc(master.consent())).append("</div>");
        }
        return sb.append("</body></html>").toString();
    }

    private static String esc(String s) {
        return HtmlUtils.htmlEscape(s == null ? "" : s);
    }
}
