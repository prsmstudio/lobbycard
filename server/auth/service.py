"""Single-worker Lobbycard activation broker. No user database or request logging."""
import os
import secrets
import threading
import time
from collections import defaultdict, deque

import requests
from flask import Flask, request

app = Flask(__name__)
app.config["MAX_CONTENT_LENGTH"] = 4096
lock = threading.Lock()
pending = {}
limits = defaultdict(deque)


@app.after_request
def private(response):
    response.headers["Cache-Control"] = "no-store"
    return response


@app.get("/health")
def health():
    return {"ok": True}


@app.before_request
def throttle():
    if request.path == "/health":
        return
    now = time.monotonic()
    with lock:
        for key in list(pending):
            if pending[key]["expires"] <= now:
                del pending[key]
        for key in list(limits):
            while limits[key] and limits[key][0] <= now - 60:
                limits[key].popleft()
            if not limits[key]:
                del limits[key]
        if len(limits) >= 4096:
            return {"error": "busy"}, 429
        # Only trust the socket peer. Apply per-user limits at the HTTPS edge too.
        bucket = limits[request.remote_addr, request.endpoint]
        ceiling = 240 if request.endpoint == "poll" else 30
        if len(bucket) >= ceiling:
            return {"error": "slow_down"}, 429
        bucket.append(now)


@app.get("/v1/simkl")
def simkl():
    public_id = os.getenv("SIMKL_CLIENT_ID")
    if not public_id:
        return {"error": "unconfigured"}, 503
    return {"client_id": public_id}


@app.get("/v1/trakt")
def trakt_client():
    public_id = os.getenv("TRAKT_CLIENT_ID")
    if not public_id:
        return {"error": "unconfigured"}, 503
    return {"client_id": public_id}


def trakt(path, **payload):
    client = os.getenv("TRAKT_CLIENT_ID")
    secret = os.getenv("TRAKT_CLIENT_SECRET")
    if not client or not secret:
        return 503, {}
    if path != "device/code":
        payload["client_secret"] = secret
    try:
        response = requests.post("https://api.trakt.tv/oauth/" + path,
                                 json=dict(payload, client_id=client),
                                 allow_redirects=False, timeout=(3, 8))
        if response.status_code != 200:
            return response.status_code, {}
        body = response.json()
        if isinstance(body, dict):
            return 200, body
    except (requests.RequestException, ValueError):
        pass
    return 502, {}


def data(key):
    body = request.get_json(silent=True)
    value = body.get(key) if isinstance(body, dict) else None
    return value if isinstance(value, str) and 0 < len(value) <= 2048 else None


@app.post("/v1/trakt/start")
def start():
    if not request.is_json:
        return {"error": "json_required"}, 415
    status, reply = trakt("device/code")
    if status != 200:
        return {"error": "unavailable"}, status if status in (429, 503) else 502
    try:
        duration = min(int(reply["expires_in"]), 1800)
        interval = max(int(reply["interval"]), 2)
        if duration <= interval or not reply["user_code"] or not reply["device_code"]:
            raise ValueError()
    except (KeyError, ValueError, TypeError):
        return {"error": "invalid_reply"}, 502
    ticket = secrets.token_urlsafe(32)
    now = time.monotonic()
    with lock:
        if len(pending) >= 1024:
            return {"error": "busy"}, 429
        pending[ticket] = dict(code=reply["device_code"], expires=now + duration,
                               interval=interval, due=now + interval)
    return dict(ticket=ticket, user_code=reply["user_code"], expires_in=duration,
                interval=interval)


def tokens(reply):
    try:
        age = int(reply["expires_in"])
        if age <= 0 or not reply["access_token"] or not reply["refresh_token"]:
            raise ValueError()
        return dict(client_id=os.environ["TRAKT_CLIENT_ID"], expires_in=age,
                    access_token=reply["access_token"], refresh_token=reply["refresh_token"])
    except (KeyError, ValueError, TypeError):
        return {"error": "invalid_reply"}, 502


@app.post("/v1/trakt/poll")
def poll():
    ticket = data("ticket")
    with lock:
        session = pending.get(ticket)
        if not session:
            return {"error": "expired"}, 410
        if time.monotonic() < session["due"]:
            return {"error": "slow_down"}, 429
        session["due"] = float("inf")
    status, reply = trakt("device/token", code=session["code"])
    with lock:
        if session["expires"] <= time.monotonic():
            pending.pop(ticket, None)
            return {"error": "expired"}, 410
        if status in (400, 429) or status >= 500:
            if status == 429:
                session["interval"] += 5
            session["due"] = time.monotonic() + session["interval"]
            return {"pending": True, "interval": session["interval"]}, 202
        pending.pop(ticket, None)
    if status == 200:
        return tokens(reply)
    if status == 418:
        return {"error": "denied"}, 403
    return {"error": "expired"}, 410


@app.post("/v1/trakt/refresh")
def refresh():
    token = data("refresh_token")
    if not token:
        return {"error": "missing_token"}, 400
    status, reply = trakt("token", refresh_token=token, grant_type="refresh_token",
                          redirect_uri="urn:ietf:wg:oauth:2.0:oob")
    if status == 200:
        return tokens(reply)
    if status in (400, 401, 403):
        return {"error": "reconnect"}, 401
    return {"error": "unavailable"}, 503
