import http from "k6/http";
import { check, sleep } from "k6";
import { BASE, headersFor, shape } from "./common.js";
export const options = { ...shape(), thresholds: { http_req_failed: ["rate<0.01"], http_req_duration: ["p(95)<1000"] } };

export function setup() {
  const r = http.post(`${BASE}/api/v1/auth/login`, JSON.stringify({ email: "admin@demo.store", password: "Demo-Admin-2026" }), { headers: { "Content-Type": "application/json" } });
  const token = r.json().data.accessToken;
  const stores = http.get(`${BASE}/api/v1/stores?pageSize=100`, { headers: { Authorization: `Bearer ${token}` } }).json().data.items;
  return { token, id: stores.find((s) => s.slug === (__ENV.STORE || "ridge-outdoor")).id };
}

// One login per run (the login limit is 5 a minute per client); every virtual user reuses the token, as a browser tab would.
export default function (d) {
  const h = { headers: { ...headersFor(), Authorization: `Bearer ${d.token}` } };
  for (const [name, path] of [["orders", "orders?pageSize=20"], ["products", "products?pageSize=20"], ["overview", "analytics/overview?range=30d"], ["top-products", "analytics/top-products?range=30d"], ["stats", "orders/stats"]]) {
    const res = http.get(`${BASE}/api/v1/stores/${d.id}/${path}`, { ...h, tags: { name } });
    check(res, { [`${name} 200`]: (x) => x.status === 200 });
  }
  sleep(2);
}
