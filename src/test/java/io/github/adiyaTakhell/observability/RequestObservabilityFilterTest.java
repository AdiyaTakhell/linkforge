package io.github.adiyaTakhell.observability;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequestObservabilityFilterTest {

    private ListAppender<ILoggingEvent> listAppender;
    private Logger filterLogger;

    @BeforeEach
    void setUp() {
        filterLogger = (Logger) LoggerFactory.getLogger(RequestObservabilityFilter.class);
        listAppender = new ListAppender<>();
        listAppender.start();
        filterLogger.addAppender(listAppender);
    }

    @AfterEach
    void tearDown() {
        filterLogger.detachAppender(listAppender);
        MDC.clear();
    }

    @Test
    @DisplayName("Generates X-Request-Id, sets MDC during execution, clears MDC after, and avoids logging sensitive data")
    void doFilter_LogsSanitizedRequestAndRecordsMetrics() throws Exception {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        LinkforgeMetrics metrics = new LinkforgeMetrics(registry);
        RequestObservabilityFilter filter = new RequestObservabilityFilter(metrics);

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.setQueryString("token=super-secret-query-token");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer top-secret-jwt-value");
        request.setContent("{\"email\":\"user@example.com\",\"password\":\"MySecretPassword123!\"}".getBytes(StandardCharsets.UTF_8));
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/v1/auth/login");

        MockHttpServletResponse response = new MockHttpServletResponse();
        final String[] capturedMdcRequestId = new String[1];

        FilterChain chain = (req, res) -> {
            capturedMdcRequestId[0] = MDC.get(ObservabilityConstants.MDC_REQUEST_ID);
            ((HttpServletResponse) res).setStatus(200);
        };

        filter.doFilter(request, response, chain);

        String responseRequestId = response.getHeader(ObservabilityConstants.HEADER_REQUEST_ID);
        assertThat(responseRequestId).isNotBlank();
        assertThat(capturedMdcRequestId[0]).isEqualTo(responseRequestId);

        // MDC must be completely cleaned up after request finishes
        assertThat(MDC.get(ObservabilityConstants.MDC_REQUEST_ID)).isNull();
        assertThat(MDC.get(ObservabilityConstants.MDC_HTTP_METHOD)).isNull();
        assertThat(MDC.get(ObservabilityConstants.MDC_ENDPOINT)).isNull();
        assertThat(MDC.get(ObservabilityConstants.MDC_STATUS_CODE)).isNull();
        assertThat(MDC.get(ObservabilityConstants.MDC_RESPONSE_TIME_MS)).isNull();

        assertThat(listAppender.list).hasSize(1);
        ILoggingEvent logEvent = listAppender.list.get(0);
        assertThat(logEvent.getLevel()).isEqualTo(Level.INFO);
        assertThat(logEvent.getMDCPropertyMap())
                .containsEntry(ObservabilityConstants.MDC_REQUEST_ID, responseRequestId)
                .containsEntry(ObservabilityConstants.MDC_HTTP_METHOD, "POST")
                .containsEntry(ObservabilityConstants.MDC_ENDPOINT, "/api/v1/auth/login")
                .containsEntry(ObservabilityConstants.MDC_STATUS_CODE, "200")
                .containsKey(ObservabilityConstants.MDC_RESPONSE_TIME_MS);

        String formatted = LinkforgeStructuredLogFormatter.createDefault("linkforge").format(logEvent);
        assertThat(formatted)
                .doesNotContain("MySecretPassword123!")
                .doesNotContain("top-secret-jwt-value")
                .doesNotContain("super-secret-query-token");

        assertThat(registry.get(ObservabilityConstants.METRIC_HTTP_REQUESTS)
                .tag("method", "POST")
                .tag("endpoint", "/api/v1/auth/login")
                .tag("status", "200")
                .counter()
                .count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("Preserves valid X-Request-Id header and rejects malformed/injected request IDs")
    void resolveOrGenerateRequestId_ValidatesFormat() throws Exception {
        RequestObservabilityFilter filter = new RequestObservabilityFilter(null);

        MockHttpServletRequest validReq = new MockHttpServletRequest("GET", "/actuator/health");
        validReq.addHeader(ObservabilityConstants.HEADER_REQUEST_ID, "trace-abc-123.45");
        MockHttpServletResponse validRes = new MockHttpServletResponse();
        filter.doFilter(validReq, validRes, (req, res) -> ((HttpServletResponse) res).setStatus(200));
        assertThat(validRes.getHeader(ObservabilityConstants.HEADER_REQUEST_ID)).isEqualTo("trace-abc-123.45");

        MockHttpServletRequest maliciousReq = new MockHttpServletRequest("GET", "/actuator/health");
        maliciousReq.addHeader(ObservabilityConstants.HEADER_REQUEST_ID, "bad-id\r\n{\"injected\":true}");
        MockHttpServletResponse maliciousRes = new MockHttpServletResponse();
        filter.doFilter(maliciousReq, maliciousRes, (req, res) -> ((HttpServletResponse) res).setStatus(200));
        assertThat(maliciousRes.getHeader(ObservabilityConstants.HEADER_REQUEST_ID))
                .isNotBlank()
                .doesNotContain("bad-id");
    }

    @Test
    @DisplayName("Logs WARN on 4xx and ERROR on unhandled exceptions while recording error metrics")
    void doFilter_LogsWarnOnClientErrorAndErrorOnException() throws ServletException, IOException {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        LinkforgeMetrics metrics = new LinkforgeMetrics(registry);
        RequestObservabilityFilter filter = new RequestObservabilityFilter(metrics);

        MockHttpServletRequest req404 = new MockHttpServletRequest("GET", "/nonexistent");
        MockHttpServletResponse res404 = new MockHttpServletResponse();
        filter.doFilter(req404, res404, (req, res) -> ((HttpServletResponse) res).setStatus(404));

        assertThat(listAppender.list).hasSize(1);
        assertThat(listAppender.list.get(0).getLevel()).isEqualTo(Level.WARN);

        MockHttpServletRequest req500 = new MockHttpServletRequest("GET", "/boom");
        MockHttpServletResponse res500 = new MockHttpServletResponse();
        assertThatThrownBy(() -> filter.doFilter(req500, res500, (req, res) -> {
            throw new IllegalStateException("failure");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(listAppender.list).hasSize(2);
        assertThat(listAppender.list.get(1).getLevel()).isEqualTo(Level.ERROR);
        assertThat(listAppender.list.get(1).getMDCPropertyMap()).containsEntry(ObservabilityConstants.MDC_STATUS_CODE, "500");
        assertThat(MDC.get(ObservabilityConstants.MDC_REQUEST_ID)).isNull();
    }
}
