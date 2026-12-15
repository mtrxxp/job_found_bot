package dev.jobbot.source;

import dev.jobbot.config.JobsProperties.Alert;
import dev.jobbot.config.JobsProperties.Email;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.search.AndTerm;
import jakarta.mail.search.FromStringTerm;
import jakarta.mail.search.ReceivedDateTerm;
import jakarta.mail.search.ComparisonTerm;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Vacancies from job-alert e-mails (Pracuj.pl, LinkedIn) read over IMAP from your own mailbox. The sites are not fetched:
 * the link, the title and the text next to the link are taken from the e-mail. Mail is only read (the folder is opened read-only).
 */
public class EmailAlertSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(EmailAlertSource.class);
    private static final int DESCRIPTION_LIMIT = 1500;

    private final Email config;

    public EmailAlertSource(Email config) {
        this.config = config;
    }

    @Override
    public String name() {
        return "email";
    }

    @Override
    public List<Job> fetch() throws Exception {
        Properties props = new Properties();
        props.put("mail.store.protocol", "imaps");
        props.put("mail.imaps.connectiontimeout", "15000");
        props.put("mail.imaps.timeout", "30000");
        Date since = Date.from(Instant.now().minus(Duration.ofDays(
                config.maxAgeDays() == null ? 3 : config.maxAgeDays())));
        List<Job> jobs = new ArrayList<>();
        try (Store store = Session.getInstance(props).getStore()) {
            store.connect(config.host(), config.port() == null ? 993 : config.port(),
                    config.username(), config.password());
            Folder folder = store.getFolder(config.folder() == null ? "INBOX" : config.folder());
            folder.open(Folder.READ_ONLY);
            try {
                for (Alert alert : config.alerts()) {
                    Message[] messages = folder.search(new AndTerm(
                            new FromStringTerm(alert.from()),
                            new ReceivedDateTerm(ComparisonTerm.GE, since)));
                    for (Message message : messages) {
                        String html = html(message);
                        if (html != null) {
                            jobs.addAll(parse(html, alert));
                        }
                    }
                    log.info("Mail {}: {} e-mails", alert.name(), messages.length);
                }
            } finally {
                folder.close(false);
            }
        }
        return jobs;
    }

    /**
     * Side-effect-free diagnostics (profile mailcheck): which e-mails were found and what was parsed from them.
     * Prints only the subject, the date and link addresses without parameters; e-mails are not changed.
     */
    public String diagnose() throws Exception {
        Properties props = new Properties();
        props.put("mail.store.protocol", "imaps");
        props.put("mail.imaps.connectiontimeout", "15000");
        props.put("mail.imaps.timeout", "30000");
        Date since = Date.from(Instant.now().minus(Duration.ofDays(
                config.maxAgeDays() == null ? 3 : config.maxAgeDays())));
        StringBuilder out = new StringBuilder();
        try (Store store = Session.getInstance(props).getStore()) {
            store.connect(config.host(), config.port() == null ? 993 : config.port(),
                    config.username(), config.password());
            Folder folder = store.getFolder(config.folder() == null ? "INBOX" : config.folder());
            folder.open(Folder.READ_ONLY);
            out.append("Folder ").append(folder.getName()).append(", total e-mails: ")
                    .append(folder.getMessageCount()).append("\n");
            int total = folder.getMessageCount();
            out.append("Latest e-mails in the folder (from | subject):\n");
            for (Message m : folder.getMessages(Math.max(1, total - 9), total)) {
                out.append("  ").append(m.getReceivedDate()).append(" | ")
                        .append(m.getFrom() == null || m.getFrom().length == 0 ? "?" : m.getFrom()[0])
                        .append(" | ").append(m.getSubject()).append("\n");
            }
            try {
                for (Alert alert : config.alerts()) {
                    Message[] found = folder.search(new AndTerm(
                            new FromStringTerm(alert.from()),
                            new ReceivedDateTerm(ComparisonTerm.GE, since)));
                    Arrays.sort(found, Comparator.comparing((Message m) -> {
                        try {
                            return m.getReceivedDate();
                        } catch (Exception e) {
                            return new Date(0);
                        }
                    }).reversed());
                    out.append("\n== ").append(alert.name()).append(" (from ").append(alert.from())
                            .append("): e-mails in the period ").append(found.length).append("\n");
                    for (int i = 0; i < Math.min(found.length, 5); i++) {
                        String html = html(found[i]);
                        out.append("- ").append(found[i].getReceivedDate()).append(" | ")
                                .append(found[i].getSubject()).append("\n");
                        if (html == null) {
                            out.append("    no HTML part\n");
                            continue;
                        }
                        List<Job> jobs = parse(html, alert);
                        out.append("    vacancies parsed: ").append(jobs.size()).append("\n");
                        jobs.stream().limit(3).forEach(j -> out.append("      ").append(j.title())
                                .append(" -> ").append(j.url()).append("\n"));
                        if (jobs.isEmpty()) {
                            out.append("    links in the e-mail: ").append(linkSummary(html)).append("\n");
                        }
                    }
                }
            } finally {
                folder.close(false);
            }
        }
        return out.toString();
    }

    /** Link addresses in the e-mail without parameters (host and path start): used to work out the link pattern. */
    static Set<String> linkSummary(String html) {
        Set<String> result = new LinkedHashSet<>();
        for (Element a : Jsoup.parse(html).select("a[href]")) {
            try {
                URI u = URI.create(a.attr("href").strip());
                if (u.getHost() == null) {
                    continue;
                }
                String path = u.getPath() == null ? "" : u.getPath();
                String[] seg = path.split("/");
                String head = seg.length > 2 ? "/" + seg[1] + "/" + seg[2] : path;
                result.add(u.getHost() + (head.length() > 40 ? head.substring(0, 40) : head));
            } catch (Exception ignored) {
                // a non-standard link is skipped
            }
            if (result.size() >= 12) {
                break;
            }
        }
        return result;
    }

    private static String html(Part part) throws Exception {
        if (part.isMimeType("text/html")) {
            return (String) part.getContent();
        }
        if (part.isMimeType("multipart/*")) {
            Multipart mp = (Multipart) part.getContent();
            for (int i = 0; i < mp.getCount(); i++) {
                String h = html(mp.getBodyPart(i));
                if (h != null) {
                    return h;
                }
            }
        }
        return null;
    }

    /** Extracts vacancies from the e-mail HTML: link (also inside a tracking link), title, nearby text. */
    static List<Job> parse(String html, Alert alert) {
        Pattern link = Pattern.compile(alert.linkPattern());
        Document doc = Jsoup.parse(html);
        Map<String, Job> byUrl = new LinkedHashMap<>();
        for (Element a : doc.select("a[href]")) {
            String href = a.attr("href");
            Matcher m = link.matcher(href);
            if (!m.find()) {
                m = link.matcher(URLDecoder.decode(href, StandardCharsets.UTF_8));
                if (!m.find()) {
                    continue;
                }
            }
            String url = m.group();
            String title = a.text().strip();
            Job existing = byUrl.get(url);
            if (title.length() < 4 && existing != null) {
                continue;
            }
            if (existing != null && existing.title().length() >= title.length()) {
                continue;
            }
            byUrl.put(url, new Job("email-" + alert.name(), url,
                    title.length() < 4 ? slugTitle(url) : title, null, around(a)));
        }
        return new ArrayList<>(byUrl.values());
    }

    /** Text of the nearest block around the link (company, city and salary are usually next to it). */
    private static String around(Element a) {
        Element e = a;
        for (int i = 0; i < 4 && e.parent() != null; i++) {
            e = e.parent();
            if (e.text().length() > a.text().length() + 30) {
                break;
            }
        }
        String text = e.text();
        return text.length() > DESCRIPTION_LIMIT ? text.substring(0, DESCRIPTION_LIMIT) : text;
    }

    private static String slugTitle(String url) {
        String slug = url.substring(url.lastIndexOf('/') + 1);
        int comma = slug.indexOf(',');
        return (comma > 0 ? slug.substring(0, comma) : slug).replace('-', ' ');
    }
}
