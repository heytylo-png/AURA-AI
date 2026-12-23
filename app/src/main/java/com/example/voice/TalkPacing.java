package com.example.voice;

import java.util.regex.Pattern;

/** The same conversational rhythm on Star's home screen and in hands-free Talk. */
public final class TalkPacing {
    private TalkPacing() {}

    private static final String STYLE =
            "You're speaking aloud in the current conversation. Keep your usual personality. "
            + "In casual conversation give one thought, usually a few words or one short sentence, "
            + "then leave space for the other person. A second sentence is fine when it adds something. "
            + "Skip recaps, repeated greetings and automatic follow-up questions. "
            + "When they ask for an explanation, instructions or a story, give the full answer in "
            + "natural spoken phrases. Keep important details and safety information. "
            + "Use plain speech without markdown, headings, links or emoji. ";

    public static final String HOME = STYLE
            + "The user tapped Talk. Anything needing approval waits in Chat. "
            + "Do not describe a pending action as completed.";

    public static final String HANDS_FREE = "TALK MODE: " + STYLE
            + "The user is hands-free. Avoid anything they need to look at or tap. "
            + "Anything needing approval waits until talk mode ends. Do not describe it as completed.";

    /** Driving owns the hands-free session even if a stale home flag is present. */
    public static String guide(boolean drive, boolean talk, boolean homeTalk) {
        if (drive) return talk ? HANDS_FREE : null;
        return homeTalk ? HOME : null;
    }

    // Exact matches only. A trailing comma or ellipsis may mean the speaker is continuing.
    private static final Pattern COMPLETE = Pattern.compile(
            "(?:yes|yeah|yep|no|nope|okay|ok|sure|thanks|thank\\s+you|go\\s+on|sounds\\s+good|why|how\\s+come)[.!?]?",
            Pattern.CASE_INSENSITIVE);

    /** The user-selected pause is always the minimum. Only apply this to one or two words. */
    public static long shortPauseMs(String words, long pauseMs, boolean talk) {
        if (talk && COMPLETE.matcher(words.trim()).matches()) return pauseMs;
        return 2 * pauseMs;
    }
}
