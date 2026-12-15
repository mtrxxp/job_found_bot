package dev.jobbot.source;

/**
 * A vacancy. {@code level} and {@code location} are filled in when the source knows them exactly
 * (a filter on the site or the vacancy page); otherwise they are empty and the filter looks for words in the text.
 */
public record Job(String source, String url, String title, String company, String description,
                  String level, String location) {

    public Job(String source, String url, String title, String company, String description) {
        this(source, url, title, company, description, null, null);
    }

    public Job withDetails(String company, String description, String level, String location) {
        return new Job(source, url, title,
                company == null || company.isBlank() ? this.company : company,
                description == null || description.isBlank() ? this.description : description,
                level == null || level.isBlank() ? this.level : level,
                location == null || location.isBlank() ? this.location : location);
    }

    /** The whole vacancy text, used for keyword search. */
    public String searchableText() {
        return String.join(" ",
                nz(title), nz(company), nz(location), nz(level), nz(description));
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
