# Tomato Live — order dispatch and live tracking backend

Live: https://tomatolive-h4bb.onrender.com/  ·  API docs: /docs

## Stack
Java 21, Spring Boot, PostgreSQL (orders, offers), Redis (rider GEO index, dispatch queue, rate limits).
One deployable, modules: auth, order, payment, location, dispatch, tracking, support.

## Live tracking contract
`GET /api/orders/{id}/track` (SSE, header `Authorization: Bearer <jwt>`, customer who owns the order).
Events are named `update`:
`{"order_id":1,"status":"PICKED_UP","rider":{"lat":17.7,"lng":83.3},"eta_seconds":240}`
`rider` and `eta_seconds` are null until a rider with a fresh location is assigned.
Sent on connect, on every status change and on every rider ping.

## Test hooks
`POST /api/eval/actors` (env `EVAL_ENABLED=true`), webhook secret env `WEBHOOK_SECRET`.

## How it works
- Auth: JWT, roles customer, restaurant, rider, admin. Errors: `{"error":{"status","message"}}`.
- State machine: PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED, cancellation rules in `OrderService`. Orders accept only after payment.
- Idempotent orders: unique (customer, Idempotency-Key); same key + different body returns 409.
- Webhook: HMAC-SHA256 over `<t>.<raw body>`, 5 minute tolerance, event id claimed once.
- Dispatch: READY pushes to a Redis queue, worker threads offer to the nearest online rider within 5 km; offers expire after 30 s.
- AI support: `/api/support/ask`, LLM with tool calls (rules fallback), reads only real order data. Ops: `/api/admin/delays`.
- Bonus: rate limiting on login and support.

## Double assignment, late accepts, location scale
1. Double assignment: offer creation and acceptance both lock the order row; a live offer or an assigned rider blocks any other. Rider rows are locked in a fixed order (order, then rider) to avoid deadlocks.
2. Accept after timeout: the expiry is checked inside the lock, so it returns 409 even if the sweeper has not run. The sweeper then re-queues the order for the next rider.
3. Location writes: each ping is two O(log n) Redis writes (GEO + last-seen). Riders silent for 60 s are removed.

## Run and test
`docker compose up -d` then `./mvnw spring-boot:run`.
`node tools/race-test.mjs` (dispatch races) and `node tools/simulate.mjs` (200 orders, 100 riders).