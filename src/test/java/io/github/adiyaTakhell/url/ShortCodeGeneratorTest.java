package io.github.adiyaTakhell.url;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ShortCodeGeneratorTest {

    private final ShortCodeGenerator generator = new RandomShortCodeGenerator();

    @Test
    @DisplayName("Default generate returns 7-character alphanumeric string")
    void generate_DefaultLength_ReturnsSevenAlphanumericChars() {
        String code = generator.generate();

        assertThat(code)
                .isNotNull()
                .hasSize(7)
                .matches("^[a-zA-Z0-9]{7}$");
    }

    @Test
    @DisplayName("Custom length generate returns requested length")
    void generate_CustomLength_ReturnsRequestedLength() {
        String code = generator.generate(10);

        assertThat(code)
                .isNotNull()
                .hasSize(10)
                .matches("^[a-zA-Z0-9]{10}$");
    }

    @Test
    @DisplayName("Non-positive length throws IllegalArgumentException")
    void generate_InvalidLength_ThrowsException() {
        assertThatThrownBy(() -> generator.generate(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> generator.generate(-1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Generates distinct random codes across multiple invocations")
    void generate_MultipleInvocations_ProducesUniqueCodes() {
        Set<String> codes = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            codes.add(generator.generate());
        }

        assertThat(codes).hasSize(100);
    }
}
