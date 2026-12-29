# Bins — QR labels for storage bins

Create a bin, print its QR label, stick it on the bin. Scanning the label opens
that bin's page, where you list contents, attach photos and record location.

## Run locally

```sh
npm install
npm run dev          # auto-restarts on code changes
```

Open http://localhost:3000. The console prints the address the QR codes point
to — by default this Mac's LAN IP (e.g. `http://192.168.4.33:3000`), so a phone
on the same Wi-Fi can scan labels while you develop.

Requires Node 22.13+ (uses the built-in `node:sqlite`, no native build).

## Features

- **Bins** with name, location and notes; each gets a short code (`/b/ewr6gu`)
- **Contents** list with quantities (+/−)
- **Photos** — upload from phone camera or library
- **Search** across bin names, locations, notes and items
- **Printable labels** — select bins on the home page → *Print labels*:
  - **4×6 sticker** (default): one label per page for pre-cut 4×6 label sheets
    (e.g. JETZAP). In the print dialog: paper size 4×6 in, margins None,
    scale 100%, headers/footers off. Feed sheets via the rear/manual tray.
  - **1.5″ / 2″ / 3″**: many labels per letter page; cut on the dashed lines

## Configuration

| Variable       | Default                    | Purpose |
|----------------|----------------------------|---------|
| `BASE_URL`     | `http://<LAN IP>:<PORT>`   | Address encoded in every QR code |
| `PORT`         | `3000`                     | Listen port |
| `HOST`         | `0.0.0.0`                  | Listen address |
| `DATA_DIR`     | `./data`                   | SQLite DB (`bins.db`) + `photos/` |
| `APP_USER` / `APP_PASSWORD` | unset         | Turns on HTTP basic auth when both are set |

### ⚠️ Pick a permanent `BASE_URL` before printing for real

The full URL is baked into each printed label. If the server's address changes
(new IP, LAN box → cloud), old labels break. Labels made with a LAN IP are fine
for testing; for keepers, use a hostname you control and can re-point later:

- Home server: a DNS name on your router/Pi-hole, e.g. `http://bins.home.arpa`
- Cloud: a domain, e.g. `https://bins.example.com`

If you start on a home box and later move to the cloud, point the same
hostname at the new server and every label keeps working. Labels can also be
reprinted any time from the app.

## Deploying (home server or cloud)

```sh
BASE_URL=http://bins.home.arpa:3000 docker compose up -d --build
```

All state lives in `./data` (mounted at `/data`; override with `DATA_PATH`):
back up that folder, or copy it to move servers. The container fixes the
folder's ownership on start and then runs the app as the unprivileged `node` user.

On a Mac without Docker Desktop: `brew install colima docker-compose && colima start`
(Colima only shares folders under your home directory with containers). For internet-facing hosting, set `APP_USER`/`APP_PASSWORD`
and put it behind HTTPS (Caddy, nginx, or your platform's load balancer).
