package com.example.voice;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One recognition pass during playback. This compares text, not speaker identities. */
public final class InterruptionFilter {
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+(?:['’][\\p{L}\\p{N}]+)*");
    private static final Pattern FILLER = Pattern.compile(
            "ye+a+h*|yep|yup|yes|ok(?:ay)?|sure|right|true|exactly|wow|cool|nice|great|thanks|"
            + "oh+|ah+|u+h+|hu+h|u+m+|h?m+|m+h+m+|ha+h*|(?:ha|he){2,}h*|lol|laughter|laughs?|"
            + "laughing|music|noise|inaudible|applause");
    private static final Pattern ACK = Pattern.compile(
            "(?:oh |yeah |okay )?(?:got it|i see|i know|sounds good|go on|keep going|thats right|"
            + "all right|thank you(?: very much)?|i get it|that makes sense|of course|fair enough)");
    private static final String ADDRESS =
            "(?:(?:hey |please )?star )?(?:(?:can|could|would) you )?(?:please )?";
    private static final Pattern PLAYBACK_ONLY = Pattern.compile(ADDRESS
            + "(?:stop(?: talking| speaking| it)?|pause|wait|hold on|hang on|one sec(?:ond)?)(?: please)?");
    private static final Pattern COMMAND = Pattern.compile(
            "^" + ADDRESS + "(?:stop|wait|pause|hold on|hang on|"
            + "one second|one sec|excuse me|slow down|go back|start over|let me speak)(?: |$)");
    private static final Pattern SHORT_QUESTION = Pattern.compile(
            "(?:who|what|when|where|why|which|how) .+|i disagree|say again|not that|wrong one");

    private static final Pattern NUMBER = Pattern.compile(
            "[0-9]+|zero|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|"
            + "thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|twenty|thirty|"
            + "forty|fifty|sixty|seventy|eighty|ninety|hundred|thousand|million|billion");
    private static final Pattern UNIT = Pattern.compile("dollars?|cents?|point|percent|pounds?|euros?");

    private final String[] playback;
    private final String[] numericPlayback;
    private String[] previousPartial;

    public InterruptionFilter(String current, String previous) {
        // Join adjacent segments so a recognizer spanning their boundary still sees one echo.
        String text = (previous == null ? "" : previous) + " " + (current == null ? "" : current);
        ArrayList<String> words = new ArrayList<>();
        Matcher matcher = WORD.matcher(text);
        while (matcher.find()) words.add(key(matcher.group()));
        playback = words.toArray(new String[0]);
        numericPlayback = text.codePoints().anyMatch(Character::isDigit)
                ? compactNumbers(words, null).toArray(new String[0]) : null;
    }

    private static String key(String word) {
        return word.toLowerCase(Locale.ROOT).replace("’", "").replace("'", "");
    }

    /**
     * Recognizer callbacks replace the hypothesis. A partial is a stop signal only.
     * Send only a non-null final result, which can contain a correction or more words.
     */
    public String evaluate(String heard, boolean isFinal) {
        String[] last = previousPartial;
        previousPartial = null;
        if (heard == null || heard.length() > 1500) return null;
        ArrayList<String> words = new ArrayList<>();
        ArrayList<Integer> starts = new ArrayList<>();
        Matcher matcher = WORD.matcher(heard);
        while (matcher.find()) {
            words.add(key(matcher.group()));
            starts.add(matcher.start());
        }
        int skip = echoPrefix(words, playback);
        if (numericPlayback != null && skip < words.size()) {
            ArrayList<Integer> offsets = new ArrayList<>();
            ArrayList<String> compact = compactNumbers(words, offsets);
            offsets.add(words.size());
            skip = Math.max(skip, offsets.get(echoPrefix(compact, numericPlayback)));
        }
        if (skip == words.size()) return null;
        String[] user = words.subList(skip, words.size()).toArray(new String[0]);
        int meaningful = 0;
        for (String w : user) if (!FILLER.matcher(w).matches()) meaningful++;
        if (meaningful == 0) return null;
        String phrase = join(user);
        if (ACK.matcher(phrase).matches()) return null;
        boolean command = COMMAND.matcher(phrase).find();
        if (!command && (meaningful < 2 ||
                (meaningful == 2 && !SHORT_QUESTION.matcher(phrase).matches()))) return null;
        if (!isFinal) {
            previousPartial = user;
            int stable = 0;
            while (last != null && stable < Math.min(last.length, user.length)
                    && last[stable].equals(user[stable])) stable++;
            // Do not cut playback for a lone provisional result or an evolving fragment.
            if (command ? stable == 0 || !COMMAND.matcher(join(Arrays.copyOf(user, stable))).find()
                        : stable < 3) return null;
        }
        return skip == 0 ? heard.trim() : heard.substring(starts.get(skip)).trim();
    }

    /** A bare playback control never becomes a chat message, even with dictated punctuation. */
    public static boolean playbackOnly(String heard) {
        StringBuilder phrase = new StringBuilder();
        Matcher matcher = WORD.matcher(heard);
        while (matcher.find()) {
            if (phrase.length() > 0) phrase.append(' ');
            phrase.append(key(matcher.group()));
        }
        return PLAYBACK_ONLY.matcher(phrase).matches();
    }

    // The synthesizer can read "$12.50" as "twelve dollars and fifty cents".
    // Compare a second time with numbers collapsed, keeping the original cut point.
    private static ArrayList<String> compactNumbers(ArrayList<String> words, ArrayList<Integer> offsets) {
        ArrayList<String> out = new ArrayList<>();
        boolean inNumber = false;
        for (int i = 0; i < words.size(); i++) {
            String word = words.get(i);
            boolean number = NUMBER.matcher(word).matches();
            if (inNumber && (number || UNIT.matcher(word).matches() ||
                    (word.equals("and") && i + 1 < words.size() &&
                            NUMBER.matcher(words.get(i + 1)).matches()))) continue;
            inNumber = number;
            out.add(number ? "#" : word);
            if (offsets != null) offsets.add(i);
        }
        return out;
    }

    private static String join(String[] words) {
        StringBuilder out = new StringBuilder();
        for (String w : words) {
            if (out.length() > 0) out.append(' ');
            out.append(w);
        }
        return out.toString();
    }

    /**
     * Word edit distance against any contiguous span of the spoken text, using two
     * rows. Free starts allow the mic to open mid-sentence. A fuzzy prefix must end
     * in a match, so a new word following an echo stays part of the interruption.
     */
    private static int echoPrefix(ArrayList<String> words, String[] playback) {
        int[] prev = new int[playback.length + 1], row = new int[prev.length];
        int skip = 0;
        for (int n = 1; n <= words.size(); n++) {
            String word = words.get(n - 1);
            int best = row[0] = n;
            int matched = n;
            for (int j = 1; j < row.length; j++) {
                boolean same = word.equals(playback[j - 1]);
                row[j] = same ? prev[j - 1]
                        : 1 + Math.min(prev[j - 1], Math.min(prev[j], row[j - 1]));
                best = Math.min(best, row[j]);
                if (same) matched = Math.min(matched, row[j]);
            }
            int errors = n >= 3 ? Math.max(1, n / 4) : 0;
            if (n == words.size() && (best <= errors || (n == 2 && best == 1))) {
                // "On my desk. Stop!" looks like a single insertion. Honor a clear
                // command after an echo only if playback didn't contain it too.
                if (best > 0 && n - skip <= 2) {
                    String tail = join(words.subList(skip, n).toArray(new String[0]));
                    if (COMMAND.matcher(tail).matches()
                            && (n - skip == 2 || !Arrays.asList(playback).contains(word))) return skip;
                }
                return n;
            }
            if (n >= 2 && matched <= errors) skip = n;
            int[] tmp = prev;
            prev = row;
            row = tmp;
        }
        return skip;
    }
}
