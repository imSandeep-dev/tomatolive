# Tomato Live: order dispatch and live tracking backend

**Live:** https://tomatolive-h4bb.onrender.com  ·  **API docs (OpenAPI/Swagger):** https://tomatolive-h4bb.onrender.com/docs  ·  **Health:** `/actuator/health`

When an order is READY, the nearest free rider gets an offer within seconds. One order never goes to two riders, a rider never holds more orders than their capacity, and the customer watches the rider move live with an ETA.

See [ARCHITECTURE.md](ARCHITECTURE.md) for the diagram, data model and trade-offs.

## Stack and modules
Java 21, Spring Boot, PostgreSQL (orders, offers, payment events), Redis (rider GEO index, dispatch queue, rate limits). One deployable with these modules:

| Module | Responsibility |
|---|---|
| `auth` | JWT login/register, roles, security config, admin seeding |
| `order` | Order API, state machine, idempotent creation |
| `payment` | Signed webhook, replay protection |
| `location` | Rider pings (Redis GEO), nearest-rider search, offline detection |
| `dispatch` | Queue, worker threads, offers, accept, sweeper |
| `tracking` | SSE gateway, ETA |
| `support` | AI support (tool calls), delay classification, ops view |
| `common` | Error format, rate limiting |

## Roles and errors
Roles: `CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN` (JWT, HS256, 7 days). `POST /api/auth/register` creates the first three; the admin is seeded from `ADMIN_EMAIL` / `ADMIN_PASSWORD`, so nobody can self-register as admin.

