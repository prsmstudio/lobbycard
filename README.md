# Lobbycard

Lobbycard turns movies and TV shows into an **Android TV screensaver** and rotating wallpapers for **Projectivy Launcher**. Choose full-screen artwork or add the title, runtime, ratings and more. Generate wallpapers on your TV or a self-hosted Docker server.

[**Download Lobbycard 2.0.0-beta.1 for Android TV**](https://github.com/prsmstudio/lobbycard/releases/download/v2.0.0-beta.1/lobbycard-2.0.0-beta.1.apk) · [Beta notes and other APKs](https://github.com/prsmstudio/lobbycard/releases/tag/v2.0.0-beta.1) · [Stable 1.7.2](https://github.com/prsmstudio/lobbycard/releases/tag/v1.7.2) · [Screensaver setup](docs/screensaver.md) · [Docker setup](server/README.md)

![Android TV home screen with Lobbycard’s The Godfather wallpaper behind the app row](docs/godfather-lobbycard.jpg)

**Current version: 2.0.0.** If you use 0.9.x or 1.0.0, install 2.0.0 manually over the signed app once. If you use 1.0.1 or later, select the update banner or open **About Lobbycard → Check for updates** on the TV.

## Quick start

You’ll need Android TV 8.0 or later. **Projectivy Launcher Premium** is required for launcher wallpaper rotation. The screensaver works independently.

| Setup | What you need |
| --- | --- |
| **Standalone on the TV** | The signed release APK and a TMDB API key or read token. Rendering happens on the TV; no server required. |
| **TV + Docker server** | The APK, a Docker host on the same LAN or a VPS, a TMDB key in the server `.env`, and a TMDB key on the TV to browse and send titles. Optional: MDBList for ratings. |

Get a key from [TMDB account settings](https://www.themoviedb.org/settings/api). Either the **API Read Access Token** (preferred) or the **API Key (v3 auth)** works. An optional MDBList key is available at [MDBList preferences](https://mdblist.com/preferences/). On the server, MDBList supplies rating badges; server-generated feeds (`TMDB trending`, Trakt, Simkl, Jellyfin) require at least two rating sources per title, while titles sent from the TV in Server mode render with TMDB alone.

## Install

### Android TV app

1. Download the [universal beta APK](https://github.com/prsmstudio/lobbycard/releases/download/v2.0.0-beta.1/lobbycard-2.0.0-beta.1.apk) on your TV or transfer it from another device. Open it and allow the downloader or file manager to install unknown apps if prompted.
2. Open **Lobbycard → Accounts → TMDB** and enter your API key or read token.
3. Choose **Mode** and select **Standalone**, or [connect to your server](#connect-the-tv-to-the-docker-server). Open **Library** to add and enable lists and optional filters. In **Appearance**, open **Backdrop** and choose Color or Dark, then generate your first batch.
4. Open **Screensaver → Preview screensaver**, then **Set up on TV**. If your Google TV only offers Ambient Mode sources, follow the [screensaver guide](docs/screensaver.md). For launcher wallpapers, select **Lobbycard** as the wallpaper provider in Projectivy Launcher Premium.

For Trakt, Simkl or WeTrakr, open **Accounts**, choose the service and scan its QR code. Approve the connection on your phone. The official APK includes the public client IDs for Trakt, Simkl and WeTrakr.

**Optional ADB install:** Enable network debugging on the TV, then run:

```sh
adb connect <tv-ip>:5555
adb install -r lobbycard-2.0.0-beta.1.apk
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
    image: ghcr.io/prsmstudio/lobbycard:1.7.2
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
# Optional: MDBList (ratings), Trakt, Simkl, and Jellyfin.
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

LAN installs have **no authentication** by default: use them only on a trusted LAN and never expose port `5000` to the internet. For remote access from a VPS, follow [Secure remote access](server/README.md#secure-remote-access-vps): HTTPS, admin sign-in and TV pairing are built in, and the server keeps only hashed device tokens.

### Connect the TV to the Docker server

1. Start the server and make sure the TV is on the same network.
2. In Lobbycard, select **Mode** and switch to **Server**.
3. Enter the server address and host port, for example `192.168.1.20:5003` for the TrueNAS example above or `192.168.1.20:5000` for the source-build Compose file. For a remote server, enter its `https://` address and approve the pairing code in the server gallery.
4. Set up TMDB on the TV under **Accounts**, open **Library** to add and enable lists, and select **Generate on server**.

Server mode needs TMDB configured in both places: on the TV to browse lists and send titles, and in the server `.env` to fetch artwork and metadata. The server renders the wallpapers independently, and the TV downloads finished images into its preview and Projectivy rotation. Account credentials and Jellyfin actions stay on the TV.

If the server log ends with `Done — 0 wallpapers`, check the startup `[Sources]` counts and the skipped-title lines: an empty feed usually means the server TMDB key is missing or invalid, while `Not enough ratings` means a server-generated feed needs `MDBLIST_API_KEY` (titles sent by the TV in Server mode do not). In Dockge, confirm the **Environment** editor has values and restart the stack. See [Troubleshooting](server/README.md#troubleshooting) for more.

### Standalone mode (no server)

Choose **Mode** and select **Standalone** on the TV. Open **Accounts**, select **TMDB**, and enter a TMDB API key or read token. MDBList (ratings only), Trakt, Simkl, WeTrakr, Plex, Emby, and Jellyfin can be configured separately. Credentials are encrypted with Android Keystore and never included in the APK. Open **Library** to choose one or more lists and filters, then choose **Generate** to render on the TV.

## Features

- **[Library and filters](android/README.md#library-and-filters)**: Add built-in feeds and saved lists in one place, mix enabled lists in a shuffled rotation, and set global or per-list filters. Changes apply at the next generation; Server mode needs no server update.
- **[On-demand server playback](android/README.md#on-demand-server-playback)**: In **Mode**, set **Storage** to **On demand**, then generate to fetch wallpapers as Projectivy or the screensaver needs them. Recent images stay cached for offline playback.
- **[Follow focused title](android/README.md#follow-focused-title)**: Turn this on in **Rotation** to match the wallpaper to the movie or show highlighted in Projectivy. Set a focus delay and optionally prepare Watch Next or app channels in advance in **Channels**. Server mode requires server 1.6.0 for new focused images.
- **Screensaver**: Open **Screensaver** to play downloaded or on-demand wallpapers in order or shuffle them. Choose crossfades or instant cuts and a duration from 10 seconds to 5 minutes. Changes save automatically.
- **Multiple backdrops**: In **Rotation → Backdrops per title**, choose 1 (default), 2, 3, 5 or 1 random. Batch size limits the total number of wallpapers. Update to server 1.5.0 before choosing extra or random backdrops in Server mode.
- **Customize look**: Open **Appearance** to see the live preview beside the section list. Select a section to adjust it, or choose **Enlarge preview** for a closer look. Changes save automatically and apply the next time you generate. **Reset** restores only the open section.
- **Backdrop**: **Artwork only** fills the screen with the original artwork and preserves your other settings. For independent control, switch off **Show information** to hide text and badges, or **Gradient** to remove shading and fill the screen at full brightness. With Gradient on, **Adjustments** controls artwork size, gradient strength and Color grain. A strength of 0% still keeps the original edge fade. Use server 1.4.0 or later for these controls.
- **Rating boxes**: Preview five glass and outline finishes up close or on the full wallpaper. Adjust corner radius, strength and tint. These settings also style release dates and streaming logos. Use server 1.3.0 for the updated Liquid glass finish.
- **Availability**: Choose a country by name to see local movie releases, TV premieres, theatrical returns and countdowns. Under **Where to watch**, place up to five service logos before or after ratings. Availability data comes from JustWatch via TMDB.
- **Rating fallback**: Set separate movie and TV targets and choose which providers can fill missing scores.
- **Standalone or Server mode**: Render 4K or 1080p wallpapers on the TV, or connect to a Lobbycard server on your LAN or over HTTPS from a VPS.
- **Sources**: TMDB, Trakt, Simkl, WeTrakr, Jellyfin, Emby, and Plex. MDBList adds rating badges only.
- **[Custom lists](android/README.md#custom-lists)**: Add public links or browse personal lists, collections and playlists. Save TMDB Discover filters or scan **Manage on phone** to add lists from your phone.
- **Per-list media choice**: Movies, TV series, or Both.
- **TV-friendly UI**: A persistent settings rail with inline pages, D-pad controls, a live look preview, a shared bottom info box, and QR-based account pairing.
- **Credentials**: The TV encrypts your credentials using Android Keystore and excludes them from backups. The APK contains no user credentials or client secrets.
- **Rotation**: Projectivy controls wallpaper display; Auto-generate can refresh titles on a schedule and reuse cached wallpapers during outages. Channels prepares TV listings in advance.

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
- `LOBBYCARD_AUTH_ENABLED`, `LOBBYCARD_ADMIN_PASSWORD`, and `LOBBYCARD_TRUST_PROXY` for HTTPS remote access with TV pairing (`LOBBYCARD_DOMAIN` for the included Caddy example).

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
