# Tomato Live

Backend for order dispatch and live rider tracking.

> **Verification status.** This code was written where Maven, PostgreSQL and network access were unavailable.
> All Java files pass a syntax parse, and the pure logic (ETA, state machine, webhook signature, delay rules,
> question intent) passed a standalone check. It has **not** been type-checked against its dependencies, built,
> started, or run through the test suite or simulator. Run `mvn verify` first.

## Architecture
One Spring Boot application with PostgreSQL/PostGIS as the only infrastructure.

```mermaid
flowchart LR
  C[Customer] -->|REST, SSE| API
  R[Restaurant] -->|REST| API
  D[Rider] -->|pings, offers| API
  P[Payment provider] -->|signed webhook| API
  API[Spring Boot API] --> DB[(PostgreSQL + PostGIS)]
  W[Dispatch worker and expiry sweeper] -->|claim, lock, offer| DB
  API -.after commit.-> SSE[SSE broadcaster] --> C
```

## Stack
Java 21, Spring Boot 3.4, Spring Security, JWT (jjwt), Spring JDBC and JPA, Flyway, PostGIS, springdoc, JUnit 5,
Mockito.

JPA is used for accounts only. Orders, dispatch and locations use explicit SQL through `JdbcClient`, because
their correctness depends on specific locks and spatial queries.

## Features
JWT with four roles, idempotent order creation, a strict state machine, signed payment webhooks, PostGIS
dispatch with a durable queue, SSE tracking with ETA, database-grounded support answers, delay classification,
evaluation hooks, and rate limiting on login, register and support.

## Structure
`src/main/java/com/tomato/live/`: `config security auth users restaurants riders orders payments dispatch
tracking support admin evaluation common`. Customers live in `users`; notifications are part of `tracking`.

## Database
`users` has one profile row in `customers`, `restaurants` or `riders`. `orders` has `order_items` priced from
`menu_items`. `rider_locations` holds one row per rider (GiST index). `dispatch_jobs` has one row per order.
`rider_offers` records every offer. `webhook_events`, `payments` and `delay_classifications` complete the schema
(`src/main/resources/db/migration`).

## Setup
Needs JDK 21, Maven 3.9+, PostgreSQL with PostGIS installed natively (no Docker required), and Python 3.9+ (for the simulator).

Windows PowerShell (native PostgreSQL + PostGIS):

    .\scripts\setup-db.ps1
    mvn test
    mvn verify
    mvn spring-boot:run

The setup script creates the `tomato` role, the `tomato` (dev) and `tomato_test` (integration test) databases, enables the `postgis` extension in both, and initializes `.env` from `.env.example` with a generated `JWT_SECRET`.

Linux / macOS (with local PostgreSQL + PostGIS):

    cp .env.example .env      # then set JWT_SECRET (32+ characters)
    # ensure databases `tomato` and `tomato_test` exist with `CREATE EXTENSION postgis;`
    mvn verify
    mvn spring-boot:run

API documentation: <http://localhost:8080/docs>.

## Configuration
`.env` in the working directory is loaded automatically; real environment variables override it.

| Variable | Default | Meaning |
|---|---|---|
| DATABASE_URL, DATABASE_USERNAME, DATABASE_PASSWORD | local `tomato` | JDBC connection |
| JWT_SECRET | required | HMAC key, 32+ characters |
| JWT_EXPIRATION | 12h | Token lifetime |
| PAYMENT_WEBHOOK_SECRET | required | Webhook HMAC secret |
| EVAL_ENDPOINTS_ENABLED | false | Exposes `/api/eval/**` without authentication |
| DISPATCH_RADIUS_KM | 5 | Search radius from the restaurant |
| OFFER_TIMEOUT_SECONDS | 30 | Offer lifetime |
| RIDER_OFFLINE_SECONDS | 60 | Silence after which a rider is offline |
| DECLINE_COOLDOWN_SECONDS | 120 | Before the same order is re-offered to a rider who declined |
| ETA_AVERAGE_SPEED_KMH / ROUTE_FACTOR | 25 / 1.3 | ETA model |
| RATE_LIMIT_PER_MINUTE | 30 | Per client address and path |
| ADMIN_EMAIL, ADMIN_PASSWORD | empty | Creates the first admin (password 12+ characters) |

## Tests and simulator
`mvn test` runs unit tests. `mvn verify` runs unit and integration tests against the configured local PostgreSQL/PostGIS test database (`TEST_DATABASE_URL`, defaulting to `jdbc:postgresql://localhost:5432/tomato_test`). For the simulator, set `EVAL_ENDPOINTS_ENABLED=true`, start the app, then run:

    python scripts/simulator.py --riders 100 --orders 300

