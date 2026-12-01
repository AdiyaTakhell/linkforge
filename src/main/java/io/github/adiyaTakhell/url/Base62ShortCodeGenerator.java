package io.github.adiyaTakhell.url;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;

/**
 * Base62-based short code generator implementing the GoF Strategy Pattern.
 * Leverages Base62 encoding utility for short code generation.
 */
@Component
public class Base62ShortCodeGenerator implements ShortCodeGenerator {

    private final SecureRandom random = new SecureRandom();

    @Override
    public String generate() {
        return generate(DEFAULT_LENGTH);
    }

    @Override
    public String generate(int length) {
        if (length <= 0) {
            throw new IllegalArgumentException("Length must be positive: " + length);
        }
        long value = random.nextLong() & Long.MAX_VALUE;
        String encoded = Base62.encode(value);
        if (encoded.length() >= length) {
            return encoded.substring(0, length);
        }
        return String.format("%" + length + "s", encoded).replace(' ', '0');
    }
}
