package com.example.voice;

import org.junit.Test;
import static org.junit.Assert.*;

public class SpokenOpeningTest {
    @Test public void waitsForAnotherWordAndStaysStableOnCumulativeSnapshots() {
        String text = "  You're   right.   I missed that.";
        int ready = text.indexOf("I") + 1;
        for (int i = 0; i <= text.length(); i++) {
            assertEquals(i < ready ? null : "You're right.", SpokenOpening.find(text.substring(0, i)));
        }
        assertEquals("Why?", SpokenOpening.find("Why?\n\nBecause."));
        assertEquals("Good!", SpokenOpening.find("Good! Tell me more."));
        assertNull(SpokenOpening.find(null));
        assertNull(SpokenOpening.find("One sentence only."));
    }

    @Test public void skipsAmbiguousStops() {
        assertNull(SpokenOpening.find("Dr. Ray"));
        assertNull(SpokenOpening.find("He lives in the U.S. Near"));
        assertNull(SpokenOpening.find("Well... Maybe."));
        assertNull(SpokenOpening.find("Well… Maybe."));
        assertEquals("Ask Dr. A. Lee.", SpokenOpening.find("Ask Dr. A. Lee. She knows."));
        assertEquals("Try the U.S. office.", SpokenOpening.find("Try the U.S. office. They can help."));
        assertEquals("I paid 3.14 today.", SpokenOpening.find("I paid 3.14 today. It worked."));
    }

    @Test public void structuredOrUnfinishedTextWaitsForCompletion() {
        for (String text : new String[] {"# Header. Next", "1. Item. Next", "**Yes.** Next", "Read `code`. Next",
                "Visit https://example.com. Next", "Use example.org. Next", "Read [this](url). Next",
                "Sure. <<feel:happy", "Sure <<outfit:coat. Next", "Sure. <"}) {
            assertNull(text, SpokenOpening.find(text));
        }
    }

    @Test public void enforcesLengthWithoutCuttingTheOpener() {
        StringBuilder s = new StringBuilder();
        while (s.length() < 219) s.append('a');
        assertEquals(s + ".", SpokenOpening.find(s + ". Next."));
        assertNull(SpokenOpening.find(s + "a. Next."));
    }

    @Test public void finalRemainderNeverRepeatsOrCutsThroughAChangedWord() {
        assertEquals("Right. Again.", SpokenOpening.remainder("Right.", "Right. Right. Again."));
        assertEquals("", SpokenOpening.remainder("Right.", "Right."));
        assertEquals("", SpokenOpening.remainder("Right.", "Right... Maybe."));
        assertEquals("", SpokenOpening.remainder("Right.", "Changed. Something else."));
        assertEquals("", SpokenOpening.remainder(null, "Something else."));
    }
}
