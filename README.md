# Tomato Live: order dispatch and live tracking backend

**Live:** https://tomatolive-h4bb.onrender.com  ·  **API docs (OpenAPI/Swagger):** https://tomatolive-h4bb.onrender.com/docs  ·  **Health:** `/actuator/health`

When an order is READY, the nearest free rider gets an offer within seconds. One order never goes to two riders, a rider never holds more orders than their capacity, and the customer watches the rider move live with an ETA.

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
| `POST /api/orders/{id}/status` | see below | body `{"status":"ACCEPTED"}` |
| `GET /api/orders/{id}/track` | order owner or admin | SSE |
| `POST /api/riders/{id}/location` | that rider | body `{"lat":17.72,"lng":83.30}` |
| `GET /api/riders/{id}/offers` | that rider | `{"offers":[{"offer_id","order_id"}]}` |
| `POST /api/riders/{id}/offers/{offerId}/accept` | that rider | 409 if expired or taken |
| `POST /api/payments/webhook` | provider (signed) | see Payments |
| `POST /api/support/ask` | customer or admin | AI support |
| `GET /api/admin/delays` | admin | delay reason per active order |
| `POST /api/eval/actors` | test hook | enabled by `EVAL_ENABLED=true` |

**Create order body:** `{"restaurant_id": 1, "items": [{"name":"Biryani","price":250,"quantity":2}], "drop": {"lat":17.72,"lng":83.30}}`.
`items` can be replaced by a plain `"total"` (alias `"amount"`). `drop` is optional and defaults to the customer's stored location. The total is computed on the server from the items when they are given.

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
2. Four worker threads pop ids. A worker finds up to 20 nearest online riders, skips riders who are already full or were recently offered this order, and creates a 30-second offer for the nearest eligible one.
3. A sweeper runs every 3 s: it expires old offers and re-queues READY orders that have no live offer, so an order moves on to the next rider automatically. A rider who lets an offer lapse is skipped for that order for 2 minutes.