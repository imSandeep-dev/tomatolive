import { actors, placeOrder, makeReady, ping, offers, accept, sleep } from "./lib.mjs";

let failed = 0;
const check = (name, ok, info = "") => {
    console.log(`${ok ? "PASS" : "FAIL"}  ${name} ${info}`);
    if (!ok) failed++;
};

// 1. One offer accepted 20 times in parallel: exactly one success
{
    const a = await actors(1, 1, 1);
    const [rider, rest, cust] = [a.riders[0], a.restaurants[0], a.customers[0]];
    await ping(rider, 17.72, 83.3);
    await makeReady(await placeOrder(cust, rest), rest);
    await sleep(5000);
    const offer = (await offers(rider))[0];
    const res = await Promise.all(Array.from({ length: 20 }, () => accept(rider, offer.offer_id)));
    const ok = res.filter((r) => r.status === 200).length;
    check("20 parallel accepts of one offer give exactly 1 success", ok === 1, `(successes=${ok})`);
}

// 2. Rider capacity 2 with 5 ready orders: never more than 2
{
    const a = await actors(1, 1, 5, 2);
    const [rider, rest] = [a.riders[0], a.restaurants[0]];
    await ping(rider, 17.72, 83.3);
    const orders = await Promise.all(a.customers.map((c) => placeOrder(c, rest)));
    await Promise.all(orders.map((o) => makeReady(o, rest)));
    await sleep(6000);
    const list = await offers(rider);
    check("capacity 2 rider holds at most 2 live offers", list.length <= 2, `(offers=${list.length})`);
    const res = await Promise.all(list.map((o) => accept(rider, o.offer_id)));
    const ok = res.filter((r) => r.status === 200).length;
    check("capacity 2 rider can accept at most 2 orders", ok <= 2, `(accepted=${ok})`);
    await ping(rider, 17.72, 83.3);
    await sleep(6000);
    const more = await offers(rider);
    check("no new offers while rider is full", more.length === 0, `(offers=${more.length})`);
}

// 3. Accept after the 30s timeout is rejected
{
    const a = await actors(1, 1, 1);
    const [rider, rest, cust] = [a.riders[0], a.restaurants[0], a.customers[0]];
    await ping(rider, 17.72, 83.3);
    await makeReady(await placeOrder(cust, rest), rest);
    await sleep(5000);
    const offer = (await offers(rider))[0];
    await sleep(31000);
    const r = await accept(rider, offer.offer_id);
    check("accept after the 30s timeout is rejected (409)", r.status === 409, `(status=${r.status})`);
}

console.log(failed === 0 ? "\nALL PASSED" : `\n${failed} FAILED`);
process.exit(failed ? 1 : 0);