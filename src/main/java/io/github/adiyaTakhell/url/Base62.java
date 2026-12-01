package io.github.adiyaTakhell.url;

/**
 * Base62 encoder/decoder for converting numeric sequence IDs into short URL codes.
 */
public final class Base62 {

    private static final String ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final int BASE = ALPHABET.length();

    private Base62() {
    }

    /**
     * Encodes a positive numeric identifier to a Base62 string.
     *
     * @param value numeric ID to encode
     * @return Base62-encoded string
     */
    public static String encode(long value) {
        if (value < 0) {
            throw new IllegalArgumentException("Cannot encode negative number: " + value);
        }
        if (value == 0) {
            return String.valueOf(ALPHABET.charAt(0));
        }

        StringBuilder sb = new StringBuilder();
        while (value > 0) {
            sb.append(ALPHABET.charAt((int) (value % BASE)));
            value /= BASE;
        }
        return sb.reverse().toString();
    }

    /**
     * Decodes a Base62 string back to its original numeric ID.
     *
     * @param str Base62-encoded string
     * @return decoded numeric ID
     */
    public static long decode(String str) {
        if (str == null || str.isEmpty()) {
            throw new IllegalArgumentException("Input string cannot be null or empty");
        }

        long result = 0;
        for (int i = 0; i < str.length(); i++) {
            int charIndex = ALPHABET.indexOf(str.charAt(i));
            if (charIndex == -1) {
                throw new IllegalArgumentException("Invalid Base62 character: " + str.charAt(i));
            }
            try {
                result = Math.addExact(Math.multiplyExact(result, BASE), charIndex);
            } catch (ArithmeticException ex) {
                throw new IllegalArgumentException("Base62 value overflows signed 64-bit integer: " + str, ex);
            }
        }
        return result;
    }
}
