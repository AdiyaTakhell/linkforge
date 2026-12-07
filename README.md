# LinkForge

Full-stack URL shortening and click analytics platform built with Java 25, Spring Boot, PostgreSQL, Redis, and a React 19 + TypeScript frontend.

## Key Features

- Short link creation for both anonymous callers (`POST /api/v1/public/urls`) and authenticated users (`POST /api/v1/urls`), with optional custom codes and expiration policies.
- Redis-backed `GET /{shortCode}` redirection with positive and negative caching so cache hits return HTTP 302 without hitting PostgreSQL.
- Atomic click counting via Redis Lua scripts, periodic asynchronous batch flushes to PostgreSQL, and a non-blocking in-memory fallback during Redis outages.
- Stateless HMAC-SHA256 JWT authentication, BCrypt password encoding, `CLIENT`/`ADMIN` role enforcement, and cache-backed token revocation on role updates or account deletion.
- Per-IP token-bucket rate limiting backed by Redis Lua scripts with right-to-left `X-Forwarded-For` proxy resolution when trusted proxies are enabled.
- Single-line JSON structured logging, `X-Request-Id` request correlation via MDC, Spring Boot Actuator health/liveness/readiness probes, custom Micrometer metrics, and RFC 9457 `ProblemDetail` error responses.

## Technology Stack

| Layer | Technology | Version |
|---|---|---|
| Language & Runtime | Java / Eclipse Temurin | 25 |
| Framework | Spring Boot | 4.1.2 |
| Security & Auth | Spring Security, `jjwt` | 0.12.6 |
| Database & Migrations | PostgreSQL (`postgres:18-alpine` locally, Neon in prod), Flyway | Managed by Spring Boot BOM |
| Cache & Rate Limiting | Redis (`redis:7-alpine` locally, Upstash TLS in prod) | Managed by Spring Boot BOM |
| API Documentation | `springdoc-openapi-starter-webmvc-ui` | 3.2.0 |
| Testing | JUnit 5, Spring MockMvc, H2, Testcontainers | Testcontainers 1.20.6 |
| Container & CI/CD | Multi-stage Docker (`Dockerfile`), GitHub Actions, GHCR, Trivy, Syft SBOM | Automated via `.github/workflows/` |
| Frontend | React, TypeScript, Vite, React Router, Vitest | React 19.1, Vite 6.3, Vitest 3.2 |

## Project Architecture

```mermaid
flowchart LR
    Client --> ObsFilter["RequestObservabilityFilter (X-Request-Id, metrics)"]
    ObsFilter --> RateFilter["RateLimitingFilter (Redis Lua token bucket)"]
    RateFilter --> JwtFilter["JwtAuthenticationFilter (JWT + UserSecurityStateService)"]
    JwtFilter --> Controllers["REST Controllers (Auth, Public, URL, Client, Admin)"]
    Controllers --> Services["Domain Services & Policies"]
    Services --> Redis["Redis (URL Cache, Click Counters, Security State)"]
    Services --> Postgres["PostgreSQL + Flyway"]
    Services -. "Periodic batch flush" .-> Postgres
```

Latency-sensitive redirects read from Redis outside any database transaction and only open a short read-only PostgreSQL transaction on a cache miss. Click increments update atomic Redis counters and record dirty keys in a Redis set, which a background scheduler drains and writes to PostgreSQL in JDBC batches.

## Project Structure

