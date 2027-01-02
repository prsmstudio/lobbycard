"""Optional authentication for internet-facing Lobbycard servers.

Disabled by default for trusted LAN installs. Enable with LOBBYCARD_AUTH_ENABLED.
The admin signs in to the gallery with LOBBYCARD_ADMIN_PASSWORD. TVs pair with a
short code approved from the gallery; only token hashes are stored on disk.
"""
import hashlib
import hmac
import json
import os
import secrets
import threading
import time
from collections import defaultdict, deque

from dotenv import load_dotenv
from flask import Blueprint, jsonify, make_response, redirect, render_template_string, request

load_dotenv()

enabled = os.getenv("LOBBYCARD_AUTH_ENABLED", "").lower() in ("1", "true", "yes", "on")
password = os.getenv("LOBBYCARD_ADMIN_PASSWORD", "")
trust_proxy = os.getenv("LOBBYCARD_TRUST_PROXY", "").lower() in ("1", "true", "yes", "on")
DATA_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "data")
SESSIONS_FILE = os.path.join(DATA_DIR, "auth_sessions.json")

app = Blueprint("access", __name__)
_lock = threading.Lock()
_pending = {}
_admin = {}
_limits = defaultdict(deque)
_sessions = None
SESSION_AGE = 12 * 3600
PAIR_AGE = 300
CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
SAFE_METHODS = {"GET", "HEAD", "OPTIONS"}
DEVICE_ROUTES = {
    "/api/wallpaper/status": {"GET", "POST"},
    "/api/themes/list": {"GET"},
    "/api/layouts/list": {"GET"},
    "/api/genres/list": {"GET"},
    "/api/ages/list": {"GET"},
    "/api/year/list": {"GET"},
    "/api/render": {"POST"},
    "/api/render/focus": {"POST"},
    "/api/cancel": {"POST"},
    "/api/status": {"GET"},
    "/api/exclude": {"POST"},
    "/api/excluded/restore": {"POST"},
}

if enabled and not password:
    print("[Auth] LOBBYCARD_AUTH_ENABLED is on but LOBBYCARD_ADMIN_PASSWORD is empty; "
          "admin sign-in is disabled.", flush=True)

LOGIN_PAGE = """<!DOCTYPE html><html lang="en"><head><meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1"><title>Lobbycard</title>
<style>body{background:#0a0a0a;color:#eee;font-family:-apple-system,sans-serif;display:grid;
place-items:center;min-height:100vh;margin:0}form{background:#111;border:1px solid #222;
border-radius:12px;padding:28px;width:min(360px,90vw)}h1{font-size:20px;margin:0 0 18px}
input{width:100%;box-sizing:border-box;padding:10px;margin:8px 0;background:#1a1a1a;color:#eee;
border:1px solid #333;border-radius:8px}button{width:100%;padding:10px;border:0;border-radius:8px;
background:#e8e6e1;color:#17171a;font-weight:600;cursor:pointer}.error{color:#fca5a5;
font-size:13px;margin-top:8px}small{color:#777;display:block;margin-top:12px}</style></head>
<body><form method="post"><h1>Lobbycard server</h1>{% if error %}<div class="error">{{ error }}</div>{% endif %}
<input type="password" name="password" placeholder="Admin password" autocomplete="current-password" autofocus required>
<button type="submit">Sign in</button><small>Remote servers require HTTPS.</small></form></body></html>"""


def _load():
    global _sessions
    if _sessions is None:
        try:
            with open(SESSIONS_FILE, encoding="utf-8") as f:
                rows = json.load(f)
            _sessions = {row["id"]: row for row in rows
                         if isinstance(row, dict) and isinstance(row.get("id"), str)
                         and isinstance(row.get("hash"), str)}
        except (OSError, ValueError, TypeError, KeyError):
            _sessions = {}
    return _sessions


def _save():
    directory = os.path.dirname(SESSIONS_FILE)
    os.makedirs(directory, mode=0o700, exist_ok=True)
    tmp = SESSIONS_FILE + ".tmp"
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump(list(_load().values()), f)
        os.replace(tmp, SESSIONS_FILE)
    except Exception:
        try:
            os.unlink(tmp)
        except OSError:
            pass
        raise


def _digest(value):
    return hashlib.sha256(value.encode("utf-8")).hexdigest()


def _secure():
    if request.is_secure:
        return True
    if trust_proxy:
        proto = request.headers.get("X-Forwarded-Proto", "").split(",")[0].strip().lower()
        return proto == "https"
    return False


