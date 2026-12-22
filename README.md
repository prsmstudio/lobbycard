# Lobbycard

Lobbycard turns movies and TV shows into rotating wallpapers for **Projectivy Launcher on Android TV**. Each wallpaper pairs artwork with details like the title, runtime and ratings when available. Choose `COLOR` or `DARK` and generate wallpapers on your TV or a self-hosted Docker server.

[**Download Lobbycard 1.0.0 for Android TV**](https://github.com/prsmstudio/lobbycard/releases/download/v1.0.0/lobbycard-1.0.0.apk) · [Release notes](https://github.com/prsmstudio/lobbycard/releases/tag/v1.0.0) · [Docker setup](server/README.md)

![Android TV home screen with Lobbycard’s The Godfather wallpaper behind the app row](docs/godfather-lobbycard.jpg)

**Upgrading from 0.9.x?** Install the signed 1.0.0 APK over your existing release to keep your settings. This is the first version with in-app updates. For future releases, select the update banner or open **About → Check for updates** on the TV.

## Quick start

You’ll need Android TV 8.0 or later and **Projectivy Launcher Premium** for wallpaper rotation.

| Setup | What you need |
| --- | --- |
| **Standalone on the TV** | The signed release APK and a TMDB API key or read token. Rendering happens on the TV; no server required. |
| **TV + Docker server** | The APK, a Docker host on the same LAN, a TMDB key in the server `.env`, and a TMDB key on the TV to browse and send titles. Optional: MDBList for ratings. |

Get a key from [TMDB account settings](https://www.themoviedb.org/settings/api). Either the **API Read Access Token** (preferred) or the **API Key (v3 auth)** works. An optional MDBList key is available at [MDBList preferences](https://mdblist.com/preferences/). On the server, MDBList supplies rating badges; server-generated feeds (`TMDB trending`, Trakt, Simkl, Jellyfin) require at least two rating sources per title, while titles sent from the TV in Server mode render with TMDB alone.

## Install

### Android TV app

1. Download [lobbycard-1.0.0.apk](https://github.com/prsmstudio/lobbycard/releases/download/v1.0.0/lobbycard-1.0.0.apk) on your TV or transfer it from another device. Open it and allow the downloader or file manager to install unknown apps if prompted.
2. Open **Lobbycard → Manage accounts → TMDB** and enter your API key or read token.
3. Choose **Mode → Standalone** or [connect to your server](#connect-the-tv-to-the-docker-server). Under **Library**, select a source such as TMDB Trending, choose `COLOR` or `DARK`, and generate your first batch.
4. Select **Lobbycard** as the wallpaper provider in Projectivy Launcher Premium.

For Trakt, Simkl, WeTrakr or Plex, open **Manage accounts**, choose the service and scan its QR code. Approve the connection on your phone. The official APK includes the public client IDs for Trakt, Simkl and WeTrakr.

**Optional ADB install:** Enable network debugging on the TV, then run:

```sh
adb connect <tv-ip>:5555
adb install -r lobbycard-1.0.0.apk
```

### Update on the TV

When a new release is available, select **Download & install**. Lobbycard checks the APK’s size, SHA-256 digest, package name, version and signing certificate. Select **Install update** and confirm in Android’s installer. If prompted, allow installs from Lobbycard, return to the app and select **Install update** again.

See the [Android guide](android/README.md) for source builds and **Lobbycard Test**, which installs separately.

### Optional Docker server

Requirements: Docker Engine and the Docker Compose plugin on a host on your LAN.

#### Pull the published image (TrueNAS / Dockge / Portainer)

Use the GitHub Container Registry image when the compose file is not inside the repository checkout. Do not use `build: .` on TrueNAS or in Dockge; there is no `Dockerfile` next to the stack. Use absolute host paths for the bind mounts:

```yaml
services:
  lobbycard:
    image: ghcr.io/prsmstudio/lobbycard:1.0.0
    container_name: lobbycard
    ports:
      - "5003:5000"
    volumes:
      - /mnt/storage/configs/lobbycard/output:/app/output
      - /mnt/storage/configs/lobbycard/data:/app/data
    env_file:
      - .env
    restart: unless-stopped
    extra_hosts:
      - "host.docker.internal:host-gateway"
```

In **Dockge** on TrueNAS:

1. Create a stack (for example `lobbycard`) and paste the YAML above. Keep `env_file: .env` relative to the stack folder; do not point `env_file` at an absolute host path inside Dockge.
2. Open Dockge's **Environment** editor and paste the variables, at minimum `TMDB_BEARER_TOKEN=...` (or `TMDB_API_KEY=...`). Add `MDBLIST_API_KEY=...` for rating badges and server-generated feeds. Save it; Dockge writes `.env` next to the compose file. The stack has no working credentials if the Environment editor is left empty.
3. Start the stack and open `http://<server-address>:5003/`. The example maps host port `5003` to container port `5000`; change `5003` if needed and use the same port on the TV. Check the API with `curl http://<server-address>:5003/api/themes/list`.

The full list of variables is in [`server/.env.example`](server/.env.example). Never commit or share `.env`. Pushes to `main` and `v*` release tags publish `ghcr.io/prsmstudio/lobbycard`; see [`server/README.md`](server/README.md) for tag publishing and GHCR visibility notes.

#### Build from source

```sh
git clone https://github.com/prsmstudio/lobbycard.git
cd lobbycard/server
cp .env.example .env
# Edit .env and set TMDB_BEARER_TOKEN (or TMDB_API_KEY).
# MDBList, Trakt, Simkl, Jellyfin, and other feeds are optional.
docker compose up -d --build
```

Open `http://<server-address>:5000/` to use the shared gallery, track rendering progress, cancel jobs, or regenerate the last selection. Check that the API is healthy with:

```sh
curl http://<server-address>:5000/api/themes/list
```

Docker stores wallpapers in `server/output/` and metadata in `server/data/`. Useful commands from `server/`:

```sh
docker compose logs -f lobbycard   # follow logs
docker compose restart lobbycard   # restart
docker compose down                # stop
git pull && docker compose up -d --build   # update
```

The gallery, generation endpoint, and deletion controls have **no authentication**. Use the server only on a trusted LAN and never expose it to the internet.

### Connect the TV to the Docker server

1. Start the server and make sure the TV is on the same network.
2. In Lobbycard, select **Mode** and switch to **Server**.
3. Enter the server address and host port, for example `192.168.1.20:5003` for the TrueNAS example above or `192.168.1.20:5000` for the source-build Compose file.
4. Set up TMDB on the TV under **Manage accounts**, choose a source, and select **Generate on server**.

Server mode needs TMDB configured in both places: on the TV to browse lists and send titles, and in the server `.env` to fetch artwork and metadata. The server renders the wallpapers independently, and the TV downloads finished images into its preview and Projectivy rotation. Account credentials and Jellyfin actions stay on the TV.

If the server log ends with `Done — 0 wallpapers`, check the startup `[Sources]` counts and the skipped-title lines: an empty feed usually means the server TMDB key is missing or invalid, while `Not enough ratings` means a server-generated feed needs `MDBLIST_API_KEY` (titles sent by the TV in Server mode do not). In Dockge, confirm the **Environment** editor has values and restart the stack. See [Troubleshooting](server/README.md#troubleshooting) for more.

### Standalone mode (no server)

Choose **Mode → Standalone** on the TV. Open **Manage accounts → TMDB** and enter a TMDB API key or read token. MDBList, Trakt, Simkl, WeTrakr, Letterboxd, Jellyfin, and Plex can be configured separately. Credentials are encrypted with Android Keystore and never included in the APK. Select a source and choose **Generate** to render on the TV.

## Features

- **Standalone or Server mode**: Render 4K or 1080p wallpapers on the TV, or connect to a Lobbycard server on the LAN.
- **Sources**: TMDB, Trakt, Simkl, MDBList ratings and lists, WeTrakr, public Letterboxd lists and diary, Jellyfin, and Plex.
- **Letterboxd lists**: Six curated official lists plus My lists with custom list URLs and a built-in phone manager reached by scanning a QR code on the local network.
- **Per-list media choice**: Movies, TV series, or Both (with Mini Series for Letterboxd).
- **TV-friendly UI**: D-pad controls, rounded menu cards with scrollable options and pinned actions, and QR-based account pairing.
- **Credentials**: The TV encrypts your credentials using Android Keystore and excludes them from backups. The APK contains no user credentials or client secrets.
- **Rotation**: Projectivy controls wallpaper display; Lobbycard can refresh its title pool on a schedule and reuse cached wallpapers during outages.

## Repository layout

- [`android/`](android/README.md) — Kotlin Android TV app and Projectivy wallpaper provider plugin.
- [`server/`](server/README.md) — Python/Flask server for rendering and serving 4K wallpapers, Docker-ready.
- [`server/auth/`](server/auth/README.md) — Optional activation broker for custom builds. The official APK pairs directly with providers.

## Configuration

The server is configured in `server/.env`; start from [`server/.env.example`](server/.env.example). At minimum set either `TMDB_BEARER_TOKEN` or `TMDB_API_KEY`. Optional feeds include:

- `MDBLIST_API_KEY` for ratings; server-generated feeds need at least two MDBList rating sources per title.
- `TRAKT_ENABLED`, `TRAKT_CLIENT_ID`, and `TRAKT_USERNAME` for public Trakt lists.
- `SIMKL_ENABLED`, `SIMKL_CLIENT_ID`, and `SIMKL_ACCESS_TOKEN` for Simkl (AUTH V2 token).
- `JELLYFIN_ENABLED`, `JELLYFIN_URL`, `JELLYFIN_API_KEY`, and `JELLYFIN_USER_ID` for a Jellyfin library.

See [`server/README.md`](server/README.md) and [`server/.env.example`](server/.env.example) for every option, API endpoints, and tracking-source details. Never commit `.env` files, API keys, tokens, keystores, or personal server credentials.

## Development

```sh
# Android
cd android
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug

# Server
cd ../server
python -m venv .venv
. .venv/bin/activate
pip install -r requirements.txt
python -m unittest -v
```

## License and credits

Licensed under the Apache License 2.0; see [`LICENSE`](LICENSE) and [`android/NOTICE`](android/NOTICE).

The Android app builds on rfmarcos' [Sofadrop](https://github.com/rfmarcos/sofadrop) v1.2.4 and spocky's Projectivy wallpaper provider API. Movie, TV and anime data from Simkl. Inter and Playfair Display fonts are distributed under the SIL Open Font License. Third-party service marks and names belong to their respective owners.