```text
.
├── .github/
│   ├── dependabot.yml                  # Weekly Maven and GitHub Actions SHA updates
│   └── workflows/
│       ├── ci.yml                      # Java 25 Maven build and verification
│       ├── codeql.yml                  # CodeQL Java security scanning
│       ├── dependency-review.yml       # PR dependency vulnerability gate
│       ├── docker-ghcr.yml             # Container build, Trivy scan, SBOM, GHCR push
│       ├── frontend-ci.yml             # Frontend typecheck, Vitest tests, and Vite build
│       └── workflow-lint.yml           # actionlint, 40-char SHA check, zizmor audit
├── backend/
│   ├── .mvn/
│   ├── src/
│   │   ├── main/
│   │   │   ├── java/io/github/adiyaTakhell/
│   │   │   │   ├── LinkforgeApplication.java
│   │   │   │   ├── auth/               # Registration, login, JWT responses
│   │   │   │   ├── common/             # Global exception handling, pagination, scheduling config
│   │   │   │   ├── dashboard/          # Client and admin stats/search services and controllers
│   │   │   │   ├── model/              # Shared BaseEntity sequence mapping
│   │   │   │   ├── observability/      # Structured JSON formatter, filter, Actuator health, metrics
│   │   │   │   ├── ratelimit/          # Token bucket limiter, filter, trusted client IP resolver
│   │   │   │   ├── redis/              # Lettuce Upstash/local config and Lua operations service
│   │   │   │   ├── security/           # SecurityFilterChain, JWT provider, security state service
│   │   │   │   ├── url/                # ShortUrl entity, Base62, code generators, expiration, click counter
│   │   │   │   └── user/               # User entity, roles, repository
│   │   │   └── resources/
│   │   │       ├── application.properties
│   │   │       ├── application-local.properties
│   │   │       ├── application-prod.properties
│   │   │       └── db/migration/       # Flyway SQL scripts (V1 to V7)
│   │   └── test/                       # Unit, MockMvc security, Redis, concurrency, and query budget tests
│   ├── .dockerignore
│   ├── .env.example
│   ├── Dockerfile                      # Multi-stage Java 25 Alpine runtime image (non-root user)
│   ├── mvnw
│   ├── mvnw.cmd
│   └── pom.xml
├── frontend/                           # React 19 + TypeScript SPA (landing, auth, client & admin dashboards)
│   ├── src/
│   │   ├── api/                        # Fetch client, ProblemDetail error mapping, API wrappers
│   │   ├── auth/                       # AuthContext, session persistence, form validation
│   │   ├── components/                 # AppShell, RouteGuards, pagination, formatting helpers
│   │   └── pages/                      # Landing, Login, Register, Client & Admin dashboards
│   ├── .env.example
│   ├── .nvmrc
│   ├── package.json
│   └── vite.config.ts
└── docker-compose.yml                  # Local PostgreSQL 18 and Redis 7 containers
```

## Getting Started

### Prerequisites

- Java 25 LTS
- Node.js `>=20.19.0` (`.nvmrc` targets `24`) and `pnpm >=10.0.0` (for the frontend)
- Docker (to run local PostgreSQL/Redis via `docker-compose.yml` or test the container image)

### 1. Start Backing Services

```powershell
docker compose up -d
docker compose ps
```

This starts PostgreSQL on port `5432` (default DB `mydb`, user `myuser`, password `example`) and Redis on port `6379` (default password `redisexample`).

### 2. Configure Environment & Profile

Shared defaults live in [application.properties](backend/src/main/resources/application.properties), local defaults in [application-local.properties](backend/src/main/resources/application-local.properties), and production settings in [application-prod.properties](backend/src/main/resources/application-prod.properties). Copy [.env.example](backend/.env.example) to `backend/.env` for local runs (`local` imports `.env` optionally; OS environment variables take precedence).

| Variable | Required (`local`) | Required (`prod`) | Default / Example |
|---|---|---|---|
| `SPRING_PROFILES_ACTIVE` | `local` | `prod` | `local` |
| `DB_URL` (or `DATABASE_URL`) | Optional | Yes | `jdbc:postgresql://localhost:5432/mydb` (`local`) / Neon `postgresql://...` (`prod`) |
| `DB_USERNAME` | Yes | Optional | `myuser` (`local`; parsed from `DB_URL` in `prod` if omitted) |
| `DB_PASSWORD` | Yes | Optional | `example` (`local`; parsed from `DB_URL` in `prod` if omitted) |
| `REDIS_URL` | No | Yes | `rediss://default:<password>@<endpoint>.upstash.io:6379` (`prod`) |
| `REDIS_HOST` | Optional | No | `localhost` (`local`) |
| `REDIS_PORT` | Optional (`6379`) | No | `6379` (`local`) |
| `REDIS_PASSWORD` | Yes | No | `redisexample` (`local`) |
| `REDIS_SSL_ENABLED` | Optional (`false`) | Optional | `false` (`local`; auto-enabled from `rediss://` in `prod`) |
| `JWT_SECRET` | Yes | Yes | Random 256-bit+ (32+ char) secret |
| `CORS_ALLOWED_ORIGINS` | Optional | Recommended | Comma-separated origins |
| `RATE_LIMIT_TRUST_PROXY_HEADERS` | Optional (`false`) | `true` behind proxy | Set `true` behind Render/reverse proxies |

### 3. Run Locally with Maven

```powershell
cd backend
.\mvnw spring-boot:run "-Dspring-boot.run.profiles=local"
```

The API listens on `http://localhost:8080`. Swagger UI is enabled in the `local` profile at `http://localhost:8080/swagger-ui.html` and disabled by default in `prod`.

### 4. Run the Frontend Locally

