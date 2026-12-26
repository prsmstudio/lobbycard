# Lobbycard for Android TV

**Lobbycard 1.0.0** supports Standalone and Server modes on Android TV 8.0
or later. The `api` module and build foundation come from
Sofadrop v1.2.4; see [NOTICE](NOTICE) and [LICENSE](LICENSE). The Lobbycard
application has its own package, plugin UUID and settings screen.

### Fire TV beta

[Download Lobbycard Test 1.0.1-beta.1](https://github.com/prsmstudio/lobbycard/releases/download/v1.0.1-beta.1/lobbycard-test-1.0.1-beta.1.apk)
to try Android 7.1 (API 25) support on a first-generation Fire TV Stick 4K
running Fire OS 6.7.1.1. The stable 1.0.0 APK still requires Android 8.0.
Select **Lobbycard Test** in Projectivy. It has separate settings from
Lobbycard and replaces older official Test builds. Install beta updates
manually from [GitHub prereleases](https://github.com/prsmstudio/lobbycard/releases).

Launch and offline rendering passed on an Android TV 7.1 emulator. Please
report installation, rendering and Projectivy rotation results on physical
Fire TV hardware, including the model and Fire OS version.

## Install on Android TV

### Install the release APK

Download the signed [lobbycard-1.0.0.apk](https://github.com/prsmstudio/lobbycard/releases/download/v1.0.0/lobbycard-1.0.0.apk)
on your TV and open it. If prompted, allow your downloader or file manager
to install unknown apps. For an ADB install, enable network debugging on
the TV and run:

```sh
adb connect <tv-ip>:5555
adb install -r lobbycard-1.0.0.apk
```

### Update on the TV

If you use 0.9.x, manually install 1.0.0 over the signed app to keep your settings.
For subsequent releases, open **About → Check for updates** or select the
update banner. Choose **Download & install**, then **Install update**.
If Android opens **Install unknown apps**, allow Lobbycard, return and select
**Install update** again. Confirm the update in Android’s installer.

Lobbycard verifies the GitHub release APK’s size, SHA-256, package, version and
signing certificate. Lobbycard Test uses a separate package and cannot update
itself from the public APK.

### Build the APK from source

Requirements: JDK 17, Android SDK platform 36, and Build Tools 36.0.0. Clone the
repository and build from `android/`:

```sh
git clone https://github.com/prsmstudio/lobbycard.git
cd lobbycard/android
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/Android/Sdk
./gradlew :app:assembleDebug
adb connect <tv-ip>:5555
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Debug
builds use package `tv.lobbycard.test`, the app label **Lobbycard Test**, and a
separate Projectivy plugin UUID, so they can be installed alongside the release
app. Run the checks optionally with:

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug
```

To build a signed release APK, create an Android keystore and a local
`android/keystore.properties` (never commit it) with:

```properties
lobbycardReleaseStoreFile=keystore/lobbycard-release.jks
lobbycardReleaseStorePassword=your-store-password
lobbycardReleaseKeyAlias=lobbycard
lobbycardReleaseKeyPassword=your-key-password
```

Then run:

```sh
./gradlew :app:assembleRelease
```

The signed APK is written to `app/build/outputs/apk/release/app-release.apk`.
The same properties may be supplied as Gradle properties or environment
variables. Without them, Gradle produces an unsigned release APK.

Open **Lobbycard** on the TV. If using Projectivy Launcher, enable Projectivy
Premium and select Lobbycard under the launcher wallpaper provider settings.

### First run

- **Standalone:** Press **Mode** to choose Standalone, open **Manage accounts →
  TMDB**, and enter a TMDB API key or read token. Add optional accounts, choose
  a source under **Library**, and select **Generate**. No server is required.
- **Server:** Start the [Docker server](../server/README.md), choose
  **Mode → Server**, enter the LAN server address and port such as
  `192.168.1.20:5000`, set up TMDB on the TV, choose a source, and select
  **Generate on server**. TMDB is needed in both places: on the TV to browse
  lists and send titles, and in the server `.env` for artwork and metadata.
  MDBList is optional for titles sent from the TV, but server-generated feeds
  need an `MDBLIST_API_KEY` in `.env`.

The official APK includes public app IDs for Trakt, Simkl and WeTrakr.
Your own TMDB key and account tokens stay private. The separate unmodified Sofadrop
baseline APK is for build comparison only. It was built from the commit in
NOTICE using `:app:assembleGithubDebug` and `:app:testGithubDebugUnitTest`.

## Use

Press OK on **Mode** to switch. A successful preview activates the selected
mode and theme for Projectivy. The saved server address survives mode changes.

**Standalone:** Choose Manage accounts → TMDB and enter a TMDB API key or read token.
MDBList is a separate account with its own API key and supplies optional ratings
plus Watchlist and Watched history lists. Updating TMDB replaces only the TMDB
key and preserves a saved MDBList key; removing TMDB removes all saved accounts.
Credentials are encrypted using Android Keystore and excluded from backups. Removal leaves
cached images available. Open **Appearance and rotation** and use Left/Right to
choose COLOR or DARK, 4K (default) or 1080p, and batch size. Select Done, then
Generate. Back cancels changes in the panel. The TV needs internet access to fetch
lists from the selected service, artwork and ratings. It renders directly at the
chosen resolution. COLOR includes fine grain in the blurred background, with softer
monochrome grain in 1080p; DARK keeps a black background.

**Batch size:** Choose 1–100 titles (default 40). Press OK for presets or
Left/Right for single steps. Generate renders one title at a time, skipping
duplicates and missing artwork. Keep the app open until it finishes. Cancel
stops after the current title and keeps the old set. Storage must accommodate
both sets during generation. A smaller source can yield fewer wallpapers.
Scheduled refreshes reuse eligible files, introduce one new title when
available and fill vacancies. The previous set stays available during outages.

Press OK on the source button. First choose a service, then its nested menu opens:
an Account row sits at the top and the service's lists are directly underneath.
Each list cycles between Movies, TV series and Both with Left/Right; the bar under
the row shows the choice. Press OK to select the list, or Back to cancel. Greyed
lists need that service's account and become available after connecting it in the
Account row or in **Manage accounts**. Account management remains available in
both places without changing the source. Saved means credentials exist on this TV;
the service may still require renewed access.

- **TMDB:** Weekly trending, Popular, Top rated, In cinemas and Upcoming. These
  lists use the TMDB key or read token and work with Movies, TV series or Both.
- **Trakt:** Trending, Popular, In cinemas, Top rated and Upcoming are public
  lists that work with a saved, embedded or broker-provided public client ID.
  Watchlist, Favorites and History need an account and are greyed out until
  one is connected. A paired account uses the authenticated user's private lists
  and renews tokens before expiry when fetching titles. Lobbycard requests up to
  100 entries. Older public username accounts continue working until you reconnect.
- **Simkl:** Trending today, this week and this month are public lists. Plan to
  Watch and History need an account. Sign-in uses Simkl AUTH V2 device flow with
  an 8-character code and the TV app's public Client ID (no client secret). The
  TV stores the refresh token with the rest of the encrypted account data and
  renews the 7-day access token automatically. Accounts connected with the old
  Simkl PIN flow are not upgraded automatically; reconnect Simkl once. Reconnect
  if access is revoked. The TV caches IDs, status and timestamps in app-private
  storage and checks for changes before syncing.
- **MDBList:** Set an MDBList API key as its own account. The key supplies
  ratings and the Watchlist and Watched history lists. Items missing a TMDB ID
  are resolved from their IMDb or TVDB ID.
- **WeTrakr:** Open Manage accounts → WeTrakr. Builds without an embedded ID
  first ask for an app client ID from WeTrakr (Settings → API). Scan the QR code or open the
  activation URL and approve the code. Trending and Popular need the app key;
  Watching, Waiting, Plan to Watch and Watched history also need the signed-in
  account, whose refresh tokens rotate automatically.
- **Letterboxd:** Set a public username to read Recent diary from the public RSS
  feed, the Watchlist, and the member's public lists. Popular this week works
  without a username. Official lists include six curated Letterboxd lists (Top
  500, Top 250 fans, Top 250 animated, Top 250 miniseries, movies everyone
  should watch, and four favorites interviews), and My lists adds custom list
  URLs. Open My lists and scan the QR code to manage lists from a phone on the
  same Wi-Fi network. Entries are matched on TMDB; films count as Movies and any
  television match as Mini Series, the series option shown for Letterboxd.
  Letterboxd offers no official account list API for this use.
- **Jellyfin:** Choose Manage accounts → Jellyfin (or the Account row in the
  Jellyfin menu). Sign in on the TV with the server URL (including scheme and
  port), username and password, or enter the URL and choose Quick connect: type the
  shown code into a signed-in Jellyfin client under Settings → Quick Connect and
  Lobbycard signs in once it is approved. Prefer HTTPS. HTTP exposes credentials in
  transit; use only on a trusted LAN. Lobbycard encrypts the URL, user ID, device ID and
  session token and does not save the password. It scans movies and series visible
  to this user across libraries, using their TMDB IDs for artwork and metadata.
  Items without those IDs are skipped. Removing access deletes local credentials;
  revoke the session in Jellyfin to invalidate it on the server.
- **Plex:** Choose Manage accounts → Plex (or the Account row in the Plex menu),
  scan the QR code or open plex.tv/link, and enter the displayed code. Lobbycard
  lists servers on the Plex account, selects an owned or first available server
  and prefers a local connection. Library and Recently added read movies and
  series with TMDB IDs; items without those IDs are skipped. Removing access
  deletes local credentials; revoke the device in Plex to end its session.

History covers the last 30 days. Watchlists have no watch-date cutoff. Tracking
sources require TMDB IDs and available artwork. Changing source or the
Movies/TV series/Both choice starts a new rotation after a successful render.
Removing access leaves the cached wallpapers available.

### Connect by phone

Open **Manage accounts** and select **Trakt**, **Simkl**, **WeTrakr** or
**Plex**, or select Account at the top of that service’s library menu. Scan
the QR code or open the displayed address on your phone, enter the TV code and
approve. The TV checks for approval automatically. Cancel stops checking.
Request another code if it expires. Reconnecting replaces local access only
after approval. Disconnect removes local access; revoke Lobbycard on the
provider's website to invalidate its session.

For direct pairing, set the public IDs in the build environment as
`LOBBYCARD_TRAKT_CLIENT_ID` and `LOBBYCARD_WETRAKR_CLIENT_ID`. The TV pairs
and renews directly with each provider. The Trakt QR opens the verification
page; enter the code shown on the TV. The Simkl AUTH V2 QR prefills the code.
Without an embedded Trakt ID, builds configured with an activation host use
that host for Trakt pairing and renewal. The wallpaper server is separate.

Developers: see [activation deployment](../server/auth/README.md). The public
Simkl AUTH V2 Client ID is embedded with `lobbycardSimklClientId` in
`gradle.properties` (or `-PlobbycardSimklClientId=...` /
`LOBBYCARD_SIMKL_CLIENT_ID`), so Simkl goes straight to the QR code without
asking the user for setup values. When `lobbycardAuthOrigin` is configured, the
activation service can override it. Without either value, builds offer manual
setup (Trakt client ID and public username; Simkl public Client ID followed by
the device code). Never put provider secrets or user credentials in Gradle
properties or the APK. Simkl V2 Client IDs are public identifiers and have no
client secret for the **TV, devices & command line** app type. Sign in
separately on each TV and do not copy one grant's tokens between the TV and
server.

**Server:** Start the updated [server](../server/README.md) and enter its LAN
host and port. Both modes share the TV's accounts, source picker, media filters
and batch size. Set up TMDB on the TV, choose a list, then **Generate on server**.
This also activates automatic refresh after upgrading from the old server picker.
The TV sends up to 100 typed TMDB IDs, the selected theme, the family filter and
a source label to the server. Only the selected theme is rendered. Existing files
for the other theme are kept. Once the server accepts the job, the TV can close:
a background job keeps syncing progress and downloads newly ready titles into
the preview and Projectivy rotation without waiting for the whole batch. The
button changes to **View server progress** while a job is active. **Cancel
request** stops sending before acceptance; once accepted, use the server gallery
to cancel generation. Back during generation asks before leaving. Press Left
from the preview to return to the generation control.
Account credentials and Jellyfin actions stay on the TV. The server uses its
own TMDB access for artwork and optional MDBList access for ratings.
Titles are visible in the shared gallery and old TV-managed entries are replaced
only after new renderings succeed. Use a trusted LAN.
The TV caches all available matches for preview and rotation.
The server still sends a 4K JPEG. In 1080p mode the TV downsizes it before
caching, so the download size stays the same.
Press Right to focus the preview, Up/Down to browse, then OK for full screen.
Back returns to setup.
In Projectivy Premium choose Lobbycard under the launcher wallpaper settings.
Projectivy receives the cached batch in both modes.
Under **Appearance and rotation**, Refresh titles cycles through 10 minutes
(default), 30 minutes, 1 hour, 6 hours and Manual. Auto-generate cycles through
Every 12 hours, Every 24 hours (default), Every other day, Every 7 days and
Off. Done saves both intervals for both modes. The provider requests fresh
artwork on the first Projectivy call after the Refresh interval. When
Auto-generate is due, the TV fetches a fresh list and renders locally or sends
the new selection to the server. Ordinary server refreshes reuse the saved IDs. Projectivy
sets the display interval for cached images. Cached titles remain available
during outages. In the server gallery, **Regenerate last batch** replays the
last TV selection (IDs, theme and family filter) without needing server feeds.
Refresh the preview to fetch another sample immediately.

Open **About** to check the latest stable GitHub release. The update banner
above the preview opens the same screen. See [Update on the TV](#update-on-the-tv).

For optional Jellyfin actions the server sends `jellyfin://items/<id>`.
Lobbycard converts the ID into an explicit Jellyfin Android TV `ItemId`
intent when the installed app supports it. Launching a title starts a fresh
Jellyfin task. This requires a configured library and matching account on TV.

## Preview testing

The temporary LAN preview shares only sample wallpapers and their status
with the test TV. It depends on the development computer and preview process.
For permanent use, point Lobbycard at your running server on the LAN.

For the isolated preview container on the development computer, use
`adb reverse tcp:15080 tcp:15080` with `127.0.0.1:15080` on the TV.
This address only works while the container and ADB tunnel are available.
To end that test, run `adb reverse --remove tcp:15080` and
`docker stop lobbycard-tv-preview`. Change the address to the real server
for normal use. Use plain HTTP only on a trusted network.
