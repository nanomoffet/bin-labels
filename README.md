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

- **Bins** with name, location, tags and notes; each gets a short code (`/b/ewr6gu`)
- **Contents** list with quantities (+/−); **move** an item to another bin in one step
- **Photos**, and **List items** on a photo: AI suggests what's in it, you tick
  and correct, then add (needs an Anthropic API key, see below)
- **Search** shows each matching item with the bin and location it's in, plus
  bins matching by name, location, notes or tag
- **Filters** by location and tag; locations you've used are offered as you type
- **History** on every bin: who changed what, and when
- **Printable labels** — select bins on the home page → *Print labels*:
  - **4×6 sticker** (default): one label per page for pre-cut 4×6 label sheets
    (e.g. JETZAP). In the print dialog: paper size 4×6 in, margins None,
    scale 100%, headers/footers off. Feed sheets via the rear/manual tray.
  - **1.5″ / 2″ / 3″**: many labels per letter page; cut on the dashed lines
- **Automatic backups**, logins, and a **System** page (⚙︎) showing how all of it is set up

## Android app

A native app (Kotlin, Jetpack Compose) lives in [`android/`](android/). It keeps a
full copy of every bin on the phone, so browsing, search and edits work with no
connection; edits queue up and sync to the server when it's reachable.

- Scan labels with the in-app scanner (Google code scanner, no camera permission).
  After a scan, **Scan next** goes straight to the next label, for checking a whole shelf.
