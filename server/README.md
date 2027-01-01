# Lobbycard server

Lobbycard server **1.7.2** renders and serves 4K `COLOR` and `DARK` wallpapers
for the Android TV app. The TV’s in-app updater only updates the APK.
To upgrade the server, change the image tag, pull the image and redeploy
the stack with your existing mounts and `.env`.

## Install with Docker

Requirements:

- Docker Engine with the Docker Compose plugin.
- A host on the same trusted LAN as the Android TV, or a VPS with a DNS name for secure remote access.
- A TMDB read token or API v3 key. Add an MDBList API key for rating badges;
  server-generated feeds normally require two scores unless availability is shown.
  Titles sent by the TV in Server mode render with TMDB alone.

### Published image (TrueNAS / Dockge / Portainer)

Images are published to GitHub Container Registry as
`ghcr.io/prsmstudio/lobbycard:1.7.2` (tags are also published for `v*`
releases). Pull the image instead of using `build: .` when the compose file is
not next to this repository's `server/Dockerfile`:

```yaml
services:
  lobbycard:
    image: ghcr.io/prsmstudio/lobbycard:1.7.2
    container_name: lobbycard
    ports:
      - "5000:5000"
    volumes:
      - /srv/lobbycard/output:/app/output
      - /srv/lobbycard/data:/app/data
    env_file:
      - .env
    restart: unless-stopped
    extra_hosts:
      - "host.docker.internal:host-gateway"
```

Keep `env_file: .env` relative to the compose file. If the stack lives in
`/srv/lobbycard/compose.yaml`, its environment file is
`/srv/lobbycard/.env`. On TrueNAS, use absolute paths for the bind mounts,
but do not point `env_file` at an absolute host path inside Dockge.

**TrueNAS / Dockge:** create a stack, paste the compose file, then open the
**Environment** editor and paste values from `.env.example` — at minimum
`TMDB_BEARER_TOKEN=...` (or `TMDB_API_KEY=...`), plus `MDBLIST_API_KEY=...`
for rating badges and server-generated feeds. Save the environment and start
the stack. Dockge writes `.env` next to the compose file; leaving the
Environment editor empty leaves the container without credentials. Open
`http://<server-address>:5000/` (or the host port you mapped) and check the
API with `curl http://<server-address>:5000/api/themes/list`.

In the example above, host port `5000` maps to container port `5000`. Change
the host port if it is already in use (for example `"5003:5000"`), then use
that same port in the gallery URL and on the TV.

If the GitHub package is still private, set its visibility to public in the
repository's package settings or authenticate the Docker host to `ghcr.io`.
Pushing to `main`, pushing a `v*` tag, or manually running the **Publish
Docker image** workflow in GitHub Actions builds `server/Dockerfile` and
pushes the image. Main-branch builds tag the version from
`android/gradle/libs.versions.toml` and `latest`; release tags publish their
semver tags.

### Build from source

From the repository root:

```sh
cd server
cp .env.example .env
# Edit .env:
#   TMDB_BEARER_TOKEN=...   (preferred, or set TMDB_API_KEY=...)
#   MDBLIST_API_KEY=...     (optional ratings)
docker compose up -d --build
```

Open `http://<server-address>:5000/` to view the shared gallery, track
rendering progress, cancel a running job, or regenerate the last selection
sent by the TV. Confirm the server is running with:

```sh
curl http://<server-address>:5000/api/themes/list
```

The container includes a health check and stores images under `output/` and
metadata under `data/` (mounted from `server/output` and `server/data`).
Useful commands, run from `server/`:

```sh
docker compose logs -f lobbycard   # follow logs
docker compose restart lobbycard   # restart
docker compose down                # stop and remove the container
git pull && docker compose up -d --build   # update after pulling new code
```

To connect the TV, open Lobbycard, open **Mode**, select **Server**, enter the server
address and port such as `192.168.1.20:5000` (or its `https://` address for a
remote server), set up TMDB on the TV if needed, open **Library** to add and enable
lists, and select **Generate on server**. If the server has authentication enabled, the TV shows
a pairing code; approve it from the server gallery as described below. Server mode needs TMDB in
both places: on the TV to browse lists and send titles, and in the server
`.env` for artwork and metadata. The server uses its own TMDB access and
optional MDBList access for ratings. TV account credentials and Jellyfin
actions stay on the TV.

