package io.github.adiyaTakhell.performance;

import io.github.adiyaTakhell.url.ShortUrlService;
import io.github.adiyaTakhell.url.dto.CreateShortUrlRequest;
import io.github.adiyaTakhell.url.dto.ShortUrlResponse;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@DisplayName("Redirect Hot-Path Load Test (With Redis Cache vs Without Cache)")
class RedirectCacheLoadTest {

    private static final int SEED_URLS = 200;
    private static final int WARMUP_REQUESTS = 400;
    private static final int MEASURED_REQUESTS = 2_000;
    private static final int CONCURRENCY = 16;

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18-alpine")
            .withDatabaseName("loadtestdb")
            .withUsername("loaduser")
            .withPassword("loadpass");

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    @Nested
    @SpringBootTest(
            webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = {
                    "spring.flyway.enabled=true",
                    "spring.jpa.hibernate.ddl-auto=validate",
                    "spring.jpa.properties.hibernate.generate_statistics=true",
                    "app.rate-limit.enabled=false",
                    "app.clicks.flush-interval-ms=600000",
                    "app.clicks.flush-initial-delay-ms=600000",
                    "logging.level.root=WARN",
                    "logging.level.io.github.adiyaTakhell=WARN"
            }
    )
    @DisplayName("With Redis Cache (Warm Cache Hit)")
    class WithCacheLoadTest {

        @LocalServerPort
        private int port;

        @Autowired
        private ShortUrlService shortUrlService;

        @Autowired
        private EntityManagerFactory entityManagerFactory;

        @Autowired
        private JdbcTemplate jdbcTemplate;

        @Test
        @DisplayName("Measures p50/p99 redirect latency with warm Redis cache")
        void loadTestWithCache() throws Exception {
            jdbcTemplate.execute("DELETE FROM short_links");
            List<String> shortCodes = seedUrls(shortUrlService, "https://example.com/cached/");

            Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
            LoadResult result = runRedirectLoad(port, shortCodes, stats);

            printReport("WITH_CACHE (Redis Hit)", result);
            assertThat(result.successCount()).isEqualTo(MEASURED_REQUESTS);
            assertThat(result.sqlStatements()).isZero();
        }
    }

    @Nested
    @SpringBootTest(
            webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = {
                    "spring.flyway.enabled=true",
                    "spring.jpa.hibernate.ddl-auto=validate",
                    "spring.jpa.properties.hibernate.generate_statistics=true",
                    "app.rate-limit.enabled=false",
                    "app.clicks.flush-interval-ms=600000",
                    "app.clicks.flush-initial-delay-ms=600000",
                    "logging.level.root=WARN",
                    "logging.level.io.github.adiyaTakhell=WARN"
            }
    )
    @ContextConfiguration(initializers = DisableRedisServiceInitializer.class)
    @DisplayName("Without Cache (Direct PostgreSQL Lookup)")
    class WithoutCacheLoadTest {

        @LocalServerPort
        private int port;

        @Autowired
        private ShortUrlService shortUrlService;

        @Autowired
        private EntityManagerFactory entityManagerFactory;

        @Autowired
        private JdbcTemplate jdbcTemplate;

        @Test
        @DisplayName("Measures p50/p99 redirect latency without cache (PostgreSQL path)")
        void loadTestWithoutCache() throws Exception {
            jdbcTemplate.execute("DELETE FROM short_links");
            List<String> shortCodes = seedUrls(shortUrlService, "https://example.com/uncached/");

            Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
            LoadResult result = runRedirectLoad(port, shortCodes, stats);

            printReport("WITHOUT_CACHE (PostgreSQL Direct)", result);
            assertThat(result.successCount()).isEqualTo(MEASURED_REQUESTS);
            assertThat(result.sqlStatements()).isGreaterThanOrEqualTo(MEASURED_REQUESTS);
        }
    }

