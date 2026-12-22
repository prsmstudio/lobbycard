# Lobbycard server

Lobbycard server **1.0.0** renders and serves 4K `COLOR` and `DARK` wallpapers
for the Android TV app. The TV’s in-app updater only updates the APK.
To upgrade the server, change the image tag, pull the image and redeploy
the stack with your existing mounts and `.env`.

## Install with Docker

Requirements:

- Docker Engine with the Docker Compose plugin.
- A host on the same trusted LAN as the Android TV.
- A TMDB read token or API v3 key. Add an MDBList API key for rating badges;
  server-generated feeds need at least two MDBList rating sources per title.
  Titles sent by the TV in Server mode render with TMDB alone.

### Published image (TrueNAS / Dockge / Portainer)

Images are published to GitHub Container Registry as
`ghcr.io/prsmstudio/lobbycard:1.0.0` (tags are also published for `v*`
releases). Pull the image instead of using `build: .` when the compose file is
not next to this repository's `server/Dockerfile`:

```yaml
services:
  lobbycard:
    image: ghcr.io/prsmstudio/lobbycard:1.0.0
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
#   MDBLIST_API_KEY=...     (optional ratings and lists)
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

To connect the TV, open Lobbycard, choose **Mode → Server**, enter the server
address and port such as `192.168.1.20:5000`, set up TMDB on the TV if needed,
choose a source, and select **Generate on server**. Server mode needs TMDB in
both places: on the TV to browse lists and send titles, and in the server
`.env` for artwork and metadata. The server uses its own TMDB access and
optional MDBList access for ratings. TV account credentials and Jellyfin
actions stay on the TV.

Use a trusted LAN only. The gallery, generation and deletion controls share
the same port and do not require authentication. Do not forward it to the internet.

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

The Android app uses its own accounts and list selection. `POST /api/render`
accepts `{"titles":["movie/42","tv/42"],"family":false,"theme":"COLOR","label":"TMDB Popular"}`
(1–100 IDs) and returns `202` with a job `id`, or `409` if busy. Choose `COLOR`
or `DARK`; omitting the theme keeps both variants for older clients. Rendering
continues independently if the TV disconnects. `GET /api/status` reports the
wallpaper count, total bytes, current job label, state, ready paths, and
`ready/total` progress. `POST /api/cancel?id=<job-id>` asks the running job to
stop after the current title.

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