The server accepts the TV's selected region, local date, service logo
layout and rating backups. Streaming, rental and purchase offers come from
JustWatch via TMDB and require no additional key. The server groups plans
and channels for the same service before applying the logo limit.

Version 1.2.2 added `supportsBoxStyle` to `/api/status`. Update to 1.3.0
for the improved Liquid glass finish and consistent tint across each row.
The default frosted look remains compatible with the 1.2.1 image.

The TV resolves [custom lists](../android/README.md#custom-lists) to title IDs
before sending a render request. No server upgrade is required for this feature.

Android TV 1.7.0 and later can [fetch wallpapers on demand](../android/README.md#on-demand-server-playback)
through the existing batch and image endpoints. The server still renders
and stores the batch; the TV downloads images as it needs them.

Version 1.6.0 added `supportsFocusedTitle` to `/api/status`. To prepare
wallpapers for Projectivy channels or follow the highlighted movie or series,
see [Follow focused title](../android/README.md#follow-focused-title).

Version 1.5.0 added `supportsMultipleBackdrops` to `/api/status`. The TV can
request up to five distinct TMDB backdrops per title or one random image.
Each image counts toward the batch limit. Older servers support the default
**Rotation → Backdrops per title → 1**.

Version 1.4.0 added `supportsArtworkControls` to `/api/status`.
The optional Look fields `artworkOnly` (default `false`), `showInformation`
and `gradientEnabled` (both default `true`) control artwork presentation.
Artwork only overrides the other two switches without changing their saved
values. Disabling the gradient uses a full-brightness center crop for both
themes. The numeric `gradient` setting retains its previous meaning.

By default the gallery, generation and deletion controls share the same port
and do not require authentication. Use that mode only on a trusted LAN and do
not forward port `5000` to the internet. For internet access, enable the
built-in authentication and HTTPS proxy described under
[Secure remote access](#secure-remote-access-vps).

## Secure remote access (VPS)

Lobbycard can be exposed through a domain name with HTTPS, admin sign-in
and revocable TV pairing. Leave `LOBBYCARD_AUTH_ENABLED=false` to keep the
existing unauthenticated LAN behavior.

### What the server enforces

- When `LOBBYCARD_AUTH_ENABLED=true`, every request except `/health` requires
  HTTPS (`426` over plain HTTP). `/login` and the TV pairing request/poll
  endpoints need no session; everything else requires either an admin session
  or a paired TV token. The admin gallery requires the password in
  `LOBBYCARD_ADMIN_PASSWORD`; an empty password disables sign-in and pairing
  approval.
- TVs pair with a one-time 8-character code shown on the TV and approved while
  signed in to the gallery. A paired TV receives a random Bearer token limited
  to wallpaper status, images, render, cancel, exclude and job status. It cannot
  open the gallery or call admin actions.
- Device tokens are stored only as SHA-256 hashes in
  `data/auth_sessions.json` (mode `0600`). Revoking a device in the gallery
  deletes its hash immediately. Admin sessions live in memory for 12 hours and
  are cleared on restart, so a server restart signs administrators out.
- Login, pairing and admin revoke requests are rate limited per client address.
  Gallery mutations require a per-session CSRF token in addition to the
  `HttpOnly`, `Secure`, `SameSite=Strict` admin cookie. Responses disable
  caching and framing; HTTPS responses send HSTS.

### Deploy with the included HTTPS proxy

[`compose.vps.yml`](compose.vps.yml) runs the Lobbycard container on an internal
network only and puts [Caddy](Caddyfile) in front of it. Caddy obtains and renews
a trusted Let's Encrypt certificate automatically.

1. Point the domain's DNS `A`/`AAAA` record at the VPS and allow inbound TCP
   `80`/`443` (plus UDP `443` for HTTP/3).
2. Edit `server/.env` and set at least:

   ```dotenv
   TMDB_BEARER_TOKEN=your-tmdb-token
   MDBLIST_API_KEY=
   LOBBYCARD_AUTH_ENABLED=true
   LOBBYCARD_ADMIN_PASSWORD=use-a-long-unique-password
   LOBBYCARD_DOMAIN=lobby.example.com
   ```

   Keep `.env` private (mode `0600`) and never commit it. The VPS Compose file
   sets `LOBBYCARD_TRUST_PROXY=true` and does not publish port `5000`.
3. From `server/`, start the stack. To use the published image:

   ```sh
   docker compose -f compose.vps.yml pull lobbycard caddy
   docker compose -f compose.vps.yml up -d --no-build
   ```

   Or build locally from this checkout with
   `docker compose -f compose.vps.yml up -d --build`.
4. Open `https://lobby.example.com/` in a browser, sign in with the admin
   password, and confirm the certificate is valid. The gallery gains **Pair TV**,
   **Devices** and **Sign out** controls.

### Pair the TV

1. In Lobbycard on the TV, keep **Mode** on **Server**, enter the full HTTPS origin
   such as `https://lobby.example.com` (no trailing path), set up TMDB on the TV,
   open **Library** to add and enable lists, and select **Generate on server**. Lobbycard requires HTTPS
   for public addresses; LAN addresses such as `192.168.1.20:5000` still work
   over HTTP.
2. When the server asks for pairing, the TV displays an 8-character code and a
   QR code for the server address.
3. On a phone or computer, open the server gallery, sign in, select **Pair TV**
   and enter the code. The TV saves the token in Android Keystore, encrypted and
   excluded from backups, then continues the request automatically.
4. Use **Devices** in the gallery to see paired TVs and **Revoke** to remove one.
   The TV receives `401`, clears its saved token, keeps cached wallpapers and
   asks to pair again on the next server request.

If the server is on the LAN but authentication is enabled, use its trusted
`https://` address (for example a local reverse proxy with a certificate the TV
trusts); plain HTTP is rejected when authentication is enabled.

### Custom reverse proxy

If you use nginx, Traefik, Dockge or another proxy instead of
[`compose.vps.yml`](compose.vps.yml):

- Terminate TLS 1.2/1.3 with a certificate the TV trusts and forward to the
  Lobbycard container over the private Docker network.
- Set `LOBBYCARD_AUTH_ENABLED=true` and `LOBBYCARD_TRUST_PROXY=true`, pass the
  original `Host`, `X-Forwarded-Proto: https`, and `X-Forwarded-For`, and do
  **not** publish the Lobbycard port directly. Only enable
  `LOBBYCARD_TRUST_PROXY` when every direct path to the container is blocked;
  otherwise a client could spoof the forwarded HTTPS header.
- Disable proxy logs for `/api/pair/`, `/login` and the `Authorization` header;
  never log pairing codes or device tokens.
- Keep the wallpapers under `server/output/` and auth/session metadata under
  `server/data/`. Back up `data/` if you want paired TVs to survive a host
  rebuild; admin sessions still reset when the server restarts.

Use the standalone [activation service](auth/README.md) only for Trakt/Simkl
provider sign-in; it is separate from the wallpaper server and its auth options.

## Troubleshooting

- **Gallery loads but rendering ends with `0 wallpapers`:** open the logs from
  the start of the run. If the `[Sources]` counts are 0, the server TMDB key is
  missing or invalid. In Dockge, check the **Environment** editor values, save,
  and restart the stack.
- **Titles are found but skipped as `Not enough ratings`:** server-generated
  feeds require at least two rating sources per title from MDBList. Set
  `MDBLIST_API_KEY`, or generate from the TV in Server mode, which sends
  explicit titles and renders with TMDB alone.
- **TV cannot reach the server:** use the host's LAN IP and the published host
  port, not `localhost` or the container port; confirm the TV and server are on
  the same network and that the host firewall allows the port.
- **Wrong `.env` loaded in Dockge:** keep `env_file: .env` relative to the
  compose file and populate it through Dockge's **Environment** editor. Do not
  use an absolute `/mnt/.../.env` path in `env_file`.

## Optional tracking sources

Configure these in `.env` and recreate the container. Enabled feeds are
combined, with duplicate titles rendered once, when started with
`POST /api/generate`.

- Trakt: set `TRAKT_ENABLED=true`, `TRAKT_CLIENT_ID` and a public
  `TRAKT_USERNAME`. Enable `TRAKT_WATCHLIST_ENABLED=true` for the built-in
  Watchlist. Named custom lists remain separate.
- Simkl: set `SIMKL_ENABLED=true`, `SIMKL_CLIENT_ID` and `SIMKL_ACCESS_TOKEN`
  (AUTH V2 token), or place a V2 token JSON file at `data/simkl_token.json`.
  A **TV, devices & command line** app has no client secret; leave
  `SIMKL_CLIENT_SECRET` empty. Enable `SIMKL_PLANNED_ENABLED=true` for Plan to
  Watch. The server stores IDs, statuses and activity timestamps under `data/`
  for incremental sync. Give the server its own Simkl authorization instead of
  sharing the TV's refresh token.

History defaults to on for enabled providers. For watchlists alone set
`TRAKT_HISTORY_ENABLED=false` and `SIMKL_HISTORY_ENABLED=false`, and disable
TMDB trending and any other feeds. Watchlists ignore history date windows.
Default limits are 100 per Trakt media type and 100 total for Simkl planned.

## Wallpaper client

1. `GET /api/themes/list` returns `["COLOR", "DARK"]`.
2. `GET /api/wallpaper/status?theme=DARK&layout=movies` selects one random
   matching wallpaper. Optional filters: `theme`, `layout`, `genre`, `age`
   (exact certification), `year`. Omitting `theme` prefers COLOR with DARK
   fallback. Discover filters via `/api/layouts/list`, `/api/genres/list`,
   `/api/ages/list` and `/api/year/list`.
3. Fetch the returned `imageUrl` as a JPEG. The JSON also includes `title`,
   `year`, `genre` and `actionUrl`. Use a nonempty `jellyfin://items/<id>`
   action only when a compatible app is installed.

Invalid themes return 400. A filter with no matches returns 404. An empty
catalog returns 503. Keep the previous image cached on the TV in these cases.

With authentication enabled, every device request includes
`Authorization: Bearer <token>`; missing, revoked or admin-only routes return
`401`/`403`. TVs obtain a token from `POST /api/pair/request` (device name and
SHA-256 challenge of a local verifier), then poll `POST /api/pair/token` with
the pairing id and verifier; an administrator approves the code with
`POST /api/pair/approve`. Pairing requests expire after five minutes and can be
used once. `GET /api/auth/devices` and `POST /api/auth/revoke` require the admin
session.

`POST /api/render/focus` accepts one TMDB ID in `titles`, for example
`{"titles":["movie/42"],"theme":"COLOR"}`. It supports the same device
authorization, Look, family filter and local date as a TV render. It returns
a single JPEG directly to the TV without replacing the gallery, current batch
or last generation job. A busy renderer returns 409; an unavailable or
filtered image returns 404.

The Android app uses its own accounts and list selection. `POST /api/render`
accepts `{"titles":["movie/42","tv/42"],"family":false,"theme":"COLOR","label":"TMDB Popular"}`
(1–100 selections) and returns `202` with a job `id`, or `409` if busy. Choose `COLOR`
or `DARK`; omitting the theme keeps both variants for older clients. Rendering
continues independently if the TV disconnects. `GET /api/status` reports the
wallpaper count, total bytes, current job label, state, ready paths, and
`ready/total` progress. `POST /api/cancel?id=<job-id>` asks the running job to
stop after the current title.

For a specific backdrop, append the TMDB image filename to the title ID, e.g.
`movie/42/first.jpg`. The server verifies that the artwork belongs to that title.
Use either the bare ID or up to five named images for each title in a job.
The full selection path identifies each image in progress and status results.

As titles finish, the TV can send the same selection body to
`POST /api/wallpaper/status?theme=COLOR&batch=1` to receive matching `cards`;
send only the titles already reported ready for an incremental update. Omit
`batch=1` to sample one match. TV jobs bypass configured server feeds and use
server TMDB access and optional MDBList ratings. Old TV-managed wallpapers are
retired only after their replacements are published, so the catalog stays
bounded to the latest TV selection size. A failed render keeps the existing
collection. Other manually managed files are not rolled back automatically.

`POST /api/generate` without a `source` replays the last TV selection (IDs,
theme, family filter and source label). `GET /api/sources` returns `all` plus
enabled feeds; `POST /api/generate` with `{"source":"tmdb_trending"}` (or
another returned source ID) starts a feed job instead. An explicit `source`
of `all` keeps the all-enabled feed behavior.

Run offline tests with `python -m unittest -v` after installing `requirements.txt`.