def _bucket(endpoint, ceiling):
    now = time.monotonic()
    key = (request.remote_addr or "unknown", endpoint)
    with _lock:
        if len(_limits) > 1024:
            for stale in [name for name, entries in _limits.items()
                          if not entries or entries[-1] <= now - 60]:
                del _limits[stale]
        bucket = _limits[key]
        while bucket and bucket[0] <= now - 60:
            bucket.popleft()
        if len(bucket) >= ceiling:
            return False
        bucket.append(now)
        return True


def _json_error(message, status):
    return jsonify(error=message), status


def _admin_session():
    raw = request.cookies.get("lobbycard_admin", "")
    if not raw:
        return None
    key = _digest(raw)
    now = time.monotonic()
    with _lock:
        for k in [k for k, row in _admin.items() if row["expires"] <= now]:
            del _admin[k]
        session = _admin.get(key)
        if session is None:
            return None
        return session


def _admin_valid():
    return _admin_session() is not None


def admin_csrf():
    session = _admin_session()
    return session["csrf"] if session else ""


def _csrf_valid(session):
    supplied = request.headers.get("X-Lobbycard-CSRF", "")
    return bool(supplied) and hmac.compare_digest(session["csrf"], supplied)


def _device():
    header = request.headers.get("Authorization", "")
    if not header.startswith("Bearer "):
        return None
    token = header[7:].strip()
    if not token or len(token) > 256:
        return None
    digest = _digest(token)
    with _lock:
        rows = _load()
        match = next((row for row in rows.values()
                      if hmac.compare_digest(row["hash"], digest)), None)
        if match:
            now = time.time()
            if now - match.get("lastSeen", 0) > 60:
                match["lastSeen"] = now
                _save()
            return match
    return None


def _normalize_code(code):
    return "".join(c for c in str(code or "").upper() if c.isalnum())


def _new_code():
    raw = "".join(secrets.choice(CODE_ALPHABET) for _ in range(8))
    return raw[:4] + "-" + raw[4:]


def _cleanup(now):
    for key in [key for key, row in _pending.items() if row["expires"] <= now]:
        del _pending[key]


@app.after_app_request
def headers(response):
    response.headers.setdefault("X-Content-Type-Options", "nosniff")
    response.headers.setdefault("X-Frame-Options", "DENY")
    response.headers.setdefault("Referrer-Policy", "no-referrer")
    if enabled:
        response.headers["Cache-Control"] = "no-store"
        if _secure():
            response.headers["Strict-Transport-Security"] = "max-age=31536000"
    return response


@app.before_app_request
def guard():
    if not enabled or request.path == "/health":
        return None
    if not _secure():
        if request.path.startswith("/api/"):
            return _json_error("HTTPS required", 426)
        return "Lobbycard requires HTTPS for remote access.", 426
    if request.path == "/login":
        return None
    if request.path in ("/api/pair/request", "/api/pair/token"):
        return None
    session = _admin_session()
    if session:
        if request.method not in SAFE_METHODS and not _csrf_valid(session):
            if request.path.startswith("/api/"):
                return _json_error("Invalid request token", 403)
            return "Invalid request token", 403
        return None
    if request.path == "/api/pair/approve" and request.method == "POST":
        return _json_error("Administrator sign-in required", 401)
    device = _device()
    if device:
        allowed = DEVICE_ROUTES.get(request.path, set())
        if request.method in allowed or (request.path.startswith("/image/") and request.method == "GET"):
            return None
        return _json_error("Administrator access required", 403)
    if request.path.startswith(("/api/", "/image/")):
        return _json_error("Pair this TV or sign in", 401)
    if request.method == "GET":
        return redirect("/login")
    return "Sign in required", 401


@app.route("/login", methods=["GET", "POST"])
def login():
    if not enabled:
        return redirect("/")
    error = ""
    if request.method == "POST":
        if not _bucket("login", 10):
            return render_template_string(LOGIN_PAGE, error="Too many attempts. Wait a minute."), 429
        supplied = request.form.get("password", "")
        if password and hmac.compare_digest(supplied.encode(), password.encode()):
            token = secrets.token_urlsafe(32)
            csrf = secrets.token_urlsafe(32)
            with _lock:
                _admin[_digest(token)] = {"expires": time.monotonic() + SESSION_AGE, "csrf": csrf}
            response = make_response(redirect("/"))
            response.set_cookie("lobbycard_admin", token, max_age=SESSION_AGE, httponly=True,
                                secure=True, samesite="Strict", path="/")
            return response
        error = "Incorrect password."
        return render_template_string(LOGIN_PAGE, error=error), 401
    return render_template_string(LOGIN_PAGE, error=error)


@app.route("/logout", methods=["POST"])
def logout():
    raw = request.cookies.get("lobbycard_admin", "")
    if raw:
        with _lock:
            _admin.pop(_digest(raw), None)
    response = make_response(redirect("/login" if enabled else "/"))
    response.delete_cookie("lobbycard_admin", secure=True, httponly=True, samesite="Strict", path="/")
    return response


