import http from "k6/http";
import { check, sleep } from "k6";
import { PUB, get, headersFor, json, shape } from "./common.js";
export const options = { ...shape(), thresholds: { http_req_failed: ["rate<0.01"], http_req_duration: ["p(95)<1500"] } };

export function setup() {
  const list = json(http.get(`${PUB}/products?page=1&pageSize=60&sort=featured`));
  return { ids: list.items.filter((p) => p.stock > 5 || p.stock === undefined).map((p) => p.id) };
}

export default function (data) {
  const productId = data.ids[(__VU + __ITER) % data.ids.length];
  const lines = [{ productId, quantity: 1, selections: {} }];
  const price = http.post(`${PUB}/cart/price`, JSON.stringify({ lines, delivery: "standard" }), { headers: { ...headersFor(), "Content-Type": "application/json" }, tags: { name: "price" } });
  check(price, { "price 200": (r) => r.status === 200 });
  const body = { name: "K6 Buyer", email: `k6.${__VU}.${__ITER}.${Date.now()}@example.com`, phone: "+21612345678", address: "1 Load Street", city: "Tunis", postalCode: "1000", country: "Tunisia", payment: "Cash on delivery", delivery: "standard", acceptTerms: true, lines };
  const order = http.post(`${PUB}/orders`, JSON.stringify(body), { headers: { ...headersFor(), "Content-Type": "application/json", "Idempotency-Key": `k6-${__VU}-${__ITER}-${Date.now()}` }, tags: { name: "place-order" } });
  // 422 out-of-stock is a correct answer once a product sells out; anything else non-2xx is a failure
  check(order, { "order placed or refused cleanly": (r) => r.status === 200 || r.status === 201 || r.status === 422 });
  sleep(1);
}
