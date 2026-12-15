package dev.jobbot.storage;

import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** The "company + title" key for finding duplicates across sites and across ads of one company. */
public final class DedupeKey {

    private static final Set<String> COMPANY_NOISE = Set.of(
            "sp", "oo", "sa", "ltd", "llc", "gmbh", "inc", "spolka", "akcyjna", "oddzial", "polsce",
            "polska", "poland", "group", "agencja", "pracy");

    private DedupeKey() {}

    /** @return the key, or null when the company is unknown (duplicates are then not looked for) */
    public static String of(String company, String title) {
        String c = tokens(company, COMPANY_NOISE);
        if (c.isEmpty() || title == null) {
            return null;
        }
        String t = title;
        int at = t.indexOf(" @ ");
        if (at >= 0) {
            t = t.substring(0, at);
        }
        t = t.replaceAll("\\(.*?\\)|\\[.*?]", " ");
        String tt = tokens(t, Set.of("mf", "km", "fm", "kmx"));
        return tt.isEmpty() ? null : c + "|" + tt;
    }

    private static String tokens(String s, Set<String> noise) {
        if (s == null) {
            return "";
        }
        String folded = java.text.Normalizer.normalize(s.toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replace('ł', 'l');
        return Stream.of(folded.split("[^a-z0-9]+"))
                .filter(w -> w.length() > 1 && !noise.contains(w))
                .collect(Collectors.joining(" "));
    }
}
