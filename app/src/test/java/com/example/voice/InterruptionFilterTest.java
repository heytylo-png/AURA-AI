package com.example.voice;

import org.junit.Test;
import static org.junit.Assert.*;

public class InterruptionFilterTest {
    private static InterruptionFilter sample() {
        return new InterruptionFilter("He asked for two, but his entire job is to sit on my desk.",
                "One peanut a day.");
    }

    @Test public void speakerEchoCanStartAnywhereOrCrossTheSegmentBoundary() {
        InterruptionFilter f = sample();
        for (String echo : new String[] {"his ENTIRE job!", "peanut a day", "a day he asked for",
                "he asked four two", "his entire new job", "sit my desk", "the entire job is to sit"}) {
            assertNull(echo, f.evaluate(echo, false));
            assertNull(echo, f.evaluate(echo, false));
            assertNull(echo, f.evaluate(echo, true));
        }
        InterruptionFilter command = new InterruptionFilter("Wait a second. Stop talking.", null);
        assertNull(command.evaluate("Stop!", true));
        assertNull(command.evaluate("wait", true));
        assertNull(command.evaluate("wait a second", true));
        assertNull(new InterruptionFilter("What happened?", "").evaluate("what happens", true));
    }

    @Test public void ignoresBackchannelsAndNoiseButAcceptsClearCommands() {
        InterruptionFilter f = sample();
        for (String noise : new String[] {null, "", " ?", "yeah!", "sure", "uh-huh", "ha ha!", "hahaha",
                "mm-hmm", "[laughter]", "yeah okay", "thanks", "got it", "sounds good", "the crow",
                "hmm", "I was", "You know", "great yeah", "noise"}) {
            assertNull(noise, f.evaluate(noise, true));
        }
        for (String interrupt : new String[] {"Wait.", "STOP!", "Hold on", "Star, please pause.",
                "Why though?", "I meant the other one.", "Yeah, but why did he ask?"}) {
            assertEquals(interrupt, f.evaluate(interrupt, true));
        }
    }

    @Test public void onlyStablePartialTextMayCutInAndFinalReplacesIt() {
        InterruptionFilter f = sample();
        assertNull(f.evaluate("I meant the", false));
        assertNull(f.evaluate("I think the", false));
        assertEquals("I think the other one", f.evaluate("I think the other one", false));
        assertEquals("I think the blue one.", f.evaluate("I think the blue one.", true));
        assertNull(f.evaluate("I think the blue one.", false));
        assertNull(f.evaluate("stop", false));
        assertEquals("stop", f.evaluate("stop", false));
        assertNull(f.evaluate("yeah", true));
        assertNull(f.evaluate("wait", false));
        assertEquals("wait what happened", f.evaluate("wait what happened", false));
    }

    @Test public void stripsEchoAndPreservesTheUsersActualWords() {
        InterruptionFilter f = sample();
        assertEquals("Stop!", f.evaluate("On my desk. Stop!", true));
        assertEquals("Hold on, which day?", f.evaluate("One peanut a day. Hold on, which day?", true));
        assertEquals("I didn’t mean that!", f.evaluate("his entire job — I didn’t mean that!", true));
        assertEquals("Wait, what happened?", f.evaluate("he asked four two Wait, what happened?", true));
        assertNull(f.evaluate("sit on my desk yeah", true));
        assertNull(f.evaluate("my desk. Uh-huh.", true));
    }

    @Test public void onlyPlaybackCommandsAreConsumedLocally() {
        for (String words : new String[] {"Stop!", "stop, please.", "Please Star, stop.",
                "Hold on.", "Can you please stop talking?", "Star, could you pause?",
                "Star, wait!", "one second", "hang on"}) {
            assertEquals(words, sample().evaluate(words, true));
            assertEquals(true, InterruptionFilter.playbackOnly(words));
        }
        for (String words : new String[] {"Wait, I meant tomorrow.", "Can you stop by tomorrow?",
                "Stop talking about that.", "Hold on, why?"}) {
            assertEquals(words, sample().evaluate(words, true));
            assertEquals(false, InterruptionFilter.playbackOnly(words));
        }
    }

    @Test public void spokenAmountsAreNotNewMessages() {
        InterruptionFilter f = new InterruptionFilter("The price is $12.50 today. It changed by 20%.", "");
        for (String words : new String[]{"The price is twelve dollars and fifty cents",
                "It changed by twenty percent", "twelve dollars and fifty cents today"}) {
            assertNull(f.evaluate(words, false));
            assertNull(f.evaluate(words, false));
            assertNull(f.evaluate(words, true));
        }
        assertEquals("Wait, I meant tomorrow.", f.evaluate(
                "The price is twelve dollars and fifty cents. Wait, I meant tomorrow.", true));
        assertEquals("I actually need three.", f.evaluate("I actually need three.", true));
    }

    @Test public void aSingleSubstitutedWordInAnEchoDoesNotTakeTheTurn() {
        String line = "He asked for two but his entire job is to sit on my desk and judge the lighting. "
                + "What happened to the other one? Can you bring it back? Hold on for a bit.";
        InterruptionFilter f = new InterruptionFilter(line, "He's my art director.");
        String[] words = line.split(" ");
        int cases = 0;
        // Every contiguous span of at least two words, once for each error position.
        for (int start = 0; start < words.length; start++) {
            for (int end = start + 2; end <= words.length; end++) {
                for (int i = start; i < end; i++) {
                    String[] sample = java.util.Arrays.copyOfRange(words, start, end);
                    sample[i - start] = "misprediction";
                    String echo = String.join(" ", sample);
                    assertNull(echo, f.evaluate(echo, true));
                    cases++;
                }
            }
        }
        assertEquals(7106, cases);
    }
}
