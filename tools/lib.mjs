import crypto from "node:crypto";

export const BASE = process.env.BASE || "http://localhost:8080";
const SECRET = process.env.WEBHOOK_SECRET || "whsec_aiopen_r2_test";
export const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

export async function api(method, path, { token, body, raw, headers = {} } = {}) {
    const hasBody = body !== undefined || raw !== undefined;
    const res = await fetch(BASE + path, {
        method,
        headers: {
            ...(hasBody ? { "Content-Type": "application/json" } : {}),
            ...(token ? { Authorization: `Bearer ${token}` } : {}),
            ...headers,
        },
        body: raw ?? (body !== undefined ? JSON.stringify(body) : undefined),
    });
    let data = null;
    try { data = await res.json(); } catch {}
    return { status: res.status, data };
}

export const actors = (riders, restaurants, customers, capacity = 2) =>
    api("POST", "/api/eval/actors", {
        body: { riders, restaurants, customers, near: { lat: 17.72, lng: 83.3 }, rider_capacity: capacity },
    }).then((r) => r.data);

export async function pay(orderId, amount) {
    const raw = JSON.stringify({
        id: "evt_" + crypto.randomUUID(), type: "payment.succeeded", data: { order_id: orderId, amount },
    });
    const t = Math.floor(Date.now() / 1000);
    const v1 = crypto.createHmac("sha256", SECRET).update(`${t}.${raw}`).digest("hex");
    return api("POST", "/api/payments/webhook", { raw, headers: { "X-Signature": `t=${t},v1=${v1}` } });
}

export const placeOrder = (customer, restaurant) =>
    api("POST", "/api/orders", {
        token: customer.token,
        headers: { "Idempotency-Key": crypto.randomUUID() },
        body: { restaurant_id: restaurant.id, items: [{ name: "Biryani", price: 100, quantity: 1 }] },
    }).then((r) => r.data);

export async function makeReady(order, restaurant) {
    await pay(order.id, 100);
    const set = (status) =>
        api("POST", `/api/orders/${order.id}/status`, { token: restaurant.token, body: { status } });
    await set("ACCEPTED");
    await set("READY");
}

export const ping = (rider, lat, lng) =>
    api("POST", `/api/riders/${rider.id}/location`, { token: rider.token, body: { lat, lng } });
export const offers = (rider) =>
    api("GET", `/api/riders/${rider.id}/offers`, { token: rider.token }).then((r) => r.data?.offers ?? []);
export const accept = (rider, offerId) =>
    api("POST", `/api/riders/${rider.id}/offers/${offerId}/accept`, { token: rider.token });