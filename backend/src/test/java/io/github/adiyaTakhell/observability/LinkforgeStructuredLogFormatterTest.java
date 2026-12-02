package io.github.adiyaTakhell.observability;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.LoggingEvent;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.env.MockEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class LinkforgeStructuredLogFormatterTest {

    private final JsonMapper objectMapper = JsonMapper.builder().build();

    @Test
    @DisplayName("Formats HTTP log event as single-line JSON with all required observability fields")
    void format_HttpLoggingEvent_EmitsConsistentJsonFields() throws Exception {
        MockEnvironment env = new MockEnvironment().withProperty("spring.application.name", "linkforge");
        LinkforgeStructuredLogFormatter formatter = new LinkforgeStructuredLogFormatter(env, null, null);

        Logger logger = (Logger) LoggerFactory.getLogger("io.github.adiyaTakhell.observability.RequestObservabilityFilter");
        LoggingEvent event = new LoggingEvent("fqcn", logger, Level.INFO, "HTTP request completed", null, null);
        event.setMDCPropertyMap(Map.of(
                ObservabilityConstants.MDC_REQUEST_ID, "req-123",
                ObservabilityConstants.MDC_HTTP_METHOD, "POST",
                ObservabilityConstants.MDC_ENDPOINT, "/api/v1/public/urls",
                ObservabilityConstants.MDC_STATUS_CODE, "201",
                ObservabilityConstants.MDC_RESPONSE_TIME_MS, "18"
        ));

        String formatted = formatter.format(event);
        assertThat(formatted).endsWith("\n");

        JsonNode json = objectMapper.readTree(formatted);
        assertThat(json.get("timestamp").asText()).isNotBlank();
        assertThat(json.get("level").asText()).isEqualTo("INFO");
        assertThat(json.get("service").asText()).isEqualTo("linkforge");
        assertThat(json.get("requestId").asText()).isEqualTo("req-123");
        assertThat(json.get("httpMethod").asText()).isEqualTo("POST");
        assertThat(json.get("endpoint").asText()).isEqualTo("/api/v1/public/urls");
        assertThat(json.get("statusCode").asInt()).isEqualTo(201);
        assertThat(json.get("responseTimeMs").asLong()).isEqualTo(18L);
        assertThat(json.get("message").asText()).isEqualTo("HTTP request completed");
        assertThat(json.has("exception")).isFalse();
    }

    @Test
    @DisplayName("Omits absent HTTP MDC fields and includes formatted exception when throwable is present")
    void format_NonHttpErrorEvent_OmitsNullMdcAndIncludesException() throws Exception {
        LinkforgeStructuredLogFormatter formatter = LinkforgeStructuredLogFormatter.createDefault("linkforge");

        Logger logger = (Logger) LoggerFactory.getLogger(LinkforgeStructuredLogFormatterTest.class);
        LoggingEvent event = new LoggingEvent(
                "fqcn",
                logger,
                Level.ERROR,
                "Unexpected error",
                new IllegalStateException("boom"),
                null
        );

        String formatted = formatter.format(event);
        JsonNode json = objectMapper.readTree(formatted);

        assertThat(json.get("level").asText()).isEqualTo("ERROR");
        assertThat(json.get("service").asText()).isEqualTo("linkforge");
        assertThat(json.has("requestId")).isFalse();
        assertThat(json.has("httpMethod")).isFalse();
        assertThat(json.has("endpoint")).isFalse();
        assertThat(json.has("statusCode")).isFalse();
        assertThat(json.has("responseTimeMs")).isFalse();
        assertThat(json.get("exception").asText()).contains("IllegalStateException").contains("boom");
    }
}