@app.route("/api/pair/request", methods=["POST"])
def pair_request():
    if not enabled:
        return _json_error("Authentication is not enabled", 404)
    if not _bucket("pair_request", 10):
        return _json_error("Too many pairing attempts", 429)
    body = request.get_json(silent=True)
    if not isinstance(body, dict):
        return _json_error("Invalid pairing request", 400)
    device = body.get("device")
    challenge = body.get("challenge")
    if not isinstance(device, str) or not isinstance(challenge, str):
        return _json_error("Invalid pairing request", 400)
    device = device.strip()
    challenge = challenge.strip().lower()
    if (not device or len(device) > 80 or any(ord(c) < 32 for c in device)
            or len(challenge) != 64 or any(c not in "0123456789abcdef" for c in challenge)):
        return _json_error("Invalid pairing request", 400)
    now = time.time()
    with _lock:
        _cleanup(now)
        if len(_pending) >= 64:
            return _json_error("Pairing is busy. Try again shortly.", 429)
        used_codes = {row["code"] for row in _pending.values()}
        code = _new_code()
        while code in used_codes:
            code = _new_code()
        pair_id = secrets.token_hex(16)
        _pending[pair_id] = dict(code=code, device=device, challenge=challenge,
                                 expires=now + PAIR_AGE, approved=False, token=None)
    return jsonify(id=pair_id, code=code, expiresIn=PAIR_AGE)


@app.route("/api/pair/approve", methods=["POST"])
def pair_approve():
    if not enabled:
        return _json_error("Authentication is not enabled", 404)
    if not _admin_valid():
        return _json_error("Administrator sign-in required", 401)
    if not _bucket("pair_approve", 20):
        return _json_error("Too many attempts", 429)
    body = request.get_json(silent=True)
    code = _normalize_code(body.get("code") if isinstance(body, dict) else "")
    if len(code) != 8:
        return _json_error("Enter the 8-character code shown on the TV", 400)
    now = time.time()
    with _lock:
        _cleanup(now)
        pair = next((row for row in _pending.values() if row["code"].replace("-", "") == code), None)
        if not pair:
            return _json_error("Pairing code expired or unknown", 404)
        if pair["approved"]:
            return _json_error("Pairing code already used", 409)
        token = secrets.token_urlsafe(32)
        session_id = secrets.token_hex(8)
        _load()[session_id] = dict(id=session_id, hash=_digest(token), device=pair["device"],
                                   created=now, lastSeen=now)
        _save()
        pair["approved"] = True
        pair["token"] = token
        return jsonify(device=pair["device"], id=session_id)


@app.route("/api/pair/token", methods=["POST"])
def pair_token():
    if not enabled:
        return _json_error("Authentication is not enabled", 404)
    if not _bucket("pair_token", 60):
        return _json_error("Too many requests", 429)
    body = request.get_json(silent=True)
    if not isinstance(body, dict):
        return _json_error("Invalid pairing request", 400)
    pair_id = body.get("id")
    verifier = body.get("verifier")
    if not isinstance(pair_id, str) or not isinstance(verifier, str):
        return _json_error("Invalid pairing request", 400)
    pair_id = pair_id.strip()
    verifier = verifier.strip()
    if not pair_id or len(pair_id) > 128 or len(verifier) > 128 or not verifier:
        return _json_error("Invalid pairing request", 400)
    now = time.time()
    with _lock:
        _cleanup(now)
        pair = _pending.get(pair_id)
        if not pair or not hmac.compare_digest(pair["challenge"], _digest(verifier)):
            return _json_error("Pairing request expired", 410)
        if not pair["approved"]:
            return jsonify(status="pending")
        token = pair.pop("token")
        del _pending[pair_id]
    return jsonify(token=token)


@app.route("/api/auth/devices", methods=["GET"])
def devices():
    if not enabled:
        return jsonify([])
    with _lock:
        rows = [dict(id=row["id"], device=row["device"], created=row["created"],
                     lastSeen=row.get("lastSeen", 0)) for row in _load().values()]
    return jsonify(rows)


@app.route("/api/auth/revoke", methods=["POST"])
def revoke():
    if not enabled:
        return _json_error("Authentication is not enabled", 404)
    if not _bucket("revoke", 60):
        return _json_error("Too many requests", 429)
    body = request.get_json(silent=True)
    session_id = body.get("id") if isinstance(body, dict) else None
    if not isinstance(session_id, str) or not session_id:
        return _json_error("Device not found", 404)
    with _lock:
        rows = _load()
        if session_id not in rows:
            return _json_error("Device not found", 404)
        del rows[session_id]
        _save()
    return jsonify(ok=True)


def auth_enabled():
    return enabled
