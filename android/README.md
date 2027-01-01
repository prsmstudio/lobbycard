# Lobbycard for Android TV

**Lobbycard 2.0.0-beta.1** supports Standalone and Server modes on Android TV 8.0 and
Fire OS 6 (Android 7.1) or later. The `api` module and build foundation come from
Sofadrop v1.2.4; see [NOTICE](NOTICE) and [LICENSE](LICENSE). The Lobbycard
application has its own package, plugin UUID and settings screen.

### Fire TV

The release APK supports a first-generation Fire TV Stick 4K running Fire OS
6.7.1.1. Select **Lobbycard** in Projectivy. Lobbycard Test has separate settings
and upgrades older official Test builds. Install beta updates manually from
[GitHub prereleases](https://github.com/prsmstudio/lobbycard/releases).

## Install on Android TV

### Install the beta APK

Download the signed universal [lobbycard-2.0.0-beta.1.apk](https://github.com/prsmstudio/lobbycard/releases/download/v2.0.0-beta.1/lobbycard-2.0.0-beta.1.apk)
on your TV and open it. If prompted, allow your downloader or file manager
to install unknown apps. For an ADB install, enable network debugging on
the TV and run:

```sh
adb connect <tv-ip>:5555
adb install -r lobbycard-2.0.0-beta.1.apk
```

### Update on the TV

Install beta updates manually from GitHub. For stable releases, open **About → Check for updates** or select the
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

For GitHub releases, run `bash distribution-apks.sh release` (or `beta` for
Lobbycard Test). Upload the five APKs from `app/build/distribution/<version>/`.
The universal APK must keep the name `lobbycard-<version>.apk` for TV updates.
The other files have `arm64-v8a`, `armeabi-v7a`, `x86` and `x86_64` suffixes.
They can be identical when the app has no native libraries.

Open **Lobbycard** on the TV. If using Projectivy Launcher, enable Projectivy
Premium and select Lobbycard under the launcher wallpaper provider settings.

### First run

- **Standalone:** Press **Mode** to choose Standalone, open **Accounts →
  TMDB**, and enter a TMDB API key or read token. Add optional accounts, open
  **Library** to add and enable lists, and select **Generate**. No server is required.
- **Server:** Start the [Docker server](../server/README.md), open **Mode**,
  select **Server**, enter the LAN server address and port such as
  `192.168.1.20:5000`, set up TMDB on the TV, open **Library** to add and enable lists,
  and select **Generate on server**. TMDB is needed in both places: on the TV to browse
  lists and send titles, and in the server `.env` for artwork and metadata.
  MDBList is optional for titles sent from the TV, but server-generated feeds
  need an `MDBLIST_API_KEY` in `.env`.

The official APK includes public app IDs for Trakt, Simkl and WeTrakr.
Your own TMDB key and account tokens stay private. The separate unmodified Sofadrop
baseline APK is for build comparison only. It was built from the commit in
NOTICE using `:app:assembleGithubDebug` and `:app:testGithubDebugUnitTest`.

## Use

Settings uses a persistent category rail on the left. Focus a category to see
its controls on the right, press Right or OK to enter them, and press Back to
return focus to the rail while the controls stay visible. Inline pages use a
shared back arrow and restore focus to the row that opened them.

Settings save as you change them. A successful generation activates the selected
mode and theme for Projectivy. The server address survives mode changes.

**Standalone:** Open **Accounts**, select **TMDB**, and enter a TMDB API key or read token.
MDBList is a separate account with its own API key and supplies optional ratings
only. Updating TMDB replaces only the TMDB key and preserves a saved MDBList key;
removing TMDB removes all saved accounts.
Credentials and paired server tokens are encrypted using Android Keystore and excluded from backups. Removal leaves
cached images available. Open **Appearance**, select **Backdrop**, and switch
between Color and Dark. Select **Resolution** in the same section list to choose
4K (default) or 1080p. Open **Rotation** to choose the batch size, then choose
**Generate**.
The TV needs internet access to fetch
lists from the selected service, artwork and ratings. It renders directly at the
chosen resolution. COLOR includes fine grain in the blurred background, with softer
monochrome grain in 1080p; DARK keeps a black background.

Open **Appearance** to see the section list beside the live preview. Select a
section to open its controls alongside the preview. Choose **Enlarge preview**
for a closer look, then choose **Return to editing** or press Back to keep
editing. Changes save as you adjust them and apply the next time you generate
wallpapers. **Reset** in a section header returns only that section to its
defaults.

Open **Customize look → Rating boxes** to
choose Frosted glass, Glass, Clear glass, Liquid glass or Clear + stroke.
Corner radius runs from square (0%) to fully rounded (100%). Strength
adjusts the finish or outline opacity. Tint can be Bright or Dark. These
settings also apply to release dates and the streaming box. Switch Preview
between Close-up and Wallpaper to check the result. **Size & labels**
controls the box size, provider names and text size. Regenerate
to apply. Server mode needs server 1.2.2 or later for custom finishes.

Under **Customize look → Availability**, press OK on **Region** and select
a country, or press Left to search by name or country code. Auto uses the TV
region and falls back to the United States. Dates and countdowns refresh
on the next Projectivy wallpaper request after midnight.

Under **Customize look → Where to watch**, choose up to five service logos
in a single box. **Position** puts the box before or after the ratings.
**Divider** adds a subtle line when both groups are present. **Streaming**
includes subscription, free and ad-supported services. **Rent & buy** adds
purchase and rental services to the same box, without separate labels.
The preview uses sample logos. Generated wallpapers use JustWatch availability
via TMDB for the country selected under **Availability**. Auto keeps scores
alongside services for released titles. Plans and channel variants share one
spot per service. Lobbycard prefers the main listing when it's available.

**Rating fallback** is optional. Turn on **Use backups** and choose separate
movie and TV minimums (initially three). Press OK to enable a backup and
Left/Right to reorder it. If there aren't enough scores, only available ones
appear. Generate wallpapers again to apply your changes.

**Rotation → Backdrops per title:** Choose 1 (the primary image), 2, 3, 5 or
1 random. The random option avoids the previous image when alternatives exist.
Lobbycard interleaves images from different titles when possible. Excluding a
title removes all its images. Extra and random images require server 1.5.0 or
later in Server mode.

**Rotation → Batch size:** Choose 1–100 wallpapers in total (default 40).
Press OK for presets or Left/Right for single steps. Generate skips
duplicates and missing artwork. Keep the app open until it finishes. Cancel
stops after the current title and keeps the old set. Storage must accommodate
both sets during generation. A smaller source can yield fewer wallpapers.
Scheduled refreshes reuse eligible files, introduce one new title when
available and fill vacancies. The previous set stays available during outages.

Open **Library → Add a list**. First choose a service, then its nested menu opens:
an Account row sits at the top and the service's lists are directly underneath.
Each list cycles between Movies, TV series and Both with Left/Right; the row
shows the current choice. Press OK to add the list to Library, or Back to cancel.
Greyed lists need that service's account and become available after connecting it
in the Account row or in **Accounts**. Account management remains
available in both places without changing the source. Saved means credentials
exist on this TV; the service may still require renewed access.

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
- **MDBList:** Set an MDBList API key as its own account. It supplies optional
  rating badges only and does not add library lists.
- **WeTrakr:** Open **Accounts → WeTrakr**. Builds without an embedded ID
  first ask for an app client ID from WeTrakr (Settings → API). Scan the QR code or open the
  activation URL and approve the code. Trending and Popular need the app key;
  Watching, Waiting, Plan to Watch and Watched history also need the signed-in
  account, whose refresh tokens rotate automatically. **My lists** adds personal,
  liked and followed lists.
- **Jellyfin:** Open **Accounts → Jellyfin** (or the Account row in the
  Jellyfin menu). Sign in on the TV with the server URL (including scheme and
  port), username and password, or enter the URL and choose Quick connect: type the
  shown code into a signed-in Jellyfin client under Settings → Quick Connect and
  Lobbycard signs in once it is approved. Prefer HTTPS. HTTP exposes credentials in
  transit; use only on a trusted LAN. Lobbycard encrypts the URL, user ID, device ID and
  session token and does not save the password. It scans movies and series visible
  to this user across libraries, using their TMDB IDs for artwork and metadata.
  Collections and playlists are available under **My lists**. Items without those
  IDs are skipped. Removing access deletes local credentials; revoke the session in
  Jellyfin to invalidate it on the server.
- **Emby:** Open **Accounts → Emby** and sign in with the server URL, username
  and password. Lobbycard saves only the session, never the password. Library and
  collections & playlists use the same Jellyfin-compatible scan with TMDB IDs.
- **Plex:** Open **Accounts → Plex** (or the Account row in the Plex menu), open
  plex.tv/link, and enter the displayed code. Lobbycard lists servers on the Plex
  account, selects an owned or first available server and prefers a local
  connection. Library, Recently added and Collections & playlists read movies
  and series with TMDB IDs; items without those IDs are skipped. Removing access
  deletes local credentials; revoke the device in Plex to end its session.
History covers the last 30 days. Watchlists have no watch-date cutoff. Tracking
sources require TMDB IDs and available artwork. Changing source or the
Movies/TV series/Both choice starts a new rotation after a successful render.
Removing access leaves the cached wallpapers available.

### Library and filters

Open **Library** to manage everything used for generation. Built-in feeds and
saved custom lists are equal entries: press Right or OK to enter the list
controls, then open a list's details and use **Enabled** to turn it on or off.
Choose **Add a list** to add another.
Changes save immediately and
apply at the next generation; they do not replace wallpapers already made.

Enabled lists share one shuffled rotation. Each list has its own **Number of
titles** cap (1–100), duplicates appear once, and lists take turns contributing
titles before the combined pool is shuffled up to the existing batch limit.
The first generation after upgrading from 1.7.2 enables only the list that was
active before; other saved lists stay saved and off.

**Global filters** apply to every list using them. Each list can switch
**Filters** to **Custom filters** to replace the global rule set for that list
only. Available fields are original language, country of origin, release date,
minimum TMDB rating, minimum vote count, genre, certification and minimum
popularity. Include and exclude sets can be combined; empty include means any
value and exclude always wins. Genre matching uses TMDB genres plus topic
keywords so one category works across movies and TV. Rating and votes use TMDB
for every provider. One Library-wide certification country (default United
States) is used for all certification filters; changing it asks for
confirmation and clears certification values in every filter set.

Titles missing metadata required by an active filter are excluded and counted
per list. List details show the last generation result with selected, excluded
and missing-metadata counts. With no list enabled, Library shows an empty state
and Generate is disabled. Filtering runs on the TV before rendering, so it works
the same in Standalone and Server modes with no server upgrade.

### Custom lists

Open **Library** and choose a service. Connect the account first for private
lists. Use **Add public list** to enter a supported URL or ID with the TV
keyboard. You can give the list a short name. Choose Movies, TV series or
Both with Left/Right, then select the list and **Generate** to apply it.

For easier typing, scan **Manage on phone** in the service’s list menu with
a phone on the same trusted network. Keep that menu open. Paste a public link,
browse available account lists, or create and edit a TMDB Discover search.
Choose **Save on TV** and the shortcut appears on the TV. Select it with the
remote and generate to apply. Each new provider’s QR link grants access to
  that menu over local HTTP until you leave it. Anyone with the link can manage
its shortcuts while it’s open. Account credentials stay on the TV.

- **TMDB → Public lists:** Enter a `themoviedb.org/list/…` link or list ID.
- **TMDB → Discover:** Create, edit and save a movie or TV search. Choose
  genre and sort order, then optionally enter original language (`en`),
  country of origin (`GB`), release or first-air dates (`YYYY` or
  `YYYY-MM-DD`), minimum rating and vote count. Movies also support a
  certification and its country. Sorting selects the pool of candidates;
  Lobbycard shuffles the wallpaper rotation.
- **Trakt → My lists:** Add a `trakt.tv/users/…/lists/…` link. Connect
  Trakt for personal and liked lists.
- **Simkl → My lists:** Browse personal, followed and collaborative lists
  or enter a list ID. Simkl requires PRO or VIP for custom lists.
- **Jellyfin → Collections & playlists:** Choose a collection or video
  playlist. Episodes use their parent series when it can be identified.

Each selection saves a shortcut on this TV. Removing a shortcut leaves the
original list and current rotation intact. Manual generation and scheduled
auto-generation read the selected list again. Both Standalone and Server
mode select titles on the TV, using the existing batch size and artwork
filters. No server upgrade is needed for custom lists. The rendering server
receives the selected title IDs and rendering settings. The phone page reads
list names and search settings from the TV.

### Connect by phone

Open **Accounts** and select **Trakt** or **Simkl**, or select Account
at the top of that service’s library menu. Scan
the QR code or open the displayed address on your phone, enter the TV code and
approve. The TV checks for approval automatically. Cancel stops checking.
Request another code if it expires. Reconnecting replaces local access only
after approval. Disconnect removes local access; revoke Lobbycard on the
provider's website to invalidate its session.

For direct pairing, set the Trakt public ID in the build environment as
`LOBBYCARD_TRAKT_CLIENT_ID`. The TV pairs and renews directly with Trakt. The Trakt QR opens the verification
page; enter the code shown on the TV. The Simkl AUTH V2 QR prefills the code.
Without an embedded Trakt ID, builds configured with an activation host use
that host for Trakt pairing and renewal. The wallpaper server is separate.

**Accounts** also supports WeTrakr device pairing, Plex code pairing and Emby sign-in.
Letterboxd scores are available through MDBList without a separate Letterboxd account.
Trakt and WeTrakr can reuse a client ID from the existing account on the TV.
For local builds, set the public IDs with `lobbycardTraktClientId` and
`lobbycardWeTrakrClientId`, or use `LOBBYCARD_TRAKT_CLIENT_ID` and
`LOBBYCARD_WETRAKR_CLIENT_ID` in the build environment.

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
host and port, or its public `https://` address for a remote server. Both modes
share the TV's accounts, source picker, media filters and batch size. Set up
TMDB on the TV, choose a list, then **Generate on server**. Remote servers
require HTTPS. If the server asks for pairing, Lobbycard shows a code and QR
code: sign in to the server gallery on a phone or computer, select **Pair TV**,
enter the code, and the TV saves the encrypted device token and continues.
Removing the server's pairing in the gallery revokes access immediately.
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
only after new renderings succeed. Remote servers require HTTPS and a trusted TLS
certificate; LAN servers keep working over HTTP without authentication.
The TV caches all available matches for preview and rotation.
The server still sends a 4K JPEG. In 1080p mode the TV downsizes it before
caching, so the download size stays the same.
In **Generate**, press Right to enter the controls, then press Up to focus the
preview. Use Up/Down to browse the saved wallpapers and OK for full screen.
Up/Down also browses in full screen. Back returns to Generate on the wallpaper
you last viewed.
In Projectivy Premium choose Lobbycard under the launcher wallpaper settings.
Projectivy receives the cached batch in both modes.
Under **Rotation**, Auto-generate cycles through Every 12 hours, Every 24 hours
(default), Every other day, Every 7 days and Off, and applies to both modes.
When Auto-generate is due, the TV fetches a fresh list and renders locally or
sends the new selection to the server. Ordinary server refreshes reuse the
saved IDs. Projectivy sets the display interval for cached images. Cached
titles remain available during outages. In the server gallery,
**Regenerate last batch** replays the last TV selection (IDs, theme and family
filter) without needing server feeds.
Refresh the preview to fetch another sample immediately.

Open **About** to check the latest stable GitHub release. The update banner
in Generate opens the same screen. See [Update on the TV](#update-on-the-tv).

For optional Jellyfin actions the server sends `jellyfin://items/<id>`.
Lobbycard converts the ID into an explicit Jellyfin Android TV `ItemId`
intent when the installed app supports it. Launching a title starts a fresh
Jellyfin task. This requires a configured library and matching account on TV.

## Follow focused title

Select Lobbycard as your Projectivy wallpaper provider and set up TMDB on
the TV. In Server mode, update the server to 1.6.0 or later for new images.

1. Open **Rotation → Follow focused title** and turn it on. It starts off.
2. Choose **Focus delay**: Instant or 100–500 ms in 100 ms steps. The default
   is 300 ms. A longer delay skips more titles as you scroll.
3. Optionally open the **Channels** category, allow TV listings access, then select
   **Watch Next** or open an app to enable individual channels. Choose 3, 5
   (default), 10 or 15 **Items per channel**. Lobbycard starts preparing images
   in the background as you make changes.

Projectivy supplies the highlighted title on compatible movie and series
cards. Returning to apps resumes normal rotation. Lobbycard can follow cards
outside your selected channels and Library. New images may take a few seconds;
ambiguous matches, missing artwork and filters can prevent a change.

TV listings access is optional. It lets Lobbycard prepare searchable Android
TV rows in advance. Their names, order and availability can differ from
Projectivy’s. Lobbycard looks up titles on TMDB and, in Server mode, sends
matched IDs and rendering settings to your server. It reuses eligible saved
artwork and caches prepared images plus up to 20 other recent wallpapers
separately from your batch and screensaver. Turning off Follow focused title
clears this separate cache.

## Textless backdrops

With **Artwork only** on, Lobbycard uses a title’s textless TMDB backdrops
when available. A title may contribute fewer images than **Backdrops per title**.
If TMDB has no textless option, Lobbycard uses the default backdrop once.
Generate again to update existing wallpapers. Update the server to 1.7.1 for
the same selection in server-generated batches and focused Projectivy artwork.

## On-demand server playback

In **Mode**, leave **Render wallpapers** on **Server**, change **Storage** from
**Download all** to **On demand**, then select **Generate
on server** to apply it. This works with the existing Server mode API.

The TV prepares up to four ready wallpapers first. Projectivy and the
screensaver can request other wallpapers as they need them. Lobbycard
keeps up to eight JPEGs locally and rotates the available cached images
if the server goes offline. The settings preview browses cached images and
refetches the selected image if it has since left the cache.
4K playback keeps the server JPEG unchanged; 1080p uses the usual TV
downsampling. The generation limit remains 100 images.
To keep the entire batch on the TV, switch back to **Download all** and
generate again.

## Screensaver

Generate wallpapers in either mode, then open **Screensaver**. Choose a duration
from 10 seconds to 5 minutes, Crossfade or Cut, and shuffle on or off. Preview
plays saved wallpapers with the selected options. Changes save automatically.
**Set up on TV** opens the setup guide. The system controls idle
activation. See [Google TV setup and restoration](../docs/screensaver.md) if
your TV hides the screensaver picker.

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
