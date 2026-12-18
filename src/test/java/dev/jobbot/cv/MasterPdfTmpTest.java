package dev.jobbot.cv;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.web.util.HtmlUtils;

class MasterPdfTmpTest {
    private static String e(String s) { return HtmlUtils.htmlEscape(s == null ? "" : s); }

    @Test
    void build() throws Exception {
        Map<String, Object> yml = new org.yaml.snakeyaml.Yaml().load(Files.readString(Path.of("data/master-resume.yml"), StandardCharsets.UTF_8));
        MasterResume m = new ObjectMapper().convertValue(yml.get("resume"), MasterResume.class);
        StringBuilder h = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE html PUBLIC "-//W3C//DTD XHTML 1.0 Strict//EN" "http://www.w3.org/TR/xhtml1/DTD/xhtml1-strict.dtd">
                <html xmlns="http://www.w3.org/1999/xhtml"><head><meta charset="UTF-8"/><style>
                @page { size: A4; margin: 0; }
                body { font-family: Helvetica, Arial, sans-serif; font-size: 9.6pt; color: #1a1a1a; line-height: 1.38; margin: 0; }
                .head { background: #6b1a2b; color: #fff; padding: 9mm 16mm 6mm 16mm; }
                .head h1 { font-size: 24pt; margin: 0; }
                .head .title { font-size: 11.5pt; color: #f1d9de; margin: 1pt 0 3pt 0; }
                .head .contact { font-size: 9pt; }
                .body { padding: 2mm 16mm 0 16mm; }
                h2 { font-size: 12pt; color: #6b1a2b; border-bottom: 1px solid #6b1a2b; margin: 11pt 0 4pt 0; padding-bottom: 1pt; }
                p { margin: 2pt 0; }
                .job { font-weight: bold; margin-top: 6pt; }
                .period { font-weight: normal; color: #555; }
                ul { margin: 2pt 0 0 4pt; padding: 0; list-style-type: disc; list-style-position: inside; }
                li { margin: 1pt 0; }
                </style></head><body>
                """);
        h.append("<div class=\"head\"><h1>").append(e(m.name())).append("</h1><div class=\"title\">").append(e(m.title()))
                .append("</div><div class=\"contact\">").append(e(m.contact())).append("</div></div><div class=\"body\">");
        h.append("<h2>Professional Summary</h2><p>").append(e(m.summary().replaceAll("\\s+", " ").strip())).append("</p>");
        h.append("<h2>Technical Skills</h2>");
        m.skills().forEach(g -> h.append("<p><b>").append(e(g.name())).append(":</b> ").append(e(String.join(", ", g.items()))).append("</p>"));
        h.append("<h2>Work Experience</h2>");
        m.experience().forEach(x -> {
            h.append("<div class=\"job\">").append(e(x.role())).append(" | ").append(e(x.company()))
                    .append(" | <span class=\"period\">").append(e(x.period())).append("</span></div><ul>");
            x.bullets().forEach(b -> h.append("<li>").append(e(b)).append("</li>"));
            h.append("</ul>");
        });
        h.append("<h2>Education</h2>");
        m.education().forEach(x -> h.append("<p><b>").append(e(x.degree())).append("</b> | ").append(e(x.school()))
                .append(" | ").append(e(x.period())).append("</p>"));
        h.append("<h2>Languages</h2><p>").append(e(m.languages())).append("</p></div></body></html>");
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PdfRendererBuilder b = new PdfRendererBuilder();
            b.withHtmlContent(h.toString(), null);
            b.toStream(out);
            b.run();
            Files.write(Path.of("out/Maksym_Tur_Master_Resume.pdf"), out.toByteArray());
        }
    }
}