- Add, move and remove items, change quantities, take or pick photos, List items from a photo
- Tags, location suggestions, location and tag filters, item search
- **Print labels from the phone**: long-press bins to select them, then the print
  icon (or *Print label* in a bin's menu). Uses Android printing, including Save as PDF.
- History for each bin; changes are credited to the name set in Settings
- Background sync after each edit and every ~15 minutes
- Label links can open straight in the app: App info → Open by default → add link
  (automatic on an https address, see [App links](#android-app-links-on-https))

Printing, history and List items need a connection to the server; everything
else works offline.

**Build and install** (needs JDK 17+ and the Android SDK):

```sh
cd android
./gradlew assembleRelease            # app/build/outputs/apk/release/app-release.apk
adb install -r app/build/outputs/apk/release/app-release.apk
```

Set the label host the app claims links for with `-Pbins.linkHost=<host>`
(default `192.168.4.33`; also the app's default server, port 3000). The server
address can be changed in the app's Settings.

**How sync works:** each edit is stored locally and as an operation in an
outbox (`POST /api/ops`). Operations carry a unique id (retries are safe), the
time they were made (so history is right after a day offline), and describe
intent (`qty +1`), so edits from several people merge. After the outbox drains
the app replaces its copy with `GET /api/snapshot`. If the server rejects an op
(e.g. the bin was deleted elsewhere) it is dropped and the app says so.

## Configuration

| Variable       | Default                    | Purpose |
|----------------|----------------------------|---------|
| `BASE_URL`     | `http://<LAN IP>:<PORT>`   | Address encoded in every QR code ([choose carefully](#choosing-the-label-address)) |
| `PORT`         | `3000`                     | Listen port |
| `HOST`         | `0.0.0.0`                  | Listen address |
| `DATA_DIR`     | `./data`                   | SQLite DB (`bins.db`) + `photos/` |
| `BACKUP_DIR`   | `$DATA_DIR/backups`        | Where automatic backups go |
| `BACKUP_INTERVAL_HOURS` | `24`              | How often to back up; `0` turns it off |
| `BACKUP_KEEP`  | `14`                       | How many backups to keep |
| `APP_USERS`    | unset                      | Logins: `alice:password1,bob:password2` (no commas in passwords) |
| `APP_USER` / `APP_PASSWORD` | unset         | Single-login alternative |
| `ANTHROPIC_API_KEY` | unset                 | Turns on *List items* from photos |
| `AI_MODEL`     | `claude-opus-5-5`          | Model used for *List items* |
| `ANDROID_CERT_SHA256` | unset               | App signing fingerprint(s), for verified app links |

With Docker Compose, put these in a `.env` file next to `docker-compose.yml`
(git-ignored), so they survive rebuilds.

## Choosing the label address

The full URL in `BASE_URL` is printed into every QR code. If the server's
address changes, labels already stuck on bins stop opening in a phone's camera
(the Android app's own scanner keeps working, since it only reads the bin code).
The System page (⚙︎) warns while labels point at an IP address. Before printing
labels you mean to keep, pick one of these, easiest first:

1. **Reserve the IP address.** In your router's admin page, find this computer
   in the list of connected devices and give it a *DHCP reservation* (also called
   a static lease or fixed IP). The address then never changes, but labels still
   break if the app moves to another machine.
2. **A name on your home network** (recommended for a home server). In your
   router's or Pi-hole's *local DNS* settings, add `bins.home.arpa` pointing at
   the server's IP (`.home.arpa` is reserved for exactly this). Then set
   `BASE_URL=http://bins.home.arpa:3000` and build the Android app with
   `-Pbins.linkHost=bins.home.arpa`. Moving the server later means changing one
   DNS entry. (On Android, *Private DNS* set to a specific provider bypasses your
   router's DNS; leave it on *Automatic*.)
3. **A domain you own**, e.g. `bins.example.com`. It can point at your home
   server now and at a cloud server later, and it lets you use HTTPS (see below).

Labels can be reprinted any time, from the web or the app.

## Backups

The server takes a backup when it starts (if the last one is over a day old)
and every day after, keeping the newest 14. Each backup is a consistent
`bins-YYYY-MM-DD_HHMM.db` copy of the database; photos go into a shared
`photos/` folder next to them, so only new photos are copied each time.
*System → Back up now* takes one on demand.

Backups on the same disk as the data don't survive that disk failing. With
Docker, point `BACKUP_PATH` at another disk, a NAS, or a synced folder, e.g.
`BACKUP_PATH="$HOME/Library/Mobile Documents/com~apple~CloudDocs/Bins backups"`
for iCloud Drive (Colima can only reach folders under your home directory).

**To restore:** stop the app, copy the chosen `bins-….db` to `DATA_DIR/bins.db`
(delete any `bins.db-wal` and `bins.db-shm` beside it), copy the backup's
`photos/` folder over `DATA_DIR/photos`, and start the app.

## Logins and HTTPS

On a home network you trust, no login is fine. Before the app is reachable from
the internet:

1. Set `APP_USERS=alice:a-long-password,bob:another-one`. Each person's name shows
   in bin history. In the Android app, enter the same username and password in Settings.
2. Serve it over HTTPS, or passwords cross the internet in the clear. The
   compose file includes Caddy, which gets a certificate automatically:

   ```sh
   DOMAIN=bins.example.com BASE_URL=https://bins.example.com \
     docker compose --profile https up -d --build
   ```

   The domain must point at the machine, with ports 80 and 443 reachable. On a
   cloud host that's usually already true; at home it means port forwarding on
   your router. To avoid opening ports at home, a tunnel such as Tailscale
   Funnel or Cloudflare Tunnel can provide the HTTPS address instead.

### Android app links on https

On an https `BASE_URL`, label links can open the app with no setup on each
phone. Get the app's signing fingerprint:

```sh
keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android | grep SHA256
```

Set `ANDROID_CERT_SHA256` to that value, build the app with
`-Pbins.linkHost=<your domain>`, and reinstall it. The server publishes
`/.well-known/assetlinks.json` and Android verifies the link when installing.

## List items from photos

Open a photo and choose **List items**: the photo is sent to Claude, which
suggests item names and counts; you review them before anything is added.
Items already in the bin are left out. To turn it on, create an API key in the
[Claude Console](https://platform.claude.com/) and set `ANTHROPIC_API_KEY` on
the server (in `.env` for Docker). Each photo is one request, typically a few
cents. Without a key the button is hidden.

## Deploying (home server or cloud)

```sh
BASE_URL=http://bins.home.arpa:3000 docker compose up -d --build
```

All state lives in `./data` (mounted at `/data`; override with `DATA_PATH`):
copy that folder to move servers. Backups go to `./backups` (override with
`BACKUP_PATH`). The container fixes the folders' ownership on start and then
runs the app as the unprivileged `node` user.

On a Mac without Docker Desktop: `brew install colima docker-compose && colima start`
(Colima only shares folders under your home directory with containers).
