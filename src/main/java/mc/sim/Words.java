package mc.sim;

/**
 * The encodings of the data words on the bus (docs/icd.md). A word has 16 bits; a fixed value is a
 * two's complement integer scaled by a power of two, and an angle is a fraction of a half circle.
 */
final class Words {

    private Words() {}

    /** A value as a signed fixed word with the given number of fraction bits, limited to the range of the word. */
    static int fixed(double value, int fractionBits) {
        long scaled = Math.round(value * (1L << fractionBits));
        return (int) Math.max(-32768, Math.min(32767, scaled)) & 0xFFFF;
    }

    /** The value of a signed fixed word. */
    static double fixed(int word, int fractionBits) {
        return (short) word / (double) (1L << fractionBits);
    }

    /** A value as a signed fixed double word, the more significant word first. */
    static void fixed32(double value, int fractionBits, int[] words, int at) {
        long scaled = Math.round(value * (1L << fractionBits));
        int bits = (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, scaled));
        words[at] = bits >>> 16;
        words[at + 1] = bits & 0xFFFF;
    }

    /** The value of a signed fixed double word. */
    static double fixed32(int high, int low, int fractionBits) {
        return (high << 16 | low & 0xFFFF) / (double) (1L << fractionBits);
    }

    /** An angle in radians as a binary angle: the word is the angle divided by pi, scaled by 2**15. */
    static int angle(double radians) {
        return (int) Math.round(radians / Math.PI * 32768.0) & 0xFFFF;
    }

    /** The angle of a binary angle in radians, from -pi up to pi. */
    static double angle(int word) {
        return (short) word / 32768.0 * Math.PI;
    }
}
