package io.github.adiyaTakhell.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;

@Component
public class JwtAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private static final Logger logger = LoggerFactory.getLogger(JwtAuthenticationEntryPoint.class);

    private final JsonMapper jsonMapper;

    public JwtAuthenticationEntryPoint() {
        this(null);
    }

    @Autowired(required = false)
    public JwtAuthenticationEntryPoint(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper != null ? jsonMapper : SecurityResponseUtils.defaultJsonMapper();
    }

    @Override
    public void commence(HttpServletRequest request,
                         HttpServletResponse response,
                         AuthenticationException authException) throws IOException, ServletException {
        logger.warn("Unauthorized request at {}: {}",
                request.getRequestURI(),
                authException != null ? authException.getMessage() : "no authentication details");
        SecurityResponseUtils.writeErrorResponse(
                request,
                response,
                jsonMapper,
                HttpStatus.UNAUTHORIZED,
                "Full authentication is required to access this resource"
        );
    }
}
