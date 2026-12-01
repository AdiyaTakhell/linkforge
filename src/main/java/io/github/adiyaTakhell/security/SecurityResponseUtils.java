package io.github.adiyaTakhell.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.json.ProblemDetailJacksonMixin;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;

/**
 * Shared utilities for creating and writing RFC 9457 {@link ProblemDetail} error responses
 * consistently across MVC exception handlers and servlet security/rate-limiting filters.
 */
public final class SecurityResponseUtils {

    private SecurityResponseUtils() {
    }

    public static JsonMapper defaultJsonMapper() {
        return JsonMapper.builder()
                .addMixIn(ProblemDetail.class, ProblemDetailJacksonMixin.class)
                .build();
    }

    public static ProblemDetail createProblemDetail(HttpStatus status, String detail, HttpServletRequest request) {
        return createProblemDetail(status, detail, request, null);
    }

    public static ProblemDetail createProblemDetail(
            HttpStatus status,
            String detail,
            HttpServletRequest request,
            Map<String, String> validationErrors
    ) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(status.getReasonPhrase());
        if (request != null && request.getRequestURI() != null && !request.getRequestURI().isBlank()) {
            try {
                problem.setInstance(URI.create(request.getRequestURI()));
            } catch (IllegalArgumentException ignored) {
                problem.setProperty("path", request.getRequestURI());
            }
        }
        problem.setProperty("timestamp", Instant.now().toString());
        if (validationErrors != null && !validationErrors.isEmpty()) {
            problem.setProperty("validationErrors", validationErrors);
        }
        return problem;
    }

    public static void writeErrorResponse(
            HttpServletRequest request,
            HttpServletResponse response,
            JsonMapper jsonMapper,
            HttpStatus status,
            String message
    ) throws IOException {
        ProblemDetail problem = createProblemDetail(status, message, request);
        JsonMapper mapper = jsonMapper != null ? jsonMapper : defaultJsonMapper();

        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        mapper.writeValue(response.getOutputStream(), problem);
        response.flushBuffer();
    }
}