Copy [frontend/.env.example](frontend/.env.example) to `frontend/.env` if you want to override `VITE_API_BASE_URL` or `VITE_DEV_PROXY_TARGET`. By default, Vite proxies `/api` and `/actuator` requests to `http://localhost:8080`:

```powershell
cd frontend
pnpm install
pnpm dev
```

The frontend dev server listens on `http://localhost:5173`. For production SPA builds hosted on a separate origin from the backend, set `VITE_API_BASE_URL` (no trailing slash) so API requests and copied short links target your deployed backend.

### 5. Run in Docker (Local Check)

Because `localhost` inside an application container refers to the container itself, point `DB_URL` and `REDIS_HOST` to `host.docker.internal` on Docker Desktop:

```powershell
docker build -t linkforge:local ./backend
docker run --rm -p 8080:8080 `
  -e SPRING_PROFILES_ACTIVE=local `
  -e DB_URL=jdbc:postgresql://host.docker.internal:5432/mydb `
  -e DB_USERNAME=myuser `
  -e DB_PASSWORD=example `
  -e REDIS_HOST=host.docker.internal `
  -e REDIS_PASSWORD=redisexample `
  -e JWT_SECRET=replace-this-with-a-32-char-local-test-secret-key `
  linkforge:local
```

### 6. Production Deployment Notes (Render / GHCR + Neon + Upstash)

- After [docker-ghcr.yml](.github/workflows/docker-ghcr.yml) passes on `main`, the image is published to `ghcr.io/<owner>/<repo>:latest`.
- On Render, either deploy `ghcr.io/<owner>/<repo>:latest` or connect this repository with **Root Directory** set to `backend` (Docker runtime). Set Health Check Path to `/actuator/health/readiness`, `SPRING_PROFILES_ACTIVE=prod`, `RATE_LIMIT_TRUST_PROXY_HEADERS=true`, `CORS_ALLOWED_ORIGINS`, `JWT_SECRET`, Neon `DB_URL` (or `DATABASE_URL`), and Upstash `REDIS_URL` (`rediss://...`).

## API Endpoints

### Public Endpoints

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/v1/public/urls` | Create an anonymous short URL |
| `GET` | `/{shortCode}` | Redirect to the original URL (HTTP 302) |
| `POST` | `/api/v1/auth/register` | Register a new client account |
| `POST` | `/api/v1/auth/login` | Authenticate and receive a JWT |
| `GET` | `/api/v1/auth/me` | Verify current JWT and return active email and role |

### Client Endpoints (`ROLE_CLIENT` or `ROLE_ADMIN`)

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/v1/urls` | Create a shortened link with optional custom code and expiration |
| `GET` | `/api/v1/urls/{shortCode}` | Get details for an owned short link |
| `GET` | `/api/v1/urls/{shortCode}/clicks` | Get click count for an owned link |
| `GET` | `/api/v1/client/stats` | Get aggregate link and click metrics |
| `GET` | `/api/v1/client/urls` | Search and list owned links with pagination |
| `DELETE` | `/api/v1/client/urls/{shortCode}` | Delete an owned short link |

### Admin Endpoints (`ROLE_ADMIN`)

| Method | Path | Description |
|---|---|---|
| `GET` | `/api/v1/admin/stats` | View global system metrics and top links |
| `GET` | `/api/v1/admin/urls` | Search and filter all short links across users |
| `DELETE` | `/api/v1/admin/urls/{shortCode}` | Delete any short link |
| `GET` | `/api/v1/admin/users` | List registered accounts with link and click counts |
| `PATCH` | `/api/v1/admin/users/{userId}/role` | Update account role (`CLIENT` or `ADMIN`) |
| `DELETE` | `/api/v1/admin/users/{userId}` | Delete user account and detach owned links |

## Observability

### Actuator Endpoints

| Method | Path | Access | Purpose |
|---|---|---|---|
| `GET` | `/actuator/health` | Public (`status` only) / `ROLE_ADMIN` (details) | Aggregate service health (`UP`/`DOWN`) |
| `GET` | `/actuator/health/liveness` | Public | Liveness probe |
| `GET` | `/actuator/health/readiness` | Public | Readiness probe |
| `GET` | `/actuator/health/{component}` | `ROLE_ADMIN` | Component health (`application`, `db`, `redis`, `diskSpace`, `ping`) |
| `GET` | `/actuator/info` | Public | Application metadata (`app.name`, `app.description`, `app.version`) |
| `GET` | `/actuator/metrics` | `ROLE_ADMIN` | Available Micrometer metric names |
| `GET` | `/actuator/metrics/{name}` | `ROLE_ADMIN` | Metric measurements and tags |

