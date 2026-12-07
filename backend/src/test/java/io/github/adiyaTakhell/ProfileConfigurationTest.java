package io.github.adiyaTakhell;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

class ProfileConfigurationTest {

    private static Properties loadMainProperties(String filename) throws Exception {
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(Path.of("src", "main", "resources", filename))) {
            props.load(in);
        }
        return props;
    }

    @Test
    @DisplayName("Base, local, and prod property files do not contain hardcoded credentials or JWT secrets")
    void mainPropertiesContainNoHardcodedSecrets() throws Exception {
        Properties base = loadMainProperties("application.properties");
        assertThat(base.getProperty("jwt.secret")).isEqualTo("${JWT_SECRET}");
        assertThat(base.getProperty("spring.datasource.url")).isEqualTo("${DB_URL}");
        assertThat(base.getProperty("spring.datasource.username")).isEqualTo("${DB_USERNAME}");
        assertThat(base.getProperty("spring.datasource.password")).isEqualTo("${DB_PASSWORD}");
        assertThat(base.getProperty("spring.data.redis.host")).isEqualTo("${REDIS_HOST:localhost}");
        assertThat(base.getProperty("spring.data.redis.password")).isEqualTo("${REDIS_PASSWORD:}");
        assertThat(base.getProperty("spring.datasource.hikari.minimum-idle")).isEqualTo("${DB_POOL_MIN_IDLE:0}");
        assertThat(base.getProperty("spring.datasource.hikari.keepalive-time")).isEqualTo("${DB_POOL_KEEPALIVE_TIME_MS:0}");

        for (String path : new String[]{"application-local.properties", "application-prod.properties"}) {
            Properties props = loadMainProperties(path);
            assertThat(props.getProperty("jwt.secret"))
                    .satisfiesAnyOf(
                            val -> assertThat(val).isNull(),
                            val -> assertThat(val).isEqualTo("${JWT_SECRET}")
                    );
            assertThat(props.getProperty("spring.datasource.username"))
                    .satisfiesAnyOf(
                            val -> assertThat(val).isEqualTo("${DB_USERNAME}"),
                            val -> assertThat(val).isEqualTo("${DB_USERNAME:}")
                    );
            assertThat(props.getProperty("spring.datasource.password"))
                    .satisfiesAnyOf(
                            val -> assertThat(val).isEqualTo("${DB_PASSWORD}"),
                            val -> assertThat(val).isEqualTo("${DB_PASSWORD:}")
                    );
            assertThat(props.getProperty("spring.data.redis.password"))
                    .satisfiesAnyOf(
                            val -> assertThat(val).isNull(),
                            val -> assertThat(val).isEqualTo("${REDIS_PASSWORD:}"),
                            val -> assertThat(val).isEqualTo("${REDIS_PASSWORD}")
                    );
        }
    }

    @Test
    @DisplayName("Local profile configures local PostgreSQL and non-SSL local Redis while keeping secrets externalized")
    void localProfileConfiguration() throws Exception {
        Properties local = loadMainProperties("application-local.properties");

        assertThat(local.getProperty("spring.config.import")).isEqualTo("optional:file:.env[.properties]");
        assertThat(local.getProperty("spring.datasource.url")).isEqualTo("${DB_URL:jdbc:postgresql://localhost:5432/mydb}");
        assertThat(local.getProperty("spring.datasource.driver-class-name")).isEqualTo("org.postgresql.Driver");
        assertThat(local.getProperty("spring.data.redis.host")).isEqualTo("${REDIS_HOST:localhost}");
        assertThat(local.getProperty("spring.data.redis.port")).isEqualTo("${REDIS_PORT:6379}");
        assertThat(local.getProperty("spring.data.redis.ssl.enabled")).isEqualTo("${REDIS_SSL_ENABLED:false}");
        assertThat(local.getProperty("logging.level.io.github.adiyaTakhell")).isEqualTo("${APP_LOG_LEVEL:DEBUG}");
        assertThat(local.getProperty("springdoc.swagger-ui.enabled")).isEqualTo("${SWAGGER_UI_ENABLED:true}");
    }

    @Test
    @DisplayName("Production profile requires fail-fast Neon DB URL and Upstash Redis URL placeholders")
    void prodProfileConfiguration() throws Exception {
        Properties prod = loadMainProperties("application-prod.properties");

        assertThat(prod.getProperty("spring.datasource.url")).isEqualTo("${DB_URL:${DATABASE_URL}}");
        assertThat(prod.getProperty("spring.datasource.username")).isEqualTo("${DB_USERNAME:}");
        assertThat(prod.getProperty("spring.datasource.password")).isEqualTo("${DB_PASSWORD:}");
        assertThat(prod.getProperty("spring.datasource.driver-class-name")).isEqualTo("org.postgresql.Driver");
        assertThat(prod.getProperty("spring.datasource.hikari.minimum-idle")).isEqualTo("${DB_POOL_MIN_IDLE:0}");
        assertThat(prod.getProperty("spring.datasource.hikari.keepalive-time")).isEqualTo("${DB_POOL_KEEPALIVE_TIME_MS:0}");

        assertThat(prod.getProperty("jwt.secret")).isEqualTo("${JWT_SECRET}");
        assertThat(prod.getProperty("spring.data.redis.url")).isEqualTo("${REDIS_URL}");
        assertThat(prod.getProperty("spring.data.redis.host")).isNull();
        assertThat(prod.getProperty("spring.data.redis.password")).isNull();

        assertThat(prod.getProperty("spring.jpa.show-sql")).isEqualTo("false");
        assertThat(prod.getProperty("spring.jpa.properties.hibernate.format_sql")).isEqualTo("false");
        assertThat(prod.getProperty("springdoc.api-docs.enabled")).isEqualTo("${API_DOCS_ENABLED:false}");
        assertThat(prod.getProperty("springdoc.swagger-ui.enabled")).isEqualTo("${SWAGGER_UI_ENABLED:false}");
        assertThat(prod.getProperty("spring.web.error.include-stacktrace")).isEqualTo("never");
        assertThat(prod.getProperty("spring.devtools.restart.enabled")).isEqualTo("false");
    }
}
