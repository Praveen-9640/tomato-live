# Tomato Live

[![Java](https://img.shields.io/badge/Java-21-orange.svg)](https://openjdk.org/projects/jdk/21/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.4.5-brightgreen.svg)](https://spring.io/projects/spring-boot)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-PostGIS-blue.svg)](https://postgis.net/)
[![Deployment](https://img.shields.io/badge/Render-Live-46E3B7.svg)](https://tomato-live-api-30yc.onrender.com)

**Tomato Live** is a production-oriented food delivery order dispatch and live rider-tracking backend built with **Java 21**, **Spring Boot 3.4.5**, **PostgreSQL + PostGIS**, **Flyway**, **Spring Security (JWT)**, and **Server-Sent Events (SSE)**.

- **GitHub Repository:** https://github.com/Praveen-9640/tomato-live
- **Live Backend:** https://tomato-live-api-30yc.onrender.com
- **Swagger / OpenAPI UI:** https://tomato-live-api-30yc.onrender.com/docs

---

## Problem Statement & Objectives

Real-time delivery platforms must coordinate multiple actors—customers, restaurants, riders, payment providers, and operations admins—while preventing race conditions such as double-assigning a single order to two riders, exceeding a rider's active delivery capacity, or accepting replayed payment webhooks.

**Objectives of Tomato Live:**
1. Enforce strict, role-based access control across `CUSTOMER`, `RESTAURANT`, `RIDER`, and `ADMIN` actors.
2. Guarantee idempotent order creation and strict state-machine transitions.
3. Perform geospatial nearest-rider dispatch using **PostGIS** (`geography(Point, 4326)`, `ST_DWithin`, `<->` GiST ordering) and row-level PostgreSQL locking (`FOR UPDATE`, `FOR UPDATE SKIP LOCKED`, `FOR NO KEY UPDATE`).
4. Stream real-time order, rider location, and ETA updates to customers over **Server-Sent Events (SSE)**.
5. Verify payment webhooks with constant-time **HMAC-SHA256** signatures, timestamp tolerance, and database-backed replay protection.
6. Provide database-grounded customer support answers and deterministic delay classification.

---

## Main Features

- **Authentication & RBAC:** Stateless JWT authentication (`JwtService`), BCrypt password hashing, four roles (`CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`), and `AdminBootstrap` initialization (`ADMIN` self-registration is blocked).
- **Order Management:** Idempotent order creation via `Idempotency-Key` + SHA-256 request hash (`201` new, `200` replay, `409` payload mismatch), strict `OrderStateMachine`, and participant-scoped visibility.
- **Rider Management:** High-frequency location pings (`POST /api/riders/{id}/location` returning `204`), smoothed speed estimation, automatic offline detection via `last_seen_at` (`RIDER_OFFLINE_SECONDS`), and capacity tracking (`active_load <= capacity`).
- **Geospatial Dispatch System:** Durable `dispatch_jobs` queue claimed by `DispatchWorker` (`runOnce` every 250 ms, `expireOffers` every 1000 ms), PostGIS radius filtering (`DISPATCH_RADIUS_KM`), timed offers (`OFFER_TIMEOUT_SECONDS`), decline/expiry cooldown (`DECLINE_COOLDOWN_SECONDS`), and partial unique index `one_live_offer_per_order`.
- **Real-Time Tracking (SSE):** `GET /api/orders/{id}/track` emits `ORDER_STATUS_CHANGED`, `RIDER_ASSIGNED`, `RIDER_LOCATION_UPDATED`, `ETA_UPDATED`, and `ORDER_DELIVERED` events with a 15-second heartbeat.
- **Payment Webhooks:** `POST /api/payments/webhook` validates `X-Signature: t=<unix>,v1=<hex>` using `WebhookSignature`, enforces replay tolerance (`WEBHOOK_TOLERANCE_SECONDS`), records `webhook_events`, and atomically marks orders `PAID` and `ACCEPTED`.
- **Database-Grounded Support & Delay Analysis:** `SupportService` combines `OrderLookupTool`, `RiderLocationTool`, `ETACalculationTool`, `DelayAnalysisTool`, `DelayClassifier`, and `DeterministicComposer` (behind the `AnswerComposer` interface).
- **Reliability & Security:** Per-IP fixed-window `RateLimitFilter` on `/api/auth/login`, `/api/auth/register`, and `/api/support/ask`; `GlobalExceptionHandler` with uniform `ErrorResponse` payloads; Flyway schema migrations; unit and concurrency integration tests.

---

## Technology Stack

| Layer | Technology |
|---|---|
| Language & Runtime | Java 21 (Eclipse Temurin) |
| Framework | Spring Boot 3.4.5 (Web, Security, Data JPA, Validation, JDBC `JdbcClient`) |
| Database & Geospatial | PostgreSQL + PostGIS (`geography(Point, 4326)`, GiST index) |
| Migrations | Flyway (`flyway-core`, `flyway-database-postgresql`) |
| Authentication | JWT (`jjwt` 0.12.6, HMAC-SHA256) + BCrypt |
| API Documentation | `springdoc-openapi-starter-webmvc-ui` 2.8.6 (`/docs`) |
| Real-Time Streaming | Spring `SseEmitter` + `@Async` / `@TransactionalEventListener` |
| Testing | JUnit 5, Mockito, Spring MockMvc, Maven Surefire & Failsafe |
| Deployment | Multi-stage `Dockerfile` (Maven + `eclipse-temurin:21-jre-alpine`) on Render |

---

## Architecture Overview

Tomato Live is a modular monolith structured by domain package under `com.tomato.live`. JPA (`UserRepository`) is used for `users` account lookup/persistence, while orders, payments, dispatch, and geospatial location queries use explicit SQL via Spring's `JdbcClient` for deterministic row-level locking and PostGIS spatial operations.

```mermaid
flowchart LR
  C[Customer] -->|REST / SSE| API[Spring Boot API]
  R[Restaurant] -->|REST| API
  D[Rider] -->|Location Pings & Offer Decisions| API
  A[Admin] -->|Stats, Jobs, Delays| API
  P[Payment Provider] -->|Signed HMAC Webhook| API

  API --> SEC[SecurityConfig & JwtService]
  API --> RL[RateLimitFilter]
  API --> DB[(PostgreSQL + PostGIS)]
  W[DispatchWorker\nrunOnce / expireOffers] -->|SKIP LOCKED + FOR UPDATE| DB
  API -.after commit.-> SSE[TrackingService SSE Broadcaster] --> C
```

---

## Database & PostGIS

Flyway migration [`V1__schema.sql`](src/main/resources/db/migration/V1__schema.sql) enables `CREATE EXTENSION IF NOT EXISTS postgis;` and creates:

- **`users`**, **`customers`**, **`restaurants`**, **`menu_items`**, **`riders`** (with `CONSTRAINT rider_load_within_capacity CHECK (active_load >= 0 AND active_load <= capacity)`)
- **`rider_locations`**: one row per rider with `location geography(Point,4326)` indexed by `GIST` (`rider_locations_gix`)
- **`orders`** & **`order_items`**: `UNIQUE (customer_id, idempotency_key)` and `delivery_location geography(Point,4326)`
- **`dispatch_jobs`**: durable queue per order (`PENDING`, `RUNNING`, `COMPLETED`, `FAILED`, `CANCELLED`)
- **`rider_offers`**: partial unique index `one_live_offer_per_order` on `(order_id) WHERE status IN ('PENDING','ACCEPTED')`
- **`webhook_events`**, **`payments`**, **`delay_classifications`**

---

## Authentication & Authorization

- **Public endpoints:** `POST /api/auth/register`, `POST /api/auth/login`, `POST /api/payments/webhook`, `/docs`, `/swagger-ui/**`, `/v3/api-docs/**` (plus `/api/eval/**` only when `EVAL_ENDPOINTS_ENABLED=true`).
- **Role assignment:** Registration accepts `CUSTOMER`, `RESTAURANT`, or `RIDER`. Attempting to register as `ADMIN` returns `403 Forbidden`.
- **Admin bootstrap:** `AdminBootstrap` creates the initial `ADMIN` account on startup when `ADMIN_EMAIL` is set and `ADMIN_PASSWORD` is at least 12 characters.
- **Authorization:** Stateless `OncePerRequestFilter` in `SecurityConfig` parses `Authorization: Bearer <token>` and grants `ROLE_<ROLE>`. `AdminController` enforces `@PreAuthorize("hasRole('ADMIN')")`, and service/controller checks enforce resource ownership.

---

## Order Lifecycle & Rider Dispatch Workflow

### Order State Machine (`OrderStateMachine`)

```mermaid
stateDiagram-v2
  [*] --> PLACED
  PLACED --> ACCEPTED: Payment verified (webhook) or Admin
  PLACED --> CANCELLED: Customer / Restaurant / Admin
  ACCEPTED --> READY: Restaurant / Admin (enqueues dispatch job)
  ACCEPTED --> CANCELLED: Customer / Restaurant / Admin
  READY --> PICKED_UP: Assigned Rider / Admin
  READY --> CANCELLED: Customer / Restaurant / Admin
  PICKED_UP --> DELIVERED: Assigned Rider / Admin (releases rider load)
  DELIVERED --> [*]
  CANCELLED --> [*]
```

### Rider Dispatch Workflow (`DispatchWorker` & `DispatchService`)

1. Transitioning an order to `READY` inserts/resets a `dispatch_jobs` row (`PENDING`) in the same transaction.
2. `DispatchWorker.runOnce()` (every 250 ms) claims due jobs with `FOR UPDATE SKIP LOCKED` and 30-second leases.
3. `DispatchService.lockNearestRider()` locks the order row first (`FOR UPDATE`), then selects the nearest rider (`ORDER BY l.location <-> rs.location LIMIT 1 FOR NO KEY UPDATE OF r`) satisfying:
   - `r.active_load < r.capacity`
   - `l.last_seen_at > clock_timestamp() - RIDER_OFFLINE_SECONDS`
   - `ST_DWithin(l.location, rs.location, DISPATCH_RADIUS_KM * 1000)`
   - No `REJECTED` or `EXPIRED` offer for the same order within `DECLINE_COOLDOWN_SECONDS`
4. If found, `active_load` is incremented and a `PENDING` offer is created with `OFFER_TIMEOUT_SECONDS` TTL. If none is found, the job backs off exponentially up to 15 seconds (`last_error = 'NO_ELIGIBLE_RIDER'`).
5. `DispatchWorker.expireOffers()` (every 1000 ms) expires overdue offers, decrements `active_load`, and re-enqueues the dispatch job.

---

## Real-Time Tracking (SSE)

- Endpoint: `GET /api/orders/{id}/track` (accessible to the order's customer or `ADMIN`).
- Emits an initial `ORDER_STATUS_CHANGED` snapshot immediately upon subscription, then streams `RIDER_ASSIGNED`, `RIDER_LOCATION_UPDATED`, `ETA_UPDATED`, and `ORDER_DELIVERED` after transaction commits via `@TransactionalEventListener`.
- Closes automatically on `DELIVERED`, `CANCELLED`, or after 30 minutes (with 15-second comment heartbeats to prune dead connections).

---

## Payment Webhook Security

- Endpoint: `POST /api/payments/webhook`
- Header: `X-Signature: t=<unix_seconds>,v1=<hex_hmac_sha256>` computed over `<t>.<raw_body>` using `PAYMENT_WEBHOOK_SECRET`.
- `WebhookSignature.verify()` uses constant-time `MessageDigest.isEqual()` and rejects timestamps outside `WEBHOOK_TOLERANCE_SECONDS` (`401 Unauthorized`).
- `PaymentService.process()` inserts into `webhook_events` (`ON CONFLICT DO NOTHING`) so replayed event IDs return `409 Conflict`, and validates that `amount` matches `orders.total` (`400 Bad Request` on mismatch).

---

## API Documentation & Live Links

- **Live API:** https://tomato-live-api-30yc.onrender.com
- **Swagger UI:** https://tomato-live-api-30yc.onrender.com/docs
- **Local Swagger UI:** http://localhost:8080/docs

---

## Local Setup on Windows (Without Docker)

### Prerequisites
- **Java 21** (JDK 21)
- **Maven 3.9+**
- **PostgreSQL** with **PostGIS** installed natively on Windows

### 1. Initialize PostgreSQL + PostGIS & `.env`

Run the included PowerShell setup script from the project root:

```powershell
.\scripts\setup-db.ps1
```

This creates the `tomato` role, `tomato` (dev) and `tomato_test` (integration test) databases, enables `CREATE EXTENSION IF NOT EXISTS postgis;` in both, and copies `.env.example` to `.env` with a generated `JWT_SECRET`.

### 2. Configure Environment Variables

Review `.env` (git-ignored) and set `PAYMENT_WEBHOOK_SECRET` (and optionally `ADMIN_EMAIL` / `ADMIN_PASSWORD` if you want an initial admin account). See [`.env.example`](.env.example) for all supported variables.

### 3. Start the Application

```powershell
mvn spring-boot:run
```

Flyway runs [`V1__schema.sql`](src/main/resources/db/migration/V1__schema.sql) automatically on startup.

---

## Testing

```powershell
# Run unit tests (RulesTest, SupportServiceTest)
mvn test

# Run full build + unit tests + integration tests (ApiIT, DispatchIT)
mvn verify
```

Integration tests use `@ActiveProfiles("test")` and [`src/test/resources/application-test.yml`](src/test/resources/application-test.yml), connecting to `TEST_DATABASE_URL` (default `jdbc:postgresql://localhost:5432/tomato_test`) so test truncation never affects the `tomato` development database.

---

## Deployment on Render (Docker Runtime)

Render builds the multi-stage [`Dockerfile`](Dockerfile) remotely (no local Docker Desktop required):
1. Connect https://github.com/Praveen-9640/tomato-live (`main` branch) to a Render **Web Service** using the **Docker** runtime.
2. Provision a PostgreSQL database with **PostGIS** support.
3. Configure environment variables in Render (`DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD`, `JWT_SECRET`, `PAYMENT_WEBHOOK_SECRET`, and optional dispatch/rate-limit settings). Render injects `PORT` automatically.

---

## Security Best Practices

- Never commit `.env` or real secrets (excluded via `.gitignore` and `.dockerignore`).
- Keep `EVAL_ENDPOINTS_ENABLED=false` in production so `/api/eval/actors` is disabled.
- Use a strong random `JWT_SECRET` (32+ characters), `PAYMENT_WEBHOOK_SECRET`, and `ADMIN_PASSWORD` (12+ characters).
- Container runs as a non-root `app` user in `eclipse-temurin:21-jre-alpine`.

---

## Project Structure

```text
tomato-live/
├── Dockerfile
├── .dockerignore
├── .env.example
├── pom.xml
├── scripts/
│   └── setup-db.ps1
├── src/
│   ├── main/
│   │   ├── java/com/tomato/live/
│   │   │   ├── admin/          # AdminController
│   │   │   ├── auth/           # AuthController
│   │   │   ├── common/         # ApiException, Db, ErrorResponse, Geo, GlobalExceptionHandler, RateLimitFilter
│   │   │   ├── config/         # AppProperties, AsyncConfig, OpenApiConfig, SchedulingConfig
│   │   │   ├── dispatch/       # DispatchQueue, DispatchService, DispatchWorker, OfferController
│   │   │   ├── evaluation/     # EvalController (conditional on app.eval-enabled)
│   │   │   ├── orders/         # OrderController, OrderService, OrderStateMachine, OrderStatus, OrderView
│   │   │   ├── payments/       # PaymentService, PaymentWebhookController, WebhookSignature
│   │   │   ├── restaurants/    # RestaurantController
│   │   │   ├── riders/         # RiderController, RiderLocationService, RiderMoved
│   │   │   ├── security/       # AuthUser, JwtService, Role, SecurityConfig
│   │   │   ├── support/        # SupportController, SupportService, DelayClassifier, tools & composer
│   │   │   ├── tracking/       # EtaService, TrackingController, TrackingService
│   │   │   └── users/          # AccountService, AdminBootstrap, UserAccount, UserRepository
│   │   └── resources/
│   │       ├── application.yml
│   │       └── db/migration/V1__schema.sql
│   └── test/
│       ├── java/com/tomato/live/
│       │   ├── ApiIT.java
│       │   ├── DispatchIT.java
│       │   ├── IntegrationTestBase.java
│       │   ├── RulesTest.java
│       │   └── SupportServiceTest.java
│       └── resources/application-test.yml
└── submission/                 # Final submission documentation package
```

---

## Future Improvements

- Externalize SSE fan-out (`LISTEN/NOTIFY` or Redis Pub/Sub) and rate limiting (Redis) for multi-instance horizontal scaling.
- Add route-aware ETA and multi-stop batching instead of straight-line Haversine distance with `ROUTE_FACTOR`.
- Add an automated reassignment flow if an assigned rider goes offline before pickup.
- Integrate an LLM implementation behind `AnswerComposer` for natural-language support phrasing.
