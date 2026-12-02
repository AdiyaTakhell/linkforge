package io.github.adiyaTakhell.common;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Dedicated configuration for asynchronous execution and scheduled tasks.
 * Keeps @EnableAsync and @EnableScheduling off the main @SpringBootApplication class
 * so slice tests (e.g. @WebMvcTest, @DataJpaTest) do not start background workers unintentionally.
 */
@Configuration
@EnableScheduling
@EnableAsync
public class AsyncSchedulingConfig {
}
