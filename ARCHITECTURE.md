# Architecture

One Spring Boot deployable with clear modules. PostgreSQL holds data that must be correct; Redis holds data that must be fast and can be rebuilt.

## Diagram
```mermaid
flowchart LR
  C[Customer] -->|POST /api/orders| API[Spring Boot API]
  P[Payment provider] -->|signed webhook| API
  R[Restaurant] -->|status ACCEPTED, READY| API
  API --> PG[(PostgreSQL)]
  API -->|order id after commit| Q[(Redis queue)]
  Q --> W[Dispatch workers]
  W --> PG
  W --> G[(Redis GEO)]
  RD[Rider] -->|ping every 5 s| G
  RD -->|offers, accept| API
  API -->|SSE| C
```

## Modules
| Module | Responsibility |
|---|---|
| `auth` | JWT login, four roles, security rules, admin seeded from env |
| `order` | Order API, idempotent creation, state machine |
| `payment` | Signed webhook, replay protection |
| `location` | Rider pings in Redis GEO, offline detection |
| `dispatch` | Queue, workers, offers, accept, sweeper |
| `tracking` | SSE gateway, ETA |
| `support` | AI support with tool calls, delay classification, ops list |
| `common` | One error format, rate limiting |

## Data model
| Store | Contents |
|---|---|
| Postgres `users` | id, email (unique), password_hash, role, capacity, lat, lng |
| Postgres `orders` | id, customer_id, restaurant_id, rider_id, status, paid, total, idempotency_key, request_hash, pickup and drop lat/lng, created/accepted/ready/assigned/picked_up/delivered timestamps. Unique (customer_id, idempotency_key) |
| Postgres `offers` | id, order_id, rider_id, status (OFFERED, ACCEPTED, EXPIRED), expires_at, created_at |
| Postgres `processed_events` | id (webhook event id, primary key) |
| Redis `riders:geo` | rider positions (GEO) |
| Redis `riders:seen` | last ping time per rider (sorted set) |
| Redis `dispatch:queue`, `dispatch:pending:*` | order ids to dispatch, and a short key that stops duplicate queue entries |
| Redis `rl:*` | rate limit counters |

## Concurrency
- Offer creation and acceptance both lock the order row, then re-check: still READY, no rider, no live offer.
- The rider row is locked while capacity is counted (assigned orders + live offers). Lock order is always order, then rider, so there are no deadlocks.
- Accept checks the offer expiry inside the lock, so a late accept returns 409 even if the sweeper has not run.
- A sweeper runs every 3 s: it expires old offers and re-queues READY orders with no live offer. A rider who let an offer lapse is skipped for that order for 2 minutes.

## Idempotency
- Orders: unique (customer, Idempotency-Key); same key with a different body returns 409.
- Webhook: HMAC over the raw body, 5 minute timestamp window, event id claimed once. A repeated event returns 200 and changes nothing.

## Failure handling
- Redis data lost: riders reappear on their next ping; the sweeper re-queues READY orders. Orders and offers are never in Redis only.
- Worker crash: offers are created in a transaction, so nothing is half-done; the sweeper retries within 3 s.
- LLM unavailable: support falls back to rules that call the same tools.

## Trade-offs
- Postgres row locks, not Redis locks: orders, offers and payments need transactions, so the lock lives with the data.
- Sweeper every 3 s, not event-driven: simpler and self-healing, at the cost of up to 3 s extra latency.
- Riders poll for offers, no push: simple and testable; push would add a second realtime channel.
- SSE, not WebSocket: updates only flow from server to customer.
- ETA is straight-line distance at 20 km/h: cheap and sensible, but no road routing.
- Offers reserve rider capacity: this prevents over-assignment, but can briefly hold a slot for an offer that is never accepted.
- A repeated webhook returns 200 and changes nothing: idempotent processing, not an error.
- LLM with a rules fallback: answers stay grounded if the model is down or rate limited.

## Scaling and known limits
- Location writes are O(log n) Redis operations with no SQL.
- SSE connections are held in memory, so one instance only. Several instances would need Redis pub/sub.
- Rider and order APIs need the `Authorization` header, including `/track`.