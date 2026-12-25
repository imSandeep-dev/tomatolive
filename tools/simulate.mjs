import { api, actors, placeOrder, makeReady, ping, offers, accept, sleep } from "./lib.mjs";

const RIDERS = +(process.env.RIDERS || 100);
const ORDERS = +(process.env.ORDERS || 200);
const MINUTES = +(process.env.MINUTES || 2);
const pick = (xs) => xs[Math.floor(Math.random() * xs.length)];

const a = await actors(RIDERS, 10, 50, 2);
const acceptedBy = new Map(); // orderId -> riders whose accept returned 200
const active = new Map();
const mine = new Set();
let maxActive = 0, delivered = 0, placed = 0, failedOrders = 0, stop = false;
console.log(`Simulating ${ORDERS} orders and ${RIDERS} riders over ${MINUTES} min...`);

async function deliver(r, id) {
    await sleep(2000);
    await api("POST", `/api/orders/${id}/status`, { token: r.token, body: { status: "PICKED_UP" } });
    await sleep(3000);
    active.set(r.id, active.get(r.id) - 1);   // free our slot just before the server frees its own
    const d = await api("POST", `/api/orders/${id}/status`, { token: r.token, body: { status: "DELIVERED" } });
    if (d.status === 200 && mine.has(id)) delivered++;
}

async function riderLoop(r) {
    let lat = 17.72 + (Math.random() - 0.5) * 0.02, lng = 83.3 + (Math.random() - 0.5) * 0.02;
    let lastPing = 0;
    active.set(r.id, 0);
    while (!stop) {
        if (Date.now() - lastPing >= 5000) {
            lat += (Math.random() - 0.5) * 0.001;
            lng += (Math.random() - 0.5) * 0.001;
            await ping(r, lat, lng);
            lastPing = Date.now();
        }
        for (const o of await offers(r)) {
            const res = await accept(r, o.offer_id);
            if (res.status !== 200) continue;
            const id = res.data.order_id;
            acceptedBy.set(id, [...(acceptedBy.get(id) ?? []), r.id]);
            active.set(r.id, active.get(r.id) + 1);
            maxActive = Math.max(maxActive, active.get(r.id));
            deliver(r, id);
        }
        await sleep(1500);
    }
}

async function orderFlow() {
    await sleep(Math.random() * MINUTES * 60_000);
    const rest = pick(a.restaurants);
    const o = await placeOrder(pick(a.customers), rest);
    if (!o?.id) {
        mine.add(o.id);
        failedOrders++; return;
    }
    await sleep(500 + Math.random() * 1500);
    await makeReady(o, rest);
    placed++;
}

const riderLoops = a.riders.map(riderLoop);
await Promise.all(Array.from({ length: ORDERS }, orderFlow));
const deadline = Date.now() + 3 * 60_000;
while (delivered < placed && Date.now() < deadline) await sleep(2000);
stop = true;
await Promise.all(riderLoops);

const doubles = [...acceptedBy.values()].filter((v) => v.length > 1).length;
console.log(`orders placed: ${placed}, failed to place: ${failedOrders}`);
console.log(`orders delivered: ${delivered}`);
console.log(`double assignments: ${doubles}  (must be 0)`);
console.log(`max orders held by one rider: ${maxActive}  (capacity is 2)`);
process.exit(doubles === 0 && maxActive <= 2 ? 0 : 1);