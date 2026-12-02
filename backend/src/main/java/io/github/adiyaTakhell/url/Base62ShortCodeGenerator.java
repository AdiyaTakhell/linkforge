package io.github.adiyaTakhell.url;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;

/**
 * Base62-based short code generator implementing the GoF Strategy Pattern.
 * Samples uniformly over {@code [0, 62^k)} per chunk so all Base62 characters
 * have uniform distribution without prefix-truncation bias.
 */
@Component
public class Base62ShortCodeGenerator implements ShortCodeGenerator {

    private static final int MAX_CHUNK_LENGTH = 10; // 62^10 fits comfortably in signed 64-bit long
    private static final long[] POW62 = buildPowersOf62();

    private final SecureRandom random = new SecureRandom();

    private static long[] buildPowersOf62() {
        long[] pow = new long[MAX_CHUNK_LENGTH + 1];
        pow[0] = 1L;
        for (int i = 1; i <= MAX_CHUNK_LENGTH; i++) {
            pow[i] = pow[i - 1] * 62L;
        }
        return pow;
    }

    @Override
    public String generate() {
        return generate(DEFAULT_LENGTH);
    }

    @Override
    public String generate(int length) {
        if (length <= 0) {
            throw new IllegalArgumentException("Length must be positive: " + length);
        }
        StringBuilder sb = new StringBuilder(length);
        int remaining = length;
        while (remaining > 0) {
            int chunkLen = Math.min(MAX_CHUNK_LENGTH, remaining);
            long value = random.nextLong(POW62[chunkLen]);
            String encoded = Base62.encode(value);
            for (int pad = chunkLen - encoded.length(); pad > 0; pad--) {
                sb.append('0');
            }
            sb.append(encoded);
            remaining -= chunkLen;
        }
        return sb.toString();
    }
}
