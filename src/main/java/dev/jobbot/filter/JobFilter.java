package dev.jobbot.filter;

import dev.jobbot.config.JobsProperties;
import dev.jobbot.source.Job;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Rule-based filter for English and Polish: Java + (junior/trainee/młodszy/stażysta OR a "Java Developer" title)
 * + Warszawa/remote/zdalnie, without Senior/Starszy/Lead. Text and words are compared without diacritics
 * (młodszy = mlodszy) because Polish postings often omit them.
 * If the source knows the level exactly (job.level), the source decides.
 */
@Component
public class JobFilter {

    private final List<Pattern> tech;
    private final List<Pattern> level;
    private final List<Pattern> acceptedTitles;
    private final List<Pattern> excluded;
    private final List<Pattern> locations;

    public JobFilter(JobsProperties props) {
        JobsProperties.Filter f = props.filter();
        this.tech = patterns(f.requiredTech());
        this.level = patterns(f.requiredLevel());
        this.acceptedTitles = patterns(f.acceptedTitles());
        this.excluded = patterns(f.excludedLevel());
        this.locations = patterns(f.locations());
    }

    public boolean accept(Job job) {
        String text = fold(job.searchableText());
        String title = fold(job.title());
        return matchesAny(tech, text)
                && levelOk(job, text, title)
                && !matchesAny(excluded, title)
                && matchesAny(locations, text);
    }

    private boolean levelOk(Job job, String text, String title) {
        if (job.level() != null && !job.level().isBlank()) {
            return matchesAny(level, fold(job.level()));
        }
        return matchesAny(level, text) || (!acceptedTitles.isEmpty() && matchesAnyStrict(acceptedTitles, title));
    }

    private static boolean matchesAny(List<Pattern> patterns, String text) {
        return patterns.isEmpty() || matchesAnyStrict(patterns, text);
    }

    private static boolean matchesAnyStrict(List<Pattern> patterns, String text) {
        return patterns.stream().anyMatch(p -> p.matcher(text).find());
    }

    private static List<Pattern> patterns(List<String> words) {
        if (words == null) {
            return List.of();
        }
        return words.stream()
                .map(w -> Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(fold(w)) + "(?![\\p{L}\\p{N}])"))
                .toList();
    }

    /** Lower case and no diacritics: Łódź -> lodz, młodszy -> mlodszy, staż -> staz. */
    static String fold(String s) {
        if (s == null) {
            return "";
        }
        return Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replace('ł', 'l');
    }
}