Environment toggles: `DB_HEALTH_ENABLED` (default `true`) and `REDIS_HEALTH_ENABLED` (default `true`). Sensitive endpoints such as `/actuator/env`, `/actuator/beans`, `/actuator/heapdump`, and `/actuator/configprops` remain disabled.

### Structured JSON Logging

`LinkforgeStructuredLogFormatter` formats console output as single-line JSON containing `timestamp`, `level`, `service`, `logger`, `thread`, `message`, and `exception`. `RequestObservabilityFilter` attaches `requestId`, `httpMethod`, `endpoint`, `statusCode`, and `responseTimeMs` while excluding query strings, `Authorization` headers, credentials, and request/response bodies.

### Custom Micrometer Metrics

| Metric Name | Type | Description |
|---|---|---|
| `linkforge.http.requests` | Counter | HTTP requests tagged by `method`, `endpoint`, `status`, `outcome` |
| `linkforge.http.request.duration` | Timer | HTTP latency tagged by `method`, `endpoint`, `status`, `outcome` |
| `linkforge.http.errors` | Counter | HTTP 4xx/5xx responses tagged by `method`, `endpoint`, `status`, `error.type` |
| `linkforge.http.error.rate` | Gauge | Ratio of HTTP 4xx/5xx responses to total HTTP requests |
| `linkforge.rate_limit.rejections` | Counter | Requests rejected with HTTP 429 tagged by `method`, `endpoint` |
| `linkforge.urls.created` | Counter | Short URLs created tagged by `type` (`custom`/`random`) and `authenticated` |
| `linkforge.urls.redirects` | Counter | Redirect lookups tagged by `outcome` (`hit`, `miss`, `expired`, `not_found`) |

## Database Migrations

Flyway executes versioned SQL scripts under `backend/src/main/resources/db/migration/` on startup:

- `V1__create_short_links.sql`: Creates `short_links` with unique constraint on `short_code`.
- `V2__create_users_and_update_short_links.sql`: Creates `users` and links `short_links.user_id` with `ON DELETE SET NULL`.
- `V3__add_expires_at_to_short_links.sql`: Adds `expires_at` and an expiration index.
- `V4__add_role_to_users.sql`: Adds `role` (`CLIENT` / `ADMIN` check constraint).
- `V5__use_sequence_for_users.sql`: Configures PostgreSQL sequence allocation for `users`.
- `V6__create_short_urls_view_and_fix_expired.sql`: Adds database view and expired-link cleanup.
- `V7__add_click_count_to_short_links.sql`: Adds persistent `click_count` column to `short_links`.

## Development Workflow & Coding Standards

- Follow [Conventional Commits](https://www.conventionalcommits.org/) on `main` (`feat`, `fix`, `docs`, `refactor`, `ci`, `chore`).
- Pull requests and pushes to `main` run [ci.yml](.github/workflows/ci.yml) (`./mvnw -B clean verify` in `backend`), [frontend-ci.yml](.github/workflows/frontend-ci.yml) (`pnpm typecheck`, `pnpm test`, `pnpm build` in `frontend`), [codeql.yml](.github/workflows/codeql.yml), [dependency-review.yml](.github/workflows/dependency-review.yml), [docker-ghcr.yml](.github/workflows/docker-ghcr.yml) (Trivy CVE gate + CycloneDX SBOM), and [workflow-lint.yml](.github/workflows/workflow-lint.yml) (`actionlint`, 40-char SHA pinning check, `zizmor`).
- Keep credentials out of Git (`.env` is gitignored; `JWT_SECRET` and connection credentials are injected at runtime).
- Keep `spring.jpa.hibernate.ddl-auto=validate` and `spring.jpa.open-in-view=false`; schema changes belong in Flyway migrations.
- Keep comments restricted to non-obvious constraints, security guarantees, concurrency rules, and protocol behavior.

## Testing

Backend:

```powershell
cd backend
.\mvnw test
```

The backend test suite runs against isolated test configuration ([backend/src/test/resources/application.properties](backend/src/test/resources/application.properties)) covering unit tests, MockMvc authentication/authorization policies, Redis integration, concurrent click flushing, and query statement-budget checks.

Frontend:

```powershell
cd frontend
pnpm run typecheck
pnpm test
pnpm build
```

## Contributing

1. Branch from `main` and make focused changes following the coding standards above.
2. Run `.\mvnw test` inside `backend/` locally before opening a pull request.
3. Confirm CI, CodeQL, dependency review, and container security scans pass.

## License

No `LICENSE` file or POM license metadata is currently configured in this repository.
