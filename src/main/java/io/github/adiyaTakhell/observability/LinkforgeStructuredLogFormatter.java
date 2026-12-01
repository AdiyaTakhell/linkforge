package io.github.adiyaTakhell.observability;

import ch.qos.logback.classic.pattern.ThrowableProxyConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;
import org.springframework.boot.json.JsonWriter;
import org.springframework.boot.logging.structured.JsonWriterStructuredLogFormatter;
import org.springframework.boot.logging.structured.StructuredLoggingJsonMembersCustomizer;
import org.springframework.core.env.Environment;

import java.time.Instant;
import java.util.Map;

/**
 * Spring Boot structured log formatter emitting single-line JSON log records
 * with consistent production observability fields.
 */
public class LinkforgeStructuredLogFormatter extends JsonWriterStructuredLogFormatter<ILoggingEvent> {

    private static final String DEFAULT_SERVICE_NAME = "linkforge";

    public LinkforgeStructuredLogFormatter(
            Environment environment,
            ThrowableProxyConverter throwableProxyConverter,
            StructuredLoggingJsonMembersCustomizer<?> customizer) {
        super(members -> configureMembers(members, resolveServiceName(environment), throwableProxyConverter), customizer);
    }

    static LinkforgeStructuredLogFormatter createDefault(String serviceName) {
        ThrowableProxyConverter converter = new ThrowableProxyConverter();
        converter.start();
        return new LinkforgeStructuredLogFormatter(serviceName, converter);
    }

    private LinkforgeStructuredLogFormatter(String serviceName, ThrowableProxyConverter throwableProxyConverter) {
        super(members -> configureMembers(members, serviceName, throwableProxyConverter), null);
    }

    private static String resolveServiceName(Environment environment) {
        if (environment == null) {
            return DEFAULT_SERVICE_NAME;
        }
        String name = environment.getProperty("spring.application.name", DEFAULT_SERVICE_NAME);
        return name.isBlank() ? DEFAULT_SERVICE_NAME : name;
    }

    private static void configureMembers(
            JsonWriter.Members<ILoggingEvent> members,
            String serviceName,
            ThrowableProxyConverter throwableProxyConverter) {
        members.add("timestamp", event -> Instant.ofEpochMilli(event.getTimeStamp()).toString());
        members.add("level", event -> event.getLevel() != null ? event.getLevel().toString() : "INFO");
        members.add("service", event -> serviceName);
        members.add("requestId", event -> mdcValue(event, ObservabilityConstants.MDC_REQUEST_ID)).whenNotNull();
        members.add("httpMethod", event -> mdcValue(event, ObservabilityConstants.MDC_HTTP_METHOD)).whenNotNull();
        members.add("endpoint", event -> mdcValue(event, ObservabilityConstants.MDC_ENDPOINT)).whenNotNull();
        members.add("statusCode", event -> parseInteger(mdcValue(event, ObservabilityConstants.MDC_STATUS_CODE))).whenNotNull();
        members.add("responseTimeMs", event -> parseLong(mdcValue(event, ObservabilityConstants.MDC_RESPONSE_TIME_MS))).whenNotNull();
        members.add("logger", ILoggingEvent::getLoggerName);
        members.add("thread", ILoggingEvent::getThreadName);
        members.add("message", ILoggingEvent::getFormattedMessage);
        members.add("exception", event -> formatThrowable(event, throwableProxyConverter)).whenNotNull();
    }

    private static String mdcValue(ILoggingEvent event, String key) {
        Map<String, String> mdc = event.getMDCPropertyMap();
        if (mdc == null) {
            return null;
        }
        String value = mdc.get(key);
        return (value == null || value.isEmpty()) ? null : value;
    }

    private static Integer parseInteger(String value) {
        if (value == null) {
            return null;
        }
        try {
            return Integer.valueOf(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static Long parseLong(String value) {
        if (value == null) {
            return null;
        }
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String formatThrowable(ILoggingEvent event, ThrowableProxyConverter converter) {
        if (event.getThrowableProxy() == null || converter == null) {
            return null;
        }
        String formatted = converter.convert(event);
        return (formatted == null || formatted.isBlank()) ? null : formatted;
    }
}
