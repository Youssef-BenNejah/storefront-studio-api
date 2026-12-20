# k6 load scripts

Run through Docker (nothing to install): from `backend/perf`

    docker run --rm -i -v "%cd%:/perf" -w /perf -e SHAPE=smoke -e STORE=perf-100 grafana/k6 run browse.js

`SHAPE` is `smoke` (1 user, 30 s) or `ramp` (0 to 200 users, 3.5 min). `STORE` is a store slug (`perf-100`, `perf-5k`, `perf-50k`, created by `seed-catalogs.js`).
`BASE` defaults to `http://host.docker.internal:8090`. Raw results go in `frontend/docs/perf/`; add `--summary-export=out.json`.
No rate limit is changed: every virtual user sends its own `X-Forwarded-For`, which the app trusts.
