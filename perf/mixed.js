import http from "k6/http";
import { check, sleep } from "k6";
import { PUB, get, headersFor, json, shape, thresholds } from "./common.js";
export const options = { ...shape(), thresholds: { ...thresholds, http_req_duration: ["p(95)<1500"] } };

export function setup() {
  const list = json(http.get(`${PUB}/products?page=1&pageSize=60&sort=featured`));
  return { ids: list.items.filter((p) => p.stock > 5).map((p) => p.id) };
}

export default function (d) {
  const roll = Math.random();
  if (roll < 0.9) {
    get(`${PUB}/config`, "config"); get(`${PUB}/home`, "home");
    const list = json(get(`${PUB}/products?page=1&pageSize=24&sort=featured`, "collection"));
    if (list && list.items.length) get(`${PUB}/products/${list.items[__ITER % list.items.length].slug}`, "product");
  } else {
    const lines = [{ productId: d.ids[(__VU + __ITER) % d.ids.length], quantity: 1, selections: {} }];
    const hdr = { ...headersFor(), "Content-Type": "application/json" };
    const p = http.post(`${PUB}/cart/price`, JSON.stringify({ lines, delivery: "standard" }), { headers: hdr, tags: { name: "price" } });
    check(p, { "price 200": (r) => r.status === 200 });
    if (roll > 0.98) {
      const o = http.post(`${PUB}/orders`, JSON.stringify({ name: "K6", email: `k6.mix.${__VU}.${__ITER}.${Date.now()}@example.com`, phone: "+21612345678", address: "1 Load St", city: "Tunis", postalCode: "1000", country: "Tunisia", payment: "Cash on delivery", delivery: "standard", acceptTerms: true, lines }), { headers: { ...hdr, "Idempotency-Key": `mix-${__VU}-${__ITER}-${Date.now()}` }, tags: { name: "place-order" } });
      check(o, { "order ok or clean refusal": (r) => [200, 201, 422].includes(r.status) });
    }
  }
  sleep(1);
}
