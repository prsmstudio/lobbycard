# Lobbycard

Lobbycard is a wallpaper system for **Android TV** and **Projectivy Launcher**. It renders cinematic movie and TV wallpapers in `COLOR` and `DARK` themes, either directly on the TV in Standalone mode or through a self-hosted server.

## Repository layout

- [`android/`](android/README.md) — Kotlin Android TV app and Projectivy wallpaper provider plugin.
- [`server/`](server/README.md) — Python/Flask server for rendering and serving 4K wallpapers, Docker-ready.
- [`server/auth/`](server/auth/README.md) — Optional activation broker for Trakt and Simkl phone sign-in.

## Features

- **Standalone or Server mode**: Render 4K or 1080p wallpapers on the TV, or connect to a Lobbycard server on the LAN.
- **Sources**: TMDB, Trakt, Simkl, MDBList ratings and lists, public Letterboxd lists and diary, Jellyfin, and Plex.
- **Letterboxd lists**: Six curated official lists plus My lists with custom list URLs and a built-in phone manager reached by scanning a QR code on the local network.
- **Per-list media choice**: Movies, TV series, or Both (with Mini Series for Letterboxd).
- **TV-friendly UI**: D-pad controls, rounded menu cards with scrollable options and pinned actions, and QR-based account pairing.
- **Privacy-minded credentials**: Standalone credentials are stored encrypted with Android Keystore and excluded from backups. No API keys are bundled in the APK.
- **Rotation**: Projectivy controls wallpaper display; Lobbycard can refresh its title pool on a schedule and reuse cached wallpapers during outages.

## Android TV app

Requirements: JDK 17, Android SDK platform 36, and Build Tools 36.0.0.

```sh
cd android
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/Android/Sdk
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

Install the debug build on a TV or emulator with:

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

See [`android/README.md`](android/README.md) for setup, sources, modes, and phone pairing details.

## Server

```sh
cd server
cp .env.example .env
# Add your TMDB and MDBList credentials in .env
docker compose up -d --build
```

Open `http://<server-address>:5000/` to generate and manage wallpapers. The gallery and generation API have no authentication, so use the server only on a trusted LAN and never expose it to the internet. See [`server/README.md`](server/README.md) and [`server/auth/README.md`](server/auth/README.md) for details.

## Secrets

Never commit `.env` files, API keys, tokens, keystores, or personal server credentials. Local build outputs, virtual environments, caches, and test artifacts are ignored by `.gitignore`.

## License and credits

Licensed under the Apache License 2.0; see [`LICENSE`](LICENSE) and [`android/NOTICE`](android/NOTICE).

The Android app builds on rfmarcos' [Sofadrop](https://github.com/rfmarcos/sofadrop) v1.2.4 and spocky's Projectivy wallpaper provider API. Inter and Playfair Display fonts are distributed under the SIL Open Font License. Third-party service marks and names belong to their respective owners.