Every error uses one format: `{"error":{"status":409,"message":"Illegal transition PLACED -> DELIVERED"}}`
Codes used: 400 validation, 401 missing/invalid token, 403 wrong role, 404 not found (also for other users' orders), 409 conflict (illegal transition, expired offer, idempotency clash), 429 rate limit, 500 unexpected.

## Endpoints
| Method and path | Who | Notes |
|---|---|---|
| `POST /api/auth/register`, `/api/auth/login` | public | returns `{id, token}` |
| `POST /api/orders` | customer | header `Idempotency-Key` required |
| `GET /api/orders/{id}` | owner or admin | `id`, `status`, `total`, `paid`, `restaurant_id`, `rider_id` |
| `POST /api/orders/{id}/status` | see state machine | body `{"status":"ACCEPTED"}` |
| `GET /api/orders/{id}/track` | order owner or admin | SSE, see Live tracking |
| `POST /api/riders/{id}/location` | that rider | body `{"lat":17.72,"lng":83.30}` |
| `GET /api/riders/{id}/offers` | that rider | `{"offers":[{"offer_id","order_id"}]}` |
| `POST /api/riders/{id}/offers/{offerId}/accept` | that rider | 409 if expired or taken |
| `POST /api/payments/webhook` | provider (signed) | see Payments |
| `POST /api/support/ask` | anyone with access to the order | AI support |
| `GET /api/admin/delays` | admin | delay reason per active order |
| `POST /api/eval/actors` | test hook | enabled by `EVAL_ENABLED=true` |

**Create order body:**
```json
{"restaurant_id": 1, "items": [{"name": "Biryani", "price": 250, "quantity": 2}], "drop": {"lat": 17.72, "lng": 83.30}}
```
`items` can be replaced by a plain `"total"` (alias `"amount"`). `drop` is optional and defaults to the customer's stored location. When items are given, the server computes the total from them.

## Order state machine
`PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED`, plus `CANCELLED`.

| Transition | Allowed roles |
|---|---|
| ACCEPTED, READY | the order's restaurant, admin. ACCEPTED also requires payment. |
| PICKED_UP, DELIVERED | the assigned rider, admin |
| CANCELLED from PLACED | customer, restaurant, admin |
| CANCELLED from ACCEPTED | restaurant, admin |
| CANCELLED from READY | admin |
| anything else | rejected with 409 |

The order row is locked (`SELECT ... FOR UPDATE`) while a transition is checked and applied, so two conflicting updates run one after the other.

**Idempotent creation:** a unique constraint on (customer, `Idempotency-Key`). A retry returns the original order; two simultaneous retries insert once. The same key with a different body returns 409.

## Payments (M6)
`POST /api/payments/webhook`, header `X-Signature: t=<unix>,v1=<hex HMAC-SHA256(secret, "<t>.<raw body>")>`, secret from `WEBHOOK_SECRET` (`whsec_aiopen_r2_test` on this deployment).
- The signature is checked over the **raw bytes** in constant time. A bad or missing signature gets 400.
- Timestamps more than 5 minutes old are rejected (400), which stops replay of captured requests.
- The event `id` is claimed with `INSERT ... ON CONFLICT DO NOTHING`. A repeated event returns `200 {"status":"duplicate"}` and changes nothing, so provider retries stop but nothing is processed twice.
- The amount must equal the order total (400 otherwise). Only after this does the order become `paid`, and only a paid order can be ACCEPTED.

## Rider locations (M3)
Each ping is two Redis writes: `GEOADD riders:geo` and a "last seen" entry in a sorted set. No SQL on the hot path. A rider silent for 60 s is ignored by searches and removed by a cleanup job every 10 s. Nearest-rider search is `GEOSEARCH` within 5 km, sorted by distance.

## Dispatch (M4)
1. When an order becomes READY, its id is pushed to a Redis queue after the transaction commits. Dispatch never runs inside the HTTP request.
2. Four worker threads pop ids. A worker finds up to 20 nearest online riders, skips riders who are already full or were offered this order in the last 2 minutes, and creates a 30-second offer for the nearest eligible one.
3. A sweeper runs every 3 s: it expires old offers and re-queues READY orders that have no live offer, so an order moves on to the next rider automatically. A short Redis key stops the same order being queued twice.
4. `GET /api/riders/{id}/offers` lists the rider's live offers. `POST .../accept` assigns the order.

**Safety under parallel dispatch:**
- Creating an offer and accepting one both lock the order row, then re-check that it is still READY, unassigned and has no live offer.
- The rider row is locked while capacity is counted (assigned orders plus live offers), so an offer reserves a slot. Locks are always taken order first, then rider, so there are no deadlocks.
- The capacity check done before the lock is only a fast filter; the real check happens again under the lock.

## Live tracking (SSE)
`GET /api/orders/{id}/track` with header `Authorization: Bearer <jwt>` (the order's customer, or admin). The server sends the current state on connect, then again on every status change and every rider ping. Each event's data is JSON:
```json
{"order_id": 1, "status": "PICKED_UP", "rider": {"lat": 17.7, "lng": 83.3}, "eta_seconds": 240}
```
`rider` and `eta_seconds` are null until a rider with a location from the last 60 s is assigned. ETA is the straight-line distance at 20 km/h, plus 5 minutes of handover while the order is READY. SSE connections are held in memory, so this runs as a single instance.

## AI support (M7)
`POST /api/support/ask` with `{"question":"where is my order?","order_id":1}`. `order_id` is optional for customers (their latest order is used).
Response: `{"answer":"...","order_id":1,"tools_used":["get_order_status"],"mode":"llm"}`.

The model can only call two tools, `get_order_status` and `get_delay_analysis`. They read real order data and check the caller's access, and the model must answer only from tool results. If the LLM is unavailable or rate limited, rules call the same tools (`"mode":"rules"`), so answers are still grounded and a status is never invented.

Delay reasons, also shown to ops at `GET /api/admin/delays`: `PAYMENT_PENDING`, `RESTAURANT_NOT_ACCEPTING`, `RESTAURANT_SLOW_PREP`, `NO_RIDER_AVAILABLE`, `RIDER_SLOW_TO_PICKUP`, `SLOW_DELIVERY`, `ON_TRACK`, `NONE`.

## Rate limiting (bonus)
`POST /api/auth/login` and `POST /api/support/ask` are limited per IP per minute using Redis counters. Over the limit returns 429 with `Retry-After`. If Redis is unavailable, requests are not blocked.

## Answers to the walkthrough questions
**How do you prevent double assignment?** Offer creation and acceptance both lock the order row and re-check its state, so only one transaction can win. Capacity is counted under a lock on the rider row, and offers count toward capacity.

**What happens if a rider accepts after the timeout?** `accept` checks the offer's expiry inside the lock, so it returns 409 even if the sweeper has not run yet. The sweeper then expires the offer and the order is offered to the next rider.

**How do location writes scale?** Each ping is two O(log n) Redis operations and no SQL. A rider that stops pinging is dropped after 60 s.

## Setup (local)
1. `docker compose up -d` (Postgres on 5433, Redis on 6379)
2. Set the variables from `.env.example` in your shell or IDE (Spring does not read `.env` by itself), at least `EVAL_ENABLED=true`
3. `./mvnw spring-boot:run`, then open http://localhost:8080/docs

## Test logins
- Customer, restaurant and rider tokens: `POST /api/eval/actors` with
  `{"riders":1,"restaurants":1,"customers":1,"near":{"lat":17.72,"lng":83.30},"rider_capacity":2}`
- Or register: `POST /api/auth/register` with `{"email","password","role"}` (roles CUSTOMER, RESTAURANT, RIDER)
- Admin: `admin@tomato.local`, password given in the submission form

## Tests
- `./mvnw test`: unit tests for delay classification
- `node tools/race-test.mjs`: dispatch races (parallel accepts of one offer, rider capacity, accept after the 30 s timeout)
- `node tools/simulate.mjs`: 100 riders and 300 orders in 2 minutes (set `BASE`, `RIDERS`, `ORDERS`, `MINUTES`); reports double assignments and the maximum orders held by one rider

## Deployment
Docker image built from the `Dockerfile` (Maven build, then a Java 21 JRE) and deployed on Render with managed PostgreSQL and Redis. Environment variables: `DB_URL`, `DB_USER`, `DB_PASSWORD`, `REDIS_URL`, `JWT_SECRET`, `EVAL_ENABLED`, `WEBHOOK_SECRET`, `ADMIN_EMAIL`, `ADMIN_PASSWORD`, `LLM_BASE_URL`, `LLM_API_KEY`, `LLM_MODEL`. See `.env.example`.

## Feature status
| Item | Status |
|---|---|
| M1 Auth, roles, validation, one error format | Done |
| M2 State machine, idempotent orders | Done |
| M3 Redis GEO locations, 60 s offline | Done |
| M4 Dispatch, 30 s offers, race-safe | Done |
| M5 SSE tracking with ETA | Done |
| M6 Signed, idempotent webhook | Done |
| M7 AI support with tool calls, ops delay list | Done |
| G1 Race tests | Done |
| G2 Simulator | Done |
| Bonus: rate limiting (login and support) | Done |
| Bonus: batching, surge-aware assignment | Not built |

## Known limits
- SSE connections live in memory, so one instance only. Several instances would need Redis pub/sub.
- ETA is straight-line distance at a fixed speed, with no road routing.
- Riders poll for offers rather than receiving pushes.
- Redis data can be lost on restart. Riders reappear on their next ping, and the sweeper re-queues READY orders.

## AI usage log
I used Claude (chat) as a pair programmer across five days.
- Day 1: stack choice, project setup, JWT auth, error format, eval hook, Render deployment.
- Day 2: orders, state machine, idempotency, payment webhook.
- Day 3: Redis GEO locations, dispatch queue, offers, accept.
- Day 4: SSE tracking and ETA, AI support, ops delay list.
- Day 5: race tests, simulator, rate limiting, performance fixes, documentation.

Claude drafted most of the code. I ran and tested every part (Postman, Node scripts, load runs), fixed environment problems (Docker, ports, time zone, Maven rate limits, Render sizing), and studied the code until I could explain it. What I verified by testing: idempotent orders, webhook signing and replay, offer expiry, parallel accepts, capacity limits.