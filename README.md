# Linkforge

URL shortening and click analytics service built with Java 25, Spring Boot, PostgreSQL, and Redis.

## Overview

Linkforge provides high-throughput URL redirection, user authentication, link expiration policies, and click tracking.

The service decouples latency-sensitive read operations from database writes:
1. **Redirection (Hot Path)**: Incoming requests to `GET /{shortCode}` check Redis first. On a cache hit, the server issues an HTTP 302 redirect immediately without touching PostgreSQL.
2. **Click Analytics (Write-Behind)**: Click counts are incremented atomically in Redis via Lua scripts. A background worker periodically flushes accumulated deltas to PostgreSQL in JDBC batches.
3. **Stateless Security**: Requests authenticate using JWT claims without querying the user table on every HTTP call.

## Prerequisites

- Java 25 LTS
- Docker and Docker Compose

## Quick Start

### 1. Start Database and Cache Containers

Run the backing PostgreSQL and Redis instances:

```bash
docker compose up -d
```

This starts:
- PostgreSQL on port `5432` (`mydb`, user: `myuser`, pass: `example`)
- Redis on port `6379`

### 2. Configure Environment & Profile

Linkforge separates shared configuration ([application.properties](file:///D:/Project/linkforge/src/main/resources/application.properties)), local development ([application-local.properties](file:///D:/Project/linkforge/src/main/resources/application-local.properties)), and production ([application-prod.properties](file:///D:/Project/linkforge/src/main/resources/application-prod.properties)) with no hardcoded credentials or secrets.

Set the required environment variables (in IntelliJ **Run/Debug Configurations -> Environment variables** or your shell):

| Variable | Required in `local` | Required in `prod` / base | Example (`docker-compose.yml` local) |
|---|---|---|---|
| `SPRING_PROFILES_ACTIVE` | `local` | `prod` | `local` |
| `DB_URL` | Optional (defaults to `jdbc:postgresql://localhost:5432/mydb`) | Yes | `jdbc:postgresql://localhost:5432/mydb` |
| `DB_USERNAME` | Yes | Yes | `myuser` |
| `DB_PASSWORD` | Yes | Yes | `example` |
| `REDIS_HOST` | Optional (defaults to `localhost`) | Yes | `localhost` |
| `REDIS_PORT` | Optional (defaults to `6379`) | Yes | `6379` |
| `REDIS_PASSWORD` | Yes | Yes | `redisexample` |
| `JWT_SECRET` | Yes | Yes | 256-bit+ hex/base64 secret |

### 3. Run the Application

```bash
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

Or run `LinkforgeApplication` directly in IntelliJ with `SPRING_PROFILES_ACTIVE=local` and the environment variables above configured in your Run Configuration (or copied into a gitignored `.env` file from [.env.example](file:///D:/Project/linkforge/.env.example)).

The service runs on `http://localhost:8080`.

## API Endpoints

### Public Endpoints

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/v1/public/urls` | Create an anonymous short URL |
| `GET` | `/{shortCode}` | Redirect to the original URL (HTTP 302) |
| `POST` | `/api/v1/auth/register` | Register a new client account |
| `POST` | `/api/v1/auth/login` | Authenticate and obtain a JWT |

### Client Endpoints (Requires `ROLE_CLIENT` or `ROLE_ADMIN`)

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/v1/urls` | Create a shortened link with optional custom code and expiration |
| `GET` | `/api/v1/urls/{shortCode}` | Get details for an owned short link |
| `GET` | `/api/v1/urls/{shortCode}/clicks` | Get click count for an owned link |
| `GET` | `/api/v1/client/stats` | Get aggregate link and click metrics |
| `GET` | `/api/v1/client/urls` | Search and list owned links with pagination |
| `DELETE` | `/api/v1/client/urls/{shortCode}` | Delete an owned short link |

### Admin Endpoints (Requires `ROLE_ADMIN`)

| Method | Path | Description |
|---|---|---|
| `GET` | `/api/v1/admin/stats` | View global system metrics and top links |
| `GET` | `/api/v1/admin/urls` | Search and filter all short links across users |
| `DELETE` | `/api/v1/admin/urls/{shortCode}` | Delete any short link |
| `GET` | `/api/v1/admin/users` | List registered accounts with link and click counts |
| `PATCH` | `/api/v1/admin/users/{userId}/role` | Update account role (`CLIENT` or `ADMIN`) |
| `DELETE` | `/api/v1/admin/users/{userId}` | Delete user account and detach owned links |

Interactive Swagger documentation is available at `http://localhost:8080/swagger-ui.html`.

## Observability

Linkforge includes structured JSON logging, centralized HTTP request/response correlation, Spring Boot Actuator health checks, and custom Micrometer metrics.

### Actuator Endpoints & Security

| Method | Path | Access | Description |
|---|---|---|---|
| `GET` | `/actuator/health` | Public (status only) / `ROLE_ADMIN` (full details) | Aggregate health (`UP`/`DOWN`); component details restricted to `ROLE_ADMIN` |
| `GET` | `/actuator/health/liveness` | Public | Kubernetes liveness probe |
| `GET` | `/actuator/health/readiness` | Public | Kubernetes readiness probe |
| `GET` | `/actuator/health/{component}` | `ROLE_ADMIN` | Individual component health (`application`, `db`, `redis`, `diskSpace`, `ping`) |
| `GET` | `/actuator/info` | Public | Non-sensitive application metadata (`app.name`, `app.description`, `app.version`) |
| `GET` | `/actuator/metrics` | `ROLE_ADMIN` | List available Micrometer metric names |
| `GET` | `/actuator/metrics/{name}` | `ROLE_ADMIN` | Inspect measurements and tags for a specific metric |

Sensitive management endpoints (such as `/actuator/env`, `/actuator/beans`, `/actuator/heapdump`, `/actuator/configprops`) are not exposed, and all `/actuator/**` endpoints other than the safe probes and `/actuator/info` require `ROLE_ADMIN`.

### Structured JSON Logging

Console logs are emitted as single-line JSON via `LinkforgeStructuredLogFormatter` with consistent fields:
- `timestamp` (ISO-8601 UTC), `level`, `service`, `logger`, `thread`, `message`, and `exception` (when applicable)
- Request correlation & HTTP fields via `RequestObservabilityFilter` (`X-Request-Id` header + SLF4J MDC): `requestId`, `httpMethod`, `endpoint`, `statusCode`, and `responseTimeMs`
- Query strings, credentials, `Authorization` headers, and request/response bodies are excluded from logs

### Custom Micrometer Metrics

| Metric Name | Type | Description |
|---|---|---|
| `linkforge.http.requests` | Counter | Total HTTP requests tagged by `method`, `endpoint`, `status`, `outcome` |
| `linkforge.http.request.duration` | Timer | HTTP request latency distribution tagged by `method`, `endpoint`, `status`, `outcome` |
| `linkforge.http.errors` | Counter | Total HTTP 4xx/5xx responses tagged by `method`, `endpoint`, `status`, `error.type` |
| `linkforge.http.error.rate` | Gauge | Ratio of HTTP 4xx/5xx responses to total HTTP requests |
| `linkforge.rate_limit.rejections` | Counter | Requests rejected with HTTP 429 tagged by `method`, `endpoint` |
| `linkforge.urls.created` | Counter | Short URLs created tagged by `type` (`custom`/`random`) and `authenticated` |
| `linkforge.urls.redirects` | Counter | Redirect lookups tagged by `outcome` (`hit`, `miss`, `expired`, `not_found`) |

### Observability Configuration

Relevant environment variables (with defaults in `src/main/resources/application.properties`):
- `ROOT_LOG_LEVEL` (`INFO`), `APP_LOG_LEVEL` (`DEBUG`, `INFO` in `prod` profile), `FLYWAY_LOG_LEVEL` (`INFO`)
- `DB_HEALTH_ENABLED` (`true`) — toggles database health indicator
- `REDIS_HEALTH_ENABLED` (`true`) — toggles Redis health indicator (disable if running without Redis health checks)

## Database Migrations

Database schema changes run automatically on startup via Flyway:
- `V1`: Creates the `short_links` table with unique constraints on `short_code`.
- `V2`: Creates the `users` table and links `short_links.user_id` with `ON DELETE SET NULL`.
- `V3`: Adds `expires_at` column and timestamp index.
- `V4`: Adds `role` column to users with check constraint (`CLIENT`, `ADMIN`).
- `V5`: Configures PostgreSQL sequence allocation for `users`.
- `V6`: Creates database views and migration cleanup.
- `V7`: Adds persistent `click_count` column to `short_links`.

## Testing

Run the test suite:

```bash
./mvnw test
```

The test suite covers unit tests, Spring Security authorization policies, concurrency tests for click batch flushes, and statement budget checks for database queries.