## API
| Method and path | Who | Notes |
|---|---|---|
| POST /api/auth/register, /api/auth/login | public | `ADMIN` cannot self-register |
| GET /api/auth/me | any | |
| GET /api/restaurants/{id}/menu | any | |
| POST /api/restaurants/{id}/menu, /availability | owner, admin | |
| POST /api/orders | customer | requires `Idempotency-Key`; 201 new, 200 repeat, 409 changed payload |
| GET /api/orders, /api/orders/{id} | participants, admin | |
| POST /api/orders/{id}/status | see below | body `{"status":"READY"}` |
| GET /api/orders/{id}/track | customer, admin | SSE |
| POST /api/riders/{id}/location | that rider | `{"lat":16.5,"lng":80.6}`, returns 204 |
| GET /api/riders/{id} | rider, admin | online state |
| GET /api/riders/{id}/offers | rider, admin | `{"offers":[{"offer_id","order_id"}]}` |
| POST .../offers/{offerId}/accept, /reject | that rider | |
| POST /api/payments/webhook | signature | |
| POST /api/support/ask | customer, admin | `{"order_id","question"}` |
| GET /api/admin/stats, /delays, /dispatch/jobs | admin | |
| POST /api/eval/actors | public when enabled | |

State machine: `PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED`. Restaurants accept and mark ready; the
assigned rider picks up and delivers; customer or restaurant may cancel before pickup. Admins may do any legal
move. `ACCEPTED` needs verified payment, and the success webhook performs that move itself.

Order body (`delivery` falls back to the customer's registered location; items take `menu_item_id` or `name`):

    {"restaurant_id":"<uuid>","items":[{"name":"Biryani","quantity":1}],"delivery":{"lat":16.51,"lng":80.61}}

## Payment webhook signing

    BODY='{"id":"evt_123","type":"payment.succeeded","data":{"order_id":"<uuid>","amount":250.00}}'
    T=$(date +%s)
    SIG=$(printf '%s.%s' "$T" "$BODY" | openssl dgst -sha256 -hmac "$PAYMENT_WEBHOOK_SECRET" | awk '{print $NF}')
    curl -X POST localhost:8080/api/payments/webhook -H 'Content-Type: application/json' \
      -H "X-Signature: t=$T,v1=$SIG" --data-binary "$BODY"

Bad or stale (over 300 s) signatures get 401, wrong amounts 400, replayed event ids 409.

## SSE tracking

    curl -N -H "Authorization: Bearer $TOKEN" localhost:8080/api/orders/$ORDER_ID/track

Browser `EventSource` cannot send headers, so use a fetch-based SSE client. The first event is a snapshot.
Streams close on delivery, cancellation or after 30 minutes; reconnect to resume (there is no replay).

## Concurrency strategy
- Every offer decision (dispatch, accept, reject, expire, cancel) first locks the order row, so decisions about
  one order happen one at a time.
- Lock order is order row, then rider row.
- Workers claim jobs with `FOR UPDATE SKIP LOCKED`. A crashed worker's lease expires after 30 s.
- A partial unique index allows only one `PENDING` or `ACCEPTED` offer per order.
- Accept is a conditional update (`PENDING` and not expired by `clock_timestamp()`), plus
  `rider_id IS NULL` on the order. An expired or replaced offer never returns to `PENDING`.

## Rider capacity
`riders.active_load` counts pending offers and undelivered accepted orders. It is incremented under the rider
row lock and released on reject, expiry, cancel or delivery. A check constraint forbids values above capacity.

## Dispatch and timeouts
Marking `READY` inserts a job in the same transaction. The worker (every 250 ms) offers to the nearest online
rider in radius with spare capacity. The sweeper (every second) expires offers and re-queues. With no eligible
rider the job backs off 2, 4, 8, then 15 s. Ten processing errors mark a job `FAILED`.

## Support and delay rules
Tools read the database; a deterministic composer writes the answer from their results. No AI model is called.
`AnswerComposer` is the extension point for one. Delay thresholds: payment over 5 min, preparation over 20 min,
no rider over 2 min, stale location, or under 8 km/h after pickup.

## Scaling location ingestion
Each ping is one upsert, so 100 riders produce about 20 writes per second. At much larger scale, consider
batching, a separate location store, and partitioning by city.

## Known limitations
- Single instance for SSE and rate limiting; behind a proxy, rate limiting sees the proxy address.
- ETA is straight-line distance times a factor; it ignores preparation time and a rider's other stops.
- A rider who goes offline after accepting keeps the order; there is no reassignment endpoint.
- Cancelling a paid order marks `REFUND_PENDING`; no refund is issued.
- Capacity allows two orders per rider, but there is no route-aware batching or surge logic.
- Tokens cannot be revoked before expiry.

## Future improvements
Reassignment of abandoned orders, routing-engine ETAs, `LISTEN/NOTIFY` fan-out for multiple instances,
route-aware batching, surge-aware assignment and refresh tokens.
