# Architecture

One Spring Boot deployable with clear modules. PostgreSQL holds data that must be correct; Redis holds data that must be fast and can be rebuilt.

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

## Request flow
```
Customer -> POST /api/orders (Idempotency-Key) -> Postgres
Provider -> POST /api/payments/webhook (HMAC)  -> order marked paid
Restaurant -> status ACCEPTED -> READY -> after commit, order id pushed to Redis queue
Dispatch worker (4 threads) -> Redis GEO search -> offer (30 s) in Postgres
Rider -> GET offers -> POST accept -> order.riderId set (locked)
Rider -> POST location every 5 s -> Redis GEO + last-seen
Customer -> GET /track (SSE) <- status and rider updates with ETA
```

## Data
- Postgres: `users`, `orders`, `offers`, `processed_events`.
- Redis: `riders:geo` (positions), `riders:seen` (last ping time), `dispatch:queue` (order ids), `rl:*` (rate limit counters).

## Concurrency
- Offer creation and acceptance both lock the order row, then re-check: still READY, no rider, no live offer.
- The rider row is locked while capacity is counted (assigned orders + live offers). Lock order is always order, then rider, so there are no deadlocks.
- Accept checks the offer expiry inside the lock, so a late accept returns 409 even if the sweeper has not run.
- A sweeper runs every 3 s: it expires old offers and re-queues READY orders with no live offer. A Redis key prevents duplicate queue entries.

## Idempotency
- Orders: unique (customer, Idempotency-Key); same key with a different body returns 409.
- Webhook: HMAC over the raw body, 5 minute timestamp window, event id claimed once. A repeated event returns 200 and changes nothing.

## Failure handling
- Redis data lost: riders reappear on their next ping; the sweeper re-queues READY orders. Orders and offers are never in Redis only.
- Worker crash: offers are created in a transaction, so nothing is half-done; the sweeper retries within 3 s.
- LLM unavailable: support falls back to rules that call the same tools.

## Scaling and known limits
- Location writes are O(log n) Redis operations and no SQL.
- SSE connections are held in memory, so one instance only. Several instances would need Redis pub/sub.
- ETA is straight-line distance at 20 km/h plus 5 minutes of handover while the order is READY. No road routing.
- Rider access to `/track` and the API needs the `Authorization` header.
