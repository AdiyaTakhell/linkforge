package io.github.adiyaTakhell.common;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.StringUtils;
import org.springframework.web.util.UriUtils;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Normalizes PostgreSQL connection URIs (such as Neon's {@code postgresql://user:pass@host/db?sslmode=require}
 * or {@code postgres://...}) into JDBC URLs accepted by {@code org.postgresql.Driver} while extracting embedded
 * credentials into {@code spring.datasource.username} / {@code spring.datasource.password} when not explicitly set.
 */
public class DatabaseUrlEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    static final String PROPERTY_SOURCE_NAME = "linkforgeDatabaseUrlNormalization";
    private static final String DATASOURCE_URL_PROP = "spring.datasource.url";
    private static final String DATASOURCE_USERNAME_PROP = "spring.datasource.username";
    private static final String DATASOURCE_PASSWORD_PROP = "spring.datasource.password";

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String rawUrl = resolvePropertySafely(environment, DATASOURCE_URL_PROP);
        if (!StringUtils.hasText(rawUrl)) {
            return;
        }

        NormalizedDatabaseUrl normalized = parsePostgresUrl(rawUrl.trim());
        if (normalized == null) {
            return;
        }

        Map<String, Object> overrides = new LinkedHashMap<>();
        overrides.put(DATASOURCE_URL_PROP, normalized.jdbcUrl());

        if (StringUtils.hasText(normalized.username())
                && !StringUtils.hasText(resolvePropertySafely(environment, DATASOURCE_USERNAME_PROP))) {
            overrides.put(DATASOURCE_USERNAME_PROP, normalized.username());
        }
        if (normalized.password() != null
                && !StringUtils.hasText(resolvePropertySafely(environment, DATASOURCE_PASSWORD_PROP))) {
            overrides.put(DATASOURCE_PASSWORD_PROP, normalized.password());
        }

        environment.getPropertySources().addFirst(new MapPropertySource(PROPERTY_SOURCE_NAME, overrides));
    }

    static NormalizedDatabaseUrl parsePostgresUrl(String rawUrl) {
        if (!StringUtils.hasText(rawUrl)) {
            return null;
        }

        String lower = rawUrl.toLowerCase(Locale.ROOT);
        boolean hadJdbcPrefix = lower.startsWith("jdbc:postgresql://");
        String parseTarget;
        if (hadJdbcPrefix) {
            parseTarget = rawUrl.substring("jdbc:".length());
        } else if (lower.startsWith("postgresql://")) {
            parseTarget = rawUrl;
        } else if (lower.startsWith("postgres://")) {
            parseTarget = "postgresql://" + rawUrl.substring("postgres://".length());
        } else {
            return null;
        }

        URI uri;
        try {
            uri = URI.create(parseTarget);
        } catch (IllegalArgumentException ex) {
            return null;
        }

        if (!StringUtils.hasText(uri.getHost())) {
            return null;
        }

        String rawUserInfo = uri.getRawUserInfo();
        if (hadJdbcPrefix && !StringUtils.hasText(rawUserInfo)) {
            // Already a valid jdbc:postgresql://host[:port]/db URL without userinfo in authority.
            return null;
        }

        StringBuilder jdbcUrl = new StringBuilder("jdbc:postgresql://").append(uri.getHost());
        if (uri.getPort() != -1) {
            jdbcUrl.append(':').append(uri.getPort());
        }
        if (StringUtils.hasText(uri.getRawPath())) {
            jdbcUrl.append(uri.getRawPath());
        }
        if (StringUtils.hasText(uri.getRawQuery())) {
            jdbcUrl.append('?').append(uri.getRawQuery());
        }

        String username = null;
        String password = null;
        if (StringUtils.hasText(rawUserInfo)) {
            int colonIdx = rawUserInfo.indexOf(':');
            if (colonIdx >= 0) {
                username = decodeUtf8(rawUserInfo.substring(0, colonIdx));
                password = decodeUtf8(rawUserInfo.substring(colonIdx + 1));
            } else {
                username = decodeUtf8(rawUserInfo);
            }
        }

        return new NormalizedDatabaseUrl(jdbcUrl.toString(), username, password);
    }

    private static String resolvePropertySafely(ConfigurableEnvironment environment, String key) {
        try {
            return environment.getProperty(key);
        } catch (IllegalArgumentException ex) {
            // Preserve Spring Boot's normal fail-fast error for missing required placeholders.
            return null;
        }
    }

    private static String decodeUtf8(String value) {
        return UriUtils.decode(value, StandardCharsets.UTF_8);
    }

    record NormalizedDatabaseUrl(String jdbcUrl, String username, String password) {
    }
}
