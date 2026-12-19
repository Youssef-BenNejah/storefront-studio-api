## Summary (Current State)

- Spring Boot 3.5 auth API with JWT RS256, MongoDB, Redis.
- Access token via Authorization header.
- Refresh token via HttpOnly cookie and stored hashed in Mongo (now SHA-256).
- Login rate limiting (Bucket4j) and account lockout on failed attempts.
- Audit logging for auth events.
- Security headers configured.

### Strengths

- Access/refresh token separation
- Rate limiting + lockout
- Token blacklisting on logout
- Auditing and structured error responses
- Security headers

## Tests

Run all tests (uses Java 21):

```bash
.\mvnw test
```

Run tests with the test profile:

```bash
.\mvnw test -Dspring.profiles.active=test
```

Controller tests (MockMvc):

- `AuthControllerTest` covers `/register`, `/login`, `/refresh`, `/logout`, `/me`

Service tests:

- `AuthServiceTest` covers register, duplicate email, login success, lockout, refresh rotation

## CI Pipeline (GitHub Actions)

- Build & Test — compiles your code and runs all 10 unit tests. If this fails, Code Coverage and Docker jobs are skipped entirely.
- Code Quality — runs Checkstyle (code style) and SpotBugs (bug detection).
- Security Scan (OWASP) — scans your dependencies for known CVEs.
- Code Coverage (JaCoCo) — measures what % of your code is covered by tests and generates the HTML report artifact.
- Docker Build Validation — builds your Docker image and scans it with Trivy for vulnerabilities.

Artifacts:

- `jacoco-report` (225 KB) — an HTML report you can download and open in a browser to see exactly which lines of code are covered by tests and which aren't, highlighted in green/red.
- `test-results` (10.3 KB) — the XML test results showing pass/fail for each of your 10 tests.

## Phase 5: provisioning, domains, credentials, export

- `POST /api/v1/stores` answers 202 with a `jobId`; the 12-step job runs on a worker and survives restarts (state and events are in MongoDB).
  The demo header `X-Provisioning-Mode: instant` (only when `DEMO_MODE=true` or `APP_ENV=dev`) runs it synchronously; the Phase 0-4 Postman folders send it.
- Follow a job live (SSE needs the bearer token, so use `curl -N`, not a browser `EventSource`):

  ```
  curl -N -H "Authorization: Bearer $TOKEN" -H "Accept: text/event-stream" \
       -H "Last-Event-ID: 0" http://localhost:8090/api/v1/stores/$STORE_ID/provisioning/stream
  ```

  Reconnect with the last `id:` you saw in `Last-Event-ID` to receive only what you missed.
- Tunables: `PROVISIONING_STEP_DELAY_MS`, `PROVISIONING_DNS_ATTEMPTS`, `PROVISIONING_DNS_POLL_MS`, `PROVISIONING_EXPORT_TTL_SECONDS` (Spring `provisioning.*`).
- DNS: real resolver lookups outside demo mode, a simulated verifier in demo/dev. Certificates are always simulated.
- Export ZIPs and the one-time admin password never contain a password hash or a plaintext secret.

## Phase 6: shoppers, engagement, analytics, super-admin, webhooks

- **Shoppers** (`/api/v1/public/stores/{storeKey}/account/*`, U-01..U-13): a separate token family. Shopper JWTs carry `type=shopper-access` and
  `aud=shopper:{storeId}`; the refresh token is the HttpOnly `sf_refresh` cookie. Platform and shopper tokens are rejected by each other's filter.
  Register returns the profile only (201); the session starts at login. Guest orders with the same e-mail are linked to the account.
- **Cart and wishlist** (T-21..T-28, T-40..T-43): anonymous carts/wishlists are identified by `X-Cart-Token` / `X-Wishlist-Token` (TTL), merged on login.
- **Engagement**: newsletter with double opt-in (T-50/T-51), contact with honeypot (T-52), reviews with a moderation queue (T-53/T-54), stock alerts (T-55),
  testimonials (T-56). Admin inboxes under `/api/v1/stores/{storeId}/{reviews,newsletter,contact-messages,inbox/summary}` (OWNER/MANAGER).
  T-57: `POST .../products/{slug}/share` returns a stable 8-character code (one per product; only active products) and `GET .../share/{code}` resolves it (404 for unknown, other-store or hidden products).
- **Analytics** (T-60): `POST .../events` (204). Do-Not-Track / Global-Privacy-Control and bots are dropped; only the referrer host is kept. A nightly
  job (`analytics.rollup-cron`, UTC) rolls events into `analytics_daily` (idempotent); today is computed live. K-07..K-10 read the rollups and are no
  longer simulated (`visitorsSimulated=false`).
- **Super-admin** (`/api/v1/admin/*`, V-01..V-12): role `ADMIN` only. The only way to become ADMIN is `ADMIN_EMAILS` (comma separated): a *verified* account
  with a listed e-mail is promoted at start-up or when its e-mail is verified. Every admin request is audited (`ADMIN_REQUEST`). Impersonation issues a
  15-minute platform token scoped to `/stores/{id}/**` (plus `/auth/me`, `/auth/logout`); team, security, credentials, store delete and the admin API stay closed.
- **Webhooks**: outbound (R-30..R-32) are signed `sha256=hex(HMAC(secret, timestamp + "." + body))` with headers `X-Webhook-Id|Event|Timestamp`, `X-Signature`;
  retries back off 4x (capped at 6 h). Targets must be https, credential-free and public (SSRF guard; redirects off; the connection goes to the checked IP, TLS is verified against the host name). Inbound (W-10..W-12) verify the HMAC of
  the raw body with `WEBHOOKS_INBOUND_SECRETS_<PROVIDER>`; an unconfigured provider is 404.
- **GDPR**: B-07 `GET /account/export` (synchronous, no secrets), O-06 customer erase, U-12 shopper erase (password required), U-13 shopper export.
- **Prod hardening**: Swagger and api-docs are off under `application-prod.yaml`; rate limits per IP + store (+ e-mail) are listed in `RateLimitingFilter`.
- **CORS**: `Access-Control-Allow-Credentials` is sent only for `/api/v1/auth/**` and `/api/v1/public/stores/*/account/**` (the refresh cookies). All other routes are bearer-only.
- **Analytics unique visitors**: each daily rollup keeps short one-way visitor keys (50,000 max) so a range counts a person once.
