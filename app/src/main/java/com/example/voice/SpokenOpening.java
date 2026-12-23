package com.example.voice;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds one stable plain-text opener in a cumulative, tag-stripped reply. */
public final class SpokenOpening {
    private SpokenOpening() {}

    private static final int LIMIT = 220;
    private static final Pattern SPACE = Pattern.compile("\\s+");
    private static final Pattern END = Pattern.compile("[.!?][”’\"']?(?=\\s+\\p{L})");
    private static final Pattern PLAIN = Pattern.compile(
            "[\\p{L}“\"][\\p{L}\\p{M}\\p{Nd} ,.'’“”\"–—-]*[.!?][”’\"']?");
    private static final Pattern ABBREVIATION = Pattern.compile(
            "(?i)(?:^|[^\\p{L}])(?:\\p{L}|mr|mrs|ms|dr|prof|sr|jr|st|rev|gen|lt|sgt|capt|"
            + "vs|etc|fig|vol|dept|approx|inc|ltd|co|jan|feb|mar|apr|jun|jul|aug|sep|sept|oct|nov|dec)\\.$");

    /** Null means wait for more text or use the normal completed-reply path. */
    public static String find(String snapshot) {
        if (snapshot == null || snapshot.isEmpty()) return null;
        // Bound the work on every token. Never synthesize a truncated word.
        String text = SPACE.matcher(snapshot.substring(0, Math.min(snapshot.length(), LIMIT + 8)))
                .replaceAll(" ").trim();
        Matcher end = END.matcher(text);
        while (end.find() && end.end() <= LIMIT) {
            String first = text.substring(0, end.end());
            if (ABBREVIATION.matcher(first).find()) continue;
            if (!PLAIN.matcher(first).matches() || first.contains("..")) return null;
            // An internal dot is safe in 3.14 or a dotted initial, not in a hostname.
            for (int i = 1; i < end.start(); i++) {
                if (first.charAt(i) != '.') continue;
                char before = first.charAt(i - 1), after = first.charAt(i + 1);
                if (after == ' ' || (Character.isDigit(before) && Character.isDigit(after))) continue;
                if (Character.isLetter(before) && Character.isLetter(after)
                        && (i == 1 || !Character.isLetter(first.charAt(i - 2)))
                        && i + 2 < first.length() && first.charAt(i + 2) == '.') continue;
                return null;
            }
            return first;
        }
        return null;
    }

    /** Only continue an exact, whole-sentence prefix. Never replay or guess after a rewrite. */
    public static String remainder(String first, String plainFinal) {
        if (first == null || first.isEmpty() || plainFinal == null || !plainFinal.startsWith(first)) return "";
        int n = first.length();
        if (plainFinal.length() == n || !Character.isWhitespace(plainFinal.charAt(n))) return "";
        return plainFinal.substring(n).trim();
    }
}
