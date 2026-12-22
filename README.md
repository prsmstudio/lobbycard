# Lobbycard

Lobbycard is a wallpaper system for **Android TV** and **Projectivy Launcher**. It renders cinematic movie and TV wallpapers in `COLOR` and `DARK` themes, either directly on the TV in Standalone mode or through a self-hosted Docker server.

**Current version: 0.9.1.** This is the pre-1.0 release. Lobbycard 1.0.0 is planned after service approvals for Trakt, Simkl, and WeTrakr are confirmed. Public TMDB, MDBList, Letterboxd feeds, and local rendering work today; account sign-in integrations should be treated as test builds until 1.0.0.

## Install

### Option 1: Android TV app

Requires Android TV 8.0 or later. The app can render wallpapers locally in Standalone mode, or connect to the Docker server below.

Download the signed release APK from [GitHub Releases](https://github.com/prsmstudio/lobbycard/releases/latest) (`lobbycard-0.9.1.apk`). Enable developer options and network ADB on the TV, then connect and install:

```sh
adb connect <tv-ip>:5555
adb install -r lobbycard-0.9.1.apk
```

If an older debug build is installed, uninstall it first because debug and release APKs use different signing keys:

```sh
adb uninstall tv.lobbycard
adb install lobbycard-0.9.1.apk
```

Alternatively, build from source. Requirements: JDK 17, Android SDK platform 36, and Build Tools 36.0.0.

```sh
git clone https://github.com/prsmstudio/lobbycard.git
cd lobbycard/android
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/Android/Sdk
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The debug APK installs as **Lobbycard Test** (`tv.lobbycard.test`) with its own
Projectivy plugin UUID, so it can coexist with the release APK. Open the app on
the TV. For Projectivy Launcher wallpaper integration, choose the app under
Projectivy's wallpaper provider settings (Projectivy Premium).

### Option 2: Docker server

Requirements: Docker Engine and the Docker Compose plugin on a host on your LAN.

#### Pull the published image (TrueNAS / Portainer)

Use the GitHub Container Registry image when the compose file is not inside the repository checkout. Do not use `build: .` in TrueNAS's app editor; it looks for a `Dockerfile` in the TrueNAS compose directory. Set the `env_file` path to an absolute path (or use `environment:` variables):

```yaml
services:
  lobbycard:
    image: ghcr.io/prsmstudio/lobbycard:0.9.1
    container_name: lobbycard
    ports:
      - "5003:5000"
    volumes:
      - /mnt/storage/configs/lobbycard/output:/app/output
      - /mnt/storage/configs/lobbycard/data:/app/data
    env_file:
      - /mnt/storage/configs/lobbycard/.env
    restart: unless-stopped
    extra_hosts:
      - "host.docker.internal:host-gateway"
```

Create `/mnt/storage/configs/lobbycard/.env` from [`server/.env.example`](server/.env.example) and set `TMDB_BEARER_TOKEN` (or `TMDB_API_KEY`). Pushes to `main` and `v*` release tags publish `ghcr.io/prsmstudio/lobbycard`; see [`server/README.md`](server/README.md) for tag publishing and GHCR visibility notes.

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
3. Enter the server address and port, for example `192.168.1.20:5000`.
4. Set up TMDB on the TV under **Manage accounts**, choose a source, and select **Generate on server**.

The TV sends the selected TMDB titles, theme, family filter, and source label to the server. The server renders the wallpapers independently, and the TV downloads finished images into its preview and Projectivy rotation. Account credentials and Jellyfin actions stay on the TV.

### Standalone mode (no server)

Choose **Mode → Standalone** on the TV. Open **Manage accounts → TMDB** and enter a TMDB API key or read token. MDBList, Trakt, Simkl, WeTrakr, Letterboxd, Jellyfin, and Plex can be configured separately. Credentials are encrypted with Android Keystore and never included in the APK. Select a source and choose **Generate** to render on the TV.

## Features

- **Standalone or Server mode**: Render 4K or 1080p wallpapers on the TV, or connect to a Lobbycard server on the LAN.
- **Sources**: TMDB, Trakt, Simkl, MDBList ratings and lists, WeTrakr, public Letterboxd lists and diary, Jellyfin, and Plex.
- **Letterboxd lists**: Six curated official lists plus My lists with custom list URLs and a built-in phone manager reached by scanning a QR code on the local network.
- **Per-list media choice**: Movies, TV series, or Both (with Mini Series for Letterboxd).
- **TV-friendly UI**: D-pad controls, rounded menu cards with scrollable options and pinned actions, and QR-based account pairing.
- **Privacy-minded credentials**: Standalone credentials are stored encrypted with Android Keystore and excluded from backups. No API keys are bundled in the APK.
- **Rotation**: Projectivy controls wallpaper display; Lobbycard can refresh its title pool on a schedule and reuse cached wallpapers during outages.

## Repository layout

- [`android/`](android/README.md) — Kotlin Android TV app and Projectivy wallpaper provider plugin.
- [`server/`](server/README.md) — Python/Flask server for rendering and serving 4K wallpapers, Docker-ready.
- [`server/auth/`](server/auth/README.md) — Optional activation broker for Trakt and Simkl phone sign-in.

## Configuration

The server is configured in `server/.env`; start from [`server/.env.example`](server/.env.example). At minimum set either `TMDB_BEARER_TOKEN` or `TMDB_API_KEY`. Optional feeds include:

- `MDBLIST_API_KEY` for ratings and lists.
- `TRAKT_ENABLED`, `TRAKT_CLIENT_ID`, and `TRAKT_USERNAME` for public Trakt lists.
- `SIMKL_ENABLED`, `SIMKL_CLIENT_ID`, and `SIMKL_ACCESS_TOKEN` for Simkl.
- `JELLYFIN_ENABLED`, `JELLYFIN_URL`, `JELLYFIN_API_KEY`, and `JELLYFIN_USER_ID` for a Jellyfin library.

See [`server/README.md`](server/README.md) and [`server/.env.example`](server/.env.example) for every option, API endpoints, and tracking-source details. Never commit `.env` files, API keys, tokens, keystores, or personal server credentials.

## Development

```sh
# Android
cd android
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug

# Server
cd server
python -m venv .venv
. .venv/bin/activate
pip install -r requirements.txt
python -m unittest -v
```

## License and credits

Licensed under the Apache License 2.0; see [`LICENSE`](LICENSE) and [`android/NOTICE`](android/NOTICE).

The Android app builds on rfmarcos' [Sofadrop](https://github.com/rfmarcos/sofadrop) v1.2.4 and spocky's Projectivy wallpaper provider API. Movie, TV and anime data from Simkl. Inter and Playfair Display fonts are distributed under the SIL Open Font License. Third-party service marks and names belong to their respective owners.
