package io.github.adiyaTakhell.url;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class Base62Test {

    @Test
    @DisplayName("Should encode 0 to '0'")
    void encodeZero() {
        assertThat(Base62.encode(0)).isEqualTo("0");
    }

    @Test
    @DisplayName("Should encode 1 to '1'")
    void encodeOne() {
        assertThat(Base62.encode(1)).isEqualTo("1");
    }

    @Test
    @DisplayName("Should encode 61 to 'Z'")
    void encode61() {
        assertThat(Base62.encode(61)).isEqualTo("Z");
    }

    @Test
    @DisplayName("Should encode 62 to '10'")
    void encode62() {
        assertThat(Base62.encode(62)).isEqualTo("10");
    }

    @ParameterizedTest
    @ValueSource(longs = {1L, 42L, 999L, 125934211L, 9876543210L, Long.MAX_VALUE})
    @DisplayName("Encoding and then decoding should return original number")
    void roundTripEncoding(long number) {
        String encoded = Base62.encode(number);
        long decoded = Base62.decode(encoded);
        assertThat(decoded).isEqualTo(number);
    }

    @Test
    @DisplayName("Should throw exception when encoding negative number")
    void encodeNegative_ThrowsException() {
        assertThatThrownBy(() -> Base62.encode(-1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Should throw exception when decoding invalid string")
    void decodeInvalidString_ThrowsException() {
        assertThatThrownBy(() -> Base62.decode("invalid!chars"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Should throw IllegalArgumentException when decoding overflows signed 64-bit long")
    void decodeOverflow_ThrowsException() {
        assertThatThrownBy(() -> Base62.decode("ZZZZZZZZZZZ"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("overflows");
    }
}
