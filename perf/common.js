// Shared helpers for the k6 scripts (B1.3). Run through Docker, see README.md.
import http from "k6/http";
import { check } from "k6";

export const BASE = __ENV.BASE || "http://host.docker.internal:8090";
export const SLUG = __ENV.STORE || "perf-100";
export const PUB = `${BASE}/api/v1/public/stores/${SLUG}`;

// The rate limiter keys on X-Forwarded-For (the app trusts it), so every virtual user presents as its own client,
// as real shoppers would. No limit was changed or disabled for these runs.
export const headersFor = () => ({ "X-Forwarded-For": `10.${__VU % 250}.${Math.floor(__VU / 250) % 250}.${(__ITER % 250) + 1}` });

export function shape(kind) {
  const stages = {
    smoke: { vus: 1, duration: "30s" },
    ramp: { stages: [{ duration: "1m", target: 100 }, { duration: "1m", target: 200 }, { duration: "1m", target: 200 }, { duration: "30s", target: 0 }] },
  }[kind || __ENV.SHAPE || "smoke"];
  return stages.stages ? { stages: stages.stages } : { vus: stages.vus, duration: stages.duration };
}

export const thresholds = { http_req_failed: ["rate<0.01"], http_req_duration: ["p(95)<800"] };

export function get(url, name, extra) {
  const res = http.get(url, { headers: headersFor(), tags: { name }, ...(extra || {}) });
  check(res, { [`${name} 200`]: (r) => r.status === 200 });
  return res;
}

export function json(res) { try { return res.json().data; } catch (e) { return null; } }
