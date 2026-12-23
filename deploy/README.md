# Production: one server, every client domain

One VPS runs the studio and all the shops. A client points their domain at it with two DNS records; the app picks the
store from the host name and Caddy gets the HTTPS certificate.

```
rose-shop.tn ─┐                      ┌─ /api, /media ─> app (Spring Boot) ─> MongoDB Atlas, Redis
www...        ├─> SERVER_IP: Caddy ──┤
studio host  ─┘                      └─ everything else ─> web (Node)
```

## Install once

1. Rent a VPS with a fixed IPv4 address and Docker. Open ports 80 and 443. The first build needs about 4 GB of memory.
2. Point the studio's own name (for example `studio.example.com`) at the server with an A record.
3. Clone both repositories next to each other as `backend` and `screenshot-perfect` (or set `FRONTEND_DIR`).
4. Put the secrets in `backend/.env` (see `.env.example`): new database and JWT values, never the ones that were in Git.
   Allow the server's IP in Atlas under Network Access.
5. `cp deploy/.env.example deploy/.env` and fill in `SERVER_IP`, `STUDIO_HOST` and `ACME_EMAIL`.
6. From `backend/deploy`: `docker compose up -d --build`

Changing `STUDIO_HOST` needs a new `--build`: it is compiled into the web app.

## For each client

The client buys the domain (OVH or anywhere else) and sets, in its DNS zone:

| Type | Name            | Value       |
| ---- | --------------- | ----------- |
| A    | `@` (empty)     | `SERVER_IP` |
| A    | `www`           | `SERVER_IP` |

Other A, AAAA or CNAME records on those two names must go (OVH adds parking ones). MX records stay.

Then enter the domain when creating the store, or in its admin under Domain. Nothing to do on the server: DNS is checked
every two minutes, then the certificate is ordered and the domain opens. The Domain page says what is missing.

## Good to know

- Keep `SERVER_IP` for good. If it changes, every client has to edit their DNS.
- Do not put a proxy (Cloudflare's orange cloud) in front of a client domain: the check expects the server's own address.
- `caddy_data` holds the certificates. Back it up with `media`, the uploaded images.
- A domain can be connected to one store only, and the first store to enter it keeps it.
- Without `SERVER_IP` (development) DNS and certificates are simulated.
