package io.github.adiyaTakhell.url;

public interface ShortCodeGenerator {

    int DEFAULT_LENGTH = 7;

    String generate();

    String generate(int length);
}
