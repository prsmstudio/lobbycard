# Lobbycard server

Copy `.env.example` to `.env` if you don't already have one. Configure a TMDB
read token or v3 key and an MDBList key. From `server/`, run
`docker compose up -d --build`. Open `http://<server-address>:5000/` and
choose Generate. Generation is manual. Docker stores images under `output/`
and metadata under `data/`.

Use a trusted LAN only. The gallery, generation and deletion controls share
the same port and do not require authentication. Do not forward it to the internet.

## Optional tracking sources

Configure these in `.env`, recreate the container and choose Generate.
Enabled feeds are combined, with duplicate titles rendered once.

- Trakt: set `TRAKT_ENABLED=true`, `TRAKT_CLIENT_ID` and a public
  `TRAKT_USERNAME`. Enable `TRAKT_WATCHLIST_ENABLED=true` for the built-in
  Watchlist. Named custom lists remain separate.
- Simkl: set `SIMKL_ENABLED=true`, `SIMKL_CLIENT_ID` and `SIMKL_ACCESS_TOKEN`.
  Enable `SIMKL_PLANNED_ENABLED=true` for Plan to Watch. The server stores
  IDs, statuses and activity timestamps under `data/` for incremental sync.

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

`GET /api/status` reports the wallpaper count and generation state.
`POST /api/generate` starts a batch or reports that one is running.

Run offline tests with `python -m unittest -v` after installing `requirements.txt`.
