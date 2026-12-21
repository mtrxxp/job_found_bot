package dev.jobbot.source;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A salary range found in a vacancy text, e.g. "20 000 - 25 000 PLN" or "15k-20k PLN / month". Best effort: when the text has
 * no recognizable range, nothing is returned (an unknown salary never rejects a vacancy).
 */
public record Salary(String text, String currency, double minMonthly, double maxMonthly) {

    private static final String NUMBER = "(\\d{1,3}(?:[ \\u00a0.,]\\d{3})+|\\d+(?:[.,]\\d+)?\\s?k|\\d+)";
    private static final Pattern RANGE = Pattern.compile(NUMBER + "\\s*(?:[–—-]|to|do)\\s*" + NUMBER
            + "\\s*(PLN|zł|zl|EUR|€|USD|\\$|GBP|£|CHF)"
            + "(?:\\s*(?:/|per|na|\\s)\\s*(month|mies\\w*|hour|h|godz\\w*|year|rok|day|dzie\\w*)\\b)?",
            Pattern.CASE_INSENSITIVE);

    public static Optional<Salary> find(String text) {
        if (text == null) {
            return Optional.empty();
        }
        Matcher m = RANGE.matcher(text);
        while (m.find()) {
            double low = number(m.group(1));
            double high = number(m.group(2));
            if (low <= 0 || high < low) {
                continue;
            }
            String currency = currency(m.group(3));
            double factor = factor(m.group(4), high, currency);
            String shown = (m.group(0).replace('\u00a0', ' ').replaceAll("\\s+", " ")).strip();
            return Optional.of(new Salary(shown, currency, low * factor, high * factor));
        }
        return Optional.empty();
    }

    /** Monthly amount of an hourly, daily or yearly rate. */
    private static double factor(String unit, double high, String currency) {
        String u = unit == null ? "" : unit.toLowerCase();
        if (u.startsWith("h") || u.startsWith("godz")) {
            return 168;
        }
        if (u.startsWith("year") || u.startsWith("rok")) {
            return 1.0 / 12;
        }
        if (u.startsWith("day") || u.startsWith("dzie")) {
            return 21;
        }
        // no unit: a small PLN figure is an hourly rate, anything else is a month
        return unit == null && currency.equals("PLN") && high < 400 ? 168 : 1;
    }

    private static String currency(String raw) {
        return switch (raw.toLowerCase()) {
            case "pln", "zł", "zl" -> "PLN";
            case "€", "eur" -> "EUR";
            case "$", "usd" -> "USD";
            case "£", "gbp" -> "GBP";
            default -> raw.toUpperCase();
        };
    }

    private static double number(String raw) {
        String s = raw.toLowerCase().replace('\u00a0', ' ').strip();
        boolean thousand = s.endsWith("k");
        if (thousand) {
            s = s.substring(0, s.length() - 1).strip();
        }
        if (s.matches("\\d{1,3}([ .,]\\d{3})+")) {
            s = s.replaceAll("[ .,]", "");
        } else {
            s = s.replace(',', '.');
        }
        try {
            return Double.parseDouble(s) * (thousand ? 1000 : 1);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
