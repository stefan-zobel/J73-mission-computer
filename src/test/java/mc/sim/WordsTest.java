package mc.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** The encodings of the data words. */
class WordsTest {

    @Test
    void fixedWords() {
        assertEquals(0x0180, Words.fixed(1.5, 8));
        assertEquals(0xFF80, Words.fixed(-0.5, 8));
        assertEquals(-0.5, Words.fixed(0xFF80, 8));
        assertEquals(3000.5, Words.fixed(Words.fixed(3000.5, 1), 1));
        assertEquals(0x7FFF, Words.fixed(1e9, 1), "a value above the range is the largest word");
        assertEquals(0x8000, Words.fixed(-1e9, 1), "a value below the range is the smallest word");
    }

    @Test
    void doubleWords() {
        int[] w = new int[3];
        Words.fixed32(-1500.25, 11, w, 1);
        assertEquals(-1500.25, Words.fixed32(w[1], w[2], 11));
        Words.fixed32(21500.0, 11, w, 0);
        assertEquals(21500 * 2048 >>> 16, w[0]);
        assertEquals(21500 * 2048 & 0xFFFF, w[1]);
    }

    @Test
    void angles() {
        assertEquals(0x4000, Words.angle(Math.PI / 2));
        assertEquals(0xC000, Words.angle(-Math.PI / 2));
        assertEquals(0x8000, Words.angle(Math.PI), "180 degrees wraps to -180 degrees");
        assertEquals(-Math.PI, Words.angle(0x8000));
        assertEquals(Math.PI / 4, Words.angle(Words.angle(Math.PI / 4)), 1e-12);
    }
}
