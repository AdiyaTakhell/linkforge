package io.github.adiyaTakhell.common;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DatabaseUrlEnvironmentPostProcessorTest {

    private final DatabaseUrlEnvironmentPostProcessor postProcessor = new DatabaseUrlEnvironmentPostProcessor();

    @Test
    @DisplayName("Normalizes Neon postgresql:// URI and extracts credentials when username/password are unset")
    void normalizesNeonPostgresqlUri() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("DB_URL", "postgresql://neondb_owner:npg_ab%2Bcd%40123@ep-cool-123.us-east-2.aws.neon.tech/neondb?sslmode=require");
        env.getPropertySources().addLast(new MapPropertySource("prod", Map.of(
                "spring.datasource.url", "${DB_URL:${DATABASE_URL}}",
                "spring.datasource.username", "${DB_USERNAME:}",
                "spring.datasource.password", "${DB_PASSWORD:}"
        )));

        postProcessor.postProcessEnvironment(env, new SpringApplication());

        assertThat(env.getProperty("spring.datasource.url"))
                .isEqualTo("jdbc:postgresql://ep-cool-123.us-east-2.aws.neon.tech/neondb?sslmode=require");
        assertThat(env.getProperty("spring.datasource.username")).isEqualTo("neondb_owner");
        assertThat(env.getProperty("spring.datasource.password")).isEqualTo("npg_ab+cd@123");
    }

    @Test
    @DisplayName("Normalizes postgres:// URI with literal plus sign and explicit port")
    void normalizesShortPostgresSchemeWithPortAndLiteralPlus() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("DATABASE_URL", "postgres://appuser:pass+word@db.example.com:5432/linkforge?sslmode=require");
        env.getPropertySources().addLast(new MapPropertySource("prod", Map.of(
                "spring.datasource.url", "${DB_URL:${DATABASE_URL}}",
                "spring.datasource.username", "${DB_USERNAME:}",
                "spring.datasource.password", "${DB_PASSWORD:}"
        )));

        postProcessor.postProcessEnvironment(env, new SpringApplication());

        assertThat(env.getProperty("spring.datasource.url"))
                .isEqualTo("jdbc:postgresql://db.example.com:5432/linkforge?sslmode=require");
        assertThat(env.getProperty("spring.datasource.username")).isEqualTo("appuser");
        assertThat(env.getProperty("spring.datasource.password")).isEqualTo("pass+word");
    }

    @Test
    @DisplayName("Preserves explicit DB_USERNAME and DB_PASSWORD when already configured")
    void preservesExplicitCredentials() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("DB_URL", "postgresql://urluser:urlpass@ep-cool-123.neon.tech/neondb?sslmode=require");
        env.setProperty("DB_USERNAME", "explicit_user");
        env.setProperty("DB_PASSWORD", "explicit_pass");
        env.getPropertySources().addLast(new MapPropertySource("prod", Map.of(
                "spring.datasource.url", "${DB_URL:${DATABASE_URL}}",
                "spring.datasource.username", "${DB_USERNAME:}",
                "spring.datasource.password", "${DB_PASSWORD:}"
        )));

        postProcessor.postProcessEnvironment(env, new SpringApplication());

        assertThat(env.getProperty("spring.datasource.url"))
                .isEqualTo("jdbc:postgresql://ep-cool-123.neon.tech/neondb?sslmode=require");
        assertThat(env.getProperty("spring.datasource.username")).isEqualTo("explicit_user");
        assertThat(env.getProperty("spring.datasource.password")).isEqualTo("explicit_pass");
    }

    @Test
    @DisplayName("Leaves standard local JDBC and H2 URLs untouched")
    void leavesJdbcAndH2UrlsUntouched() {
        MockEnvironment localEnv = new MockEnvironment();
        localEnv.setProperty("spring.datasource.url", "jdbc:postgresql://localhost:5432/mydb");
        localEnv.setProperty("spring.datasource.username", "myuser");
        localEnv.setProperty("spring.datasource.password", "example");

        postProcessor.postProcessEnvironment(localEnv, new SpringApplication());

        assertThat(localEnv.getPropertySources().contains(DatabaseUrlEnvironmentPostProcessor.PROPERTY_SOURCE_NAME)).isFalse();

        MockEnvironment h2Env = new MockEnvironment();
        h2Env.setProperty("spring.datasource.url", "jdbc:h2:mem:testdb");

        postProcessor.postProcessEnvironment(h2Env, new SpringApplication());

        assertThat(h2Env.getPropertySources().contains(DatabaseUrlEnvironmentPostProcessor.PROPERTY_SOURCE_NAME)).isFalse();
    }

    @Test
    @DisplayName("Does not fail when DB_URL and DATABASE_URL are missing")
    void ignoresUnresolvablePlaceholderSoSpringFailsFastNormally() {
        MockEnvironment env = new MockEnvironment();
        env.getPropertySources().addLast(new MapPropertySource("prod", Map.of(
                "spring.datasource.url", "${DB_URL:${DATABASE_URL}}"
        )));

        postProcessor.postProcessEnvironment(env, new SpringApplication());

        assertThat(env.getPropertySources().contains(DatabaseUrlEnvironmentPostProcessor.PROPERTY_SOURCE_NAME)).isFalse();
    }
}
