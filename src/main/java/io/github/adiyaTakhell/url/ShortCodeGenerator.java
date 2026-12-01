package io.github.adiyaTakhell.url;

/**
 * Strategy interface for generating short URL codes.
 * Conforms to the GoF Strategy Pattern, encapsulating interchangeable short code generation algorithms.
 */
public interface ShortCodeGenerator {

    int DEFAULT_LENGTH = 7;

    String generate();

    String generate(int length);
}