    static class DisableRedisServiceInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override
        public void initialize(ConfigurableApplicationContext applicationContext) {
            applicationContext.addBeanFactoryPostProcessor(beanFactory -> {
                if (beanFactory instanceof BeanDefinitionRegistry registry
                        && registry.containsBeanDefinition("redisService")) {
                    registry.removeBeanDefinition("redisService");
                }
            });
        }
    }

    private static List<String> seedUrls(ShortUrlService shortUrlService, String urlPrefix) {
        List<String> codes = new ArrayList<>(SEED_URLS);
        for (int i = 0; i < SEED_URLS; i++) {
            ShortUrlResponse created = shortUrlService.createShortUrl(
                    new CreateShortUrlRequest(urlPrefix + i, null)
            );
            codes.add(created.shortCode());
        }
        return codes;
    }

    private static LoadResult runRedirectLoad(int port, List<String> shortCodes, Statistics stats) throws Exception {
        try (HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
             ExecutorService pool = Executors.newFixedThreadPool(CONCURRENCY)) {

            // Warmup phase
            executeBatch(client, pool, port, shortCodes, WARMUP_REQUESTS);
            stats.clear();

            // Measured phase
            long wallStartNanos = System.nanoTime();
            long[] latenciesNanos = executeBatch(client, pool, port, shortCodes, MEASURED_REQUESTS);
            long wallElapsedNanos = System.nanoTime() - wallStartNanos;

            long sqlStatements = stats.getPrepareStatementCount();
            Arrays.sort(latenciesNanos);

            double p50Ms = nanosToMs(percentile(latenciesNanos, 0.50));
            double p95Ms = nanosToMs(percentile(latenciesNanos, 0.95));
            double p99Ms = nanosToMs(percentile(latenciesNanos, 0.99));
            double minMs = nanosToMs(latenciesNanos[0]);
            double maxMs = nanosToMs(latenciesNanos[latenciesNanos.length - 1]);
            double meanMs = nanosToMs(Arrays.stream(latenciesNanos).average().orElse(0.0));
            double throughputRps = MEASURED_REQUESTS / (wallElapsedNanos / 1_000_000_000.0);

            return new LoadResult(
                    latenciesNanos.length,
                    p50Ms,
                    p95Ms,
                    p99Ms,
                    meanMs,
                    minMs,
                    maxMs,
                    throughputRps,
                    sqlStatements
            );
        }
    }

    private static long[] executeBatch(
            HttpClient client,
            ExecutorService pool,
            int port,
            List<String> shortCodes,
            int totalRequests) throws Exception {
        List<Callable<long[]>> tasks = new ArrayList<>(CONCURRENCY);
        int perWorker = totalRequests / CONCURRENCY;
        int remainder = totalRequests % CONCURRENCY;

        for (int w = 0; w < CONCURRENCY; w++) {
            final int workerIndex = w;
            final int count = perWorker + (w < remainder ? 1 : 0);
            tasks.add(() -> {
                long[] workerLatencies = new long[count];
                for (int i = 0; i < count; i++) {
                    String code = shortCodes.get((workerIndex * perWorker + i) % shortCodes.size());
                    HttpRequest request = HttpRequest.newBuilder()
                            .uri(URI.create("http://127.0.0.1:" + port + "/" + code))
                            .timeout(Duration.ofSeconds(10))
                            .GET()
                            .build();
                    long start = System.nanoTime();
                    HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
                    long elapsed = System.nanoTime() - start;
                    if (response.statusCode() != 302) {
                        throw new IllegalStateException("Expected 302 but got " + response.statusCode() + " for /" + code);
                    }
                    workerLatencies[i] = elapsed;
                }
                return workerLatencies;
            });
        }

        List<Future<long[]>> futures = pool.invokeAll(tasks);
        long[] all = new long[totalRequests];
        int offset = 0;
        for (Future<long[]> future : futures) {
            long[] chunk = future.get();
            System.arraycopy(chunk, 0, all, offset, chunk.length);
            offset += chunk.length;
        }
        return all;
    }

    private static long percentile(long[] sorted, double p) {
        int index = (int) Math.ceil(p * sorted.length) - 1;
        return sorted[Math.clamp(index, 0, sorted.length - 1)];
    }

    private static double nanosToMs(double nanos) {
        return nanos / 1_000_000.0;
    }

    private static void printReport(String label, LoadResult r) {
        System.out.printf(
                "LOAD_TEST_RESULT [%s] requests=%d concurrency=%d p50=%.3fms p95=%.3fms p99=%.3fms mean=%.3fms min=%.3fms max=%.3fms throughput=%.1f req/s sql_statements=%d%n",
                label, r.successCount(), CONCURRENCY, r.p50Ms(), r.p95Ms(), r.p99Ms(),
                r.meanMs(), r.minMs(), r.maxMs(), r.throughputRps(), r.sqlStatements()
        );
    }

    private record LoadResult(
            int successCount,
            double p50Ms,
            double p95Ms,
            double p99Ms,
            double meanMs,
            double minMs,
            double maxMs,
            double throughputRps,
            long sqlStatements
    ) {}
}
