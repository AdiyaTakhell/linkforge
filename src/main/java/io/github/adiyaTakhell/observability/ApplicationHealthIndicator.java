package io.github.adiyaTakhell.observability;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.health.contributor.AbstractHealthIndicator;
import org.springframework.boot.health.contributor.Health;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Application-level Actuator health indicator reporting LinkForge runtime readiness and uptime.
 */
@Component("application")
public class ApplicationHealthIndicator extends AbstractHealthIndicator {

    private final String applicationName;
    private final Clock clock;
    private final Instant startedAt;

    @Autowired
    public ApplicationHealthIndicator(
            @Value("${spring.application.name:linkforge}") String applicationName,
            @Autowired(required = false) Clock clock) {
        super("LinkForge application health check failed");
        this.applicationName = applicationName;
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.startedAt = Instant.now(this.clock);
    }

    @Override
    protected void doHealthCheck(Health.Builder builder) {
        Instant now = Instant.now(clock);
        long uptimeSeconds = Math.max(0L, Duration.between(startedAt, now).getSeconds());
        builder.up()
                .withDetail("service", applicationName)
                .withDetail("uptimeSeconds", uptimeSeconds)
                .withDetail("timestamp", now.toString());
    }
}
