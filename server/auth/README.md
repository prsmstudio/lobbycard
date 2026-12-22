# Lobbycard activation host

This is a separate operator service for TV sign-in. It does not serve
wallpapers. Use a dedicated checkout on the host and run only the auth
Compose file there. Keep the gallery and its `.env` on a separate deployment.

## Provisioning

1. Register Lobbycard with [Trakt](https://trakt.tv/oauth/applications) for
   device authorization. Register `urn:ietf:wg:oauth:2.0:oob` as the redirect
   URI used on refresh. Register a [Simkl application](https://simkl.com/settings/developer/)
   as **AUTH V2 → TV, devices & command line** for device sign-in; this client
   type has no secret or redirect URI. Review both providers' distribution terms
   before release.
2. In the host's `server/.env` set only `TRAKT_CLIENT_ID`,
   `TRAKT_CLIENT_SECRET`, and `SIMKL_CLIENT_ID`. Keep the file private
   (mode 0600). No personal tokens, Simkl secret or TV credentials are needed.
3. From `server/`, run `docker compose -f compose.auth.yml config -q` then
   `docker compose -f compose.auth.yml up -d --build`. Only loopback port
   18080 is published. `GET /health` checks process availability only;
   unconfigured providers return 503.
4. Terminate HTTPS with a trusted certificate at a reverse proxy on this host.
   Forward `/v1/` to `http://127.0.0.1:18080` without rewriting paths.
   Disable request/response body logging, tracing, caching and POST retries.
   Limit request size to 4 KiB and apply per-client rate limits at the proxy.
   Do not expose the container directly or share the wallpaper gallery publicly.
5. From `android/`, supply the **public HTTPS origin only** when building:

   ```sh
   ./gradlew -PlobbycardAuthOrigin=https://auth.example.org :app:assembleDebug
   ```

   Replace the example with the deployed origin. Use the same property for
   release builds. Changing the origin requires reconnecting Trakt; existing
   refresh tokens will never be sent to a different host.

## Data and limits

`GET /v1/simkl` and `GET /v1/trakt` return only the public application/client ID used for public catalog lists without an account. The TV talks directly
to Simkl AUTH V2 for device authorization, token polling, refresh and list access. `POST /v1/trakt/start`
returns an opaque random ticket and user code. The device code stays in
memory until expiry (at most 30 minutes), rejection, successful exchange,
or process restart. Cancellation stops TV polling; abandoned tickets expire.
`POST /v1/trakt/poll` consumes a successful ticket once.
`POST /v1/trakt/refresh` exchanges a TV-supplied refresh token. The service
handles Trakt tokens in memory and returns them to the TV without a user
database. Treat the operator and TLS proxy as trusted parties. Neither
history nor watchlist data is routed here.

Use **one process and one replica**. State and rate limits are in memory.
The process accepts up to 1,024 pending tickets and limits each socket peer
to 30 requests per minute per endpoint (240 for polling). Behind a proxy
these are shared limits. Size and test for expected traffic before launch.
Restarting requires a new code for in-progress sign-ins. A lost refresh
response after token rotation may require reconnecting.

## Verification

From `server/`, run `docker build -t lobbycard-auth:test auth` and:

```sh
docker run --rm --network none \
  -v "$PWD/auth/test_service.py:/app/test_service.py:ro" \
  lobbycard-auth:test python -m unittest -q
```

Before distribution, verify both providers with test accounts on the deployed
origin: scan, approve, cancel, decline, expire, reconnect, list private titles,
verify Trakt renewal, then disconnect and revoke. Never record pairing codes
or tokens in screenshots, logs, support reports or analytics.
