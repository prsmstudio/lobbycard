# Lobbycard — render DARK and COLOR from the same metadata and backdrop.

import hashlib
import json
import os
import re
import textwrap
from datetime import datetime, timedelta
from io import BytesIO

import numpy as np
import requests
from dotenv import load_dotenv
from PIL import Image, ImageDraw, ImageEnhance, ImageFilter, ImageFont

load_dotenv()

# ─────────────────────────────────────────────
#  PATHS + ENV HELPERS  (all paths absolute, anchored to /app)
# ─────────────────────────────────────────────
BASE_DIR = os.path.dirname(os.path.abspath(__file__))
FONTS_DIR = os.path.join(BASE_DIR, "fonts")
DATA_DIR = os.path.join(BASE_DIR, "data")                        # mounted volume
BACKGROUNDS_ROOT = os.path.join(BASE_DIR, "output")
os.makedirs(DATA_DIR, exist_ok=True)


def env_bool(name, default=False):
    v = os.getenv(name)
    if v is None or v.strip() == "":
        return default
    return v.strip().lower() in ("1", "true", "yes", "on")


def env_str(name, default=None):
    v = os.getenv(name)
    if v is None:
        return default
    v = v.strip().strip('"').strip("'").strip()
    return v or default


def env_int(name, default):
    try:
        return int(os.getenv(name, default))
    except (TypeError, ValueError):
        return default


# ─────────────────────────────────────────────
#  CONFIG — all toggles in one place
# ─────────────────────────────────────────────

# ── VARIANTS ──────────────────────────────────
VARIANT_DARK = True
VARIANT_COLOR = True

# ── TMDB ──────────────────────────────────────
TMDB_BEARER_TOKEN = env_str("TMDB_BEARER_TOKEN")
TMDB_API_KEY = env_str("TMDB_API_KEY")
# Earlier installations also put v3 keys in the bearer setting.
if re.fullmatch(r"[0-9a-fA-F]{32}", TMDB_BEARER_TOKEN or ""):
    TMDB_API_KEY = TMDB_API_KEY or TMDB_BEARER_TOKEN
    TMDB_BEARER_TOKEN = None
TMDB_BASE_URL = os.getenv("TMDB_BASE_URL", "https://api.themoviedb.org/3")
TMDB_IMG_BASE = os.getenv("TMDB_IMG_BASE", "https://image.tmdb.org/t/p/original")
LANGUAGE = os.getenv("TMDB_LANGUAGE", "en-US")
MDBLIST_API_KEY = env_str("MDBLIST_API_KEY")

# ── TMDB TRENDING ─────────────────────────────
TMDB_TRENDING_ENABLED = env_bool("TMDB_TRENDING_ENABLED", True)
TMDB_TRENDING_MOVIES  = env_bool("TMDB_TRENDING_MOVIES", True)
TMDB_TRENDING_TV      = env_bool("TMDB_TRENDING_TV", True)
TMDB_TRENDING_WINDOW  = os.getenv("TMDB_TRENDING_WINDOW", "week")  # "day" or "week"
TMDB_NEW_ENABLED      = env_bool("TMDB_NEW_ENABLED", False)
TMDB_NEW_MOVIES       = env_bool("TMDB_NEW_MOVIES", True)    # now_playing in cinemas
TMDB_NEW_TV           = env_bool("TMDB_NEW_TV", True)        # currently on air

# ── MEMORY / CACHE ────────────────────────────
MEMORY_FILE = os.path.join(DATA_DIR, "memory.json")   # same file app.py reads

FAMILY_CERTIFICATIONS = {"G", "PG", "TV-Y", "TV-Y7", "TV-Y7-FV", "TV-G", "TV-PG"}


def is_family_certification(certification):
    return (certification or "").strip().upper() in FAMILY_CERTIFICATIONS


def load_excluded_titles():
    path = os.path.join(DATA_DIR, "excluded.json")
    try:
        with open(path, "r", encoding="utf-8") as f:
            return set(json.load(f))
    except (OSError, ValueError, TypeError):
        return set()

# ── TRAKT ─────────────────────────────────────
TRAKT_ENABLED = env_bool("TRAKT_ENABLED", False)
TRAKT_HISTORY_ENABLED = env_bool("TRAKT_HISTORY_ENABLED", True)
TRAKT_WATCHLIST_ENABLED = env_bool("TRAKT_WATCHLIST_ENABLED")
TRAKT_WATCHLIST_LIMIT = env_int("TRAKT_WATCHLIST_LIMIT", 100)
TRAKT_CLIENT_ID = env_str("TRAKT_CLIENT_ID")
TRAKT_USERNAME = os.getenv("TRAKT_USERNAME")
TRAKT_HISTORY_LIMIT = env_int("TRAKT_HISTORY_LIMIT", 100)
TRAKT_HISTORY_MONTHS = env_int("TRAKT_HISTORY_MONTHS", 1)
TRAKT_LIST_ENABLED = env_bool("TRAKT_LIST_ENABLED", False)
TRAKT_LIST_NAMES = [n.strip() for n in os.getenv("TRAKT_LIST_NAMES", "").split(",") if n.strip()]

# ── SIMKL ─────────────────────────────────────
# Needs a client id (app registered at simkl.com/settings/developer) AND a user
# access token in .env.
SIMKL_ENABLED = env_bool("SIMKL_ENABLED", False)
SIMKL_HISTORY_ENABLED = env_bool("SIMKL_HISTORY_ENABLED", True)
SIMKL_PLANNED_ENABLED = env_bool("SIMKL_PLANNED_ENABLED")
SIMKL_PLANNED_LIMIT = env_int("SIMKL_PLANNED_LIMIT", 100)
SIMKL_CLIENT_ID = env_str("SIMKL_CLIENT_ID")
SIMKL_CLIENT_SECRET = env_str("SIMKL_CLIENT_SECRET")   # only needed for "Server" type apps
SIMKL_ACCESS_TOKEN = env_str("SIMKL_ACCESS_TOKEN")     # legacy/manual fallback; normally tokens live in data/simkl_token.json
SIMKL_TOKEN_FILE = os.path.join(DATA_DIR, "simkl_token.json")
SIMKL_UA = "lobbycard/1.0"
SIMKL_HISTORY_LIMIT = env_int("SIMKL_HISTORY_LIMIT", 25)   # also = how many Simkl wallpapers are kept
# Window: only titles watched within the last N days. Set SIMKL_HISTORY_DAYS=7 for "last week only".
# (SIMKL_HISTORY_MONTHS is still honoured if DAYS isn't set.)
SIMKL_HISTORY_DAYS = env_int("SIMKL_HISTORY_DAYS", env_int("SIMKL_HISTORY_MONTHS", 1) * 30)
SIMKL_WATCHED_AT = {}   # (tmdb_id, is_movie) -> last watched timestamp, filled by get_simkl_history()

# "Every run is the only run": a wallpaper that no source lists this run is deleted.
# Set a grace period (days) to wait before deleting; 0 = delete right away.
# Simkl wallpapers are exempt: they only leave when newer watched titles push them out.
WALLPAPER_GRACE_DAYS = env_int("WALLPAPER_GRACE_DAYS", 0)
TMDB_EXCLUDE_ANIME = env_bool("TMDB_EXCLUDE_ANIME", True)
SIMKL_INCLUDE_ANIME = env_bool("SIMKL_INCLUDE_ANIME", False)

# ── JELLYFIN ──────────────────────────────────
JELLYFIN_ENABLED = env_bool("JELLYFIN_ENABLED", False)
JELLYFIN_URL = (env_str("JELLYFIN_URL") or "").rstrip("/")
JELLYFIN_API_KEY = env_str("JELLYFIN_API_KEY")
JELLYFIN_USER_ID = env_str("JELLYFIN_USER_ID")
JELLYFIN_LIMIT = env_int("JELLYFIN_LIMIT", 100)
JELLYFIN_LINKS = {}  # (tmdb_id, is_movie) -> Jellyfin app URI

# ── CANVAS ────────────────────────────────────
CANVAS_W, CANVAS_H = 3840, 2160

# ── VISUAL SETTINGS ───────────────────────────
BACKDROP_SCALE = 0.90
BLUR_RADIUS = 600
CANVAS_DARKEN = 0.35
DITHER_STRENGTH = 14
VIGNETTE_FADE = 0.30
VIGNETTE_POWER = 2.5
VIGNETTE_BLUR = 80
VIGNETTE_OFFSET_L = 0
VIGNETTE_OFFSET_B = 200

# ── SUBJECT SHIFT ─────────────────────────────
SUBJECT_SHIFT_ENABLED = True
LEFT_BUSY_THRESHOLD = 1.8
MAX_SHIFT_PX = 400

# ── OUTPUT DIRS ───────────────────────────────
DIR_DARK = os.path.join(BACKGROUNDS_ROOT, "backgrounds_DARK")
DIR_COLOR = os.path.join(BACKGROUNDS_ROOT, "backgrounds_COLOR")
for d in (DIR_DARK, DIR_COLOR):
    os.makedirs(d, exist_ok=True)

# ─────────────────────────────────────────────
#  TMDB METADATA REQUESTS
# ─────────────────────────────────────────────
def tmdb_get(url, params=None):
    headers = {"Accept": "application/json"}
    query = dict(params or {})
    if TMDB_BEARER_TOKEN:
        headers["Authorization"] = f"Bearer {TMDB_BEARER_TOKEN}"
    elif TMDB_API_KEY:
        query["api_key"] = TMDB_API_KEY
    else:
        raise RuntimeError("Configure TMDB_BEARER_TOKEN or TMDB_API_KEY")
    try:
        r = requests.get(url, headers=headers, params=query, timeout=15)
    except requests.RequestException as exc:
        # Request exceptions can contain the key in the URL.
        raise RuntimeError(f"TMDB request failed: {type(exc).__name__}") from None
    if r.status_code != 200:
        print(f"[TMDB] HTTP {r.status_code}")
    return r

# ─────────────────────────────────────────────
#  FONTS
# ─────────────────────────────────────────────
def _fp(name):
    return os.path.join(FONTS_DIR, name)


FONT_PATHS = {
    "medium": _fp("Inter-Medium.otf"),
    "light": _fp("Inter-Light.otf"),
    "light_italic": _fp("Inter-LightItalic.otf"),
    "tagline": _fp("PlayfairDisplay-Medium.ttf"),
}


def font(style, size):
    path = FONT_PATHS[style]
    try:
        return ImageFont.truetype(path, size=size)
    except OSError as exc:
        raise OSError(f"Missing or unreadable Lobbycard font: {path}") from exc


# ─────────────────────────────────────────────
#  TMDB HELPERS
# ─────────────────────────────────────────────
def get_movie_certification(movie_id):
    r = tmdb_get(f"{TMDB_BASE_URL}/movie/{movie_id}/release_dates")
    if r.status_code != 200:
        return None
    lang_code = LANGUAGE.split("-")[1] if "-" in LANGUAGE else LANGUAGE.upper()
    for result in r.json().get("results", []):
        if result["iso_3166_1"] == lang_code:
            for rd in result.get("release_dates", []):
                cert = rd.get("certification", "").strip()
                if cert:
                    return cert
    for result in r.json().get("results", []):
        if result["iso_3166_1"] == "US":
            for rd in result.get("release_dates", []):
                cert = rd.get("certification", "").strip()
                if cert:
                    return cert
    return None


def get_tv_certification(tv_id):
    r = tmdb_get(f"{TMDB_BASE_URL}/tv/{tv_id}/content_ratings")
    if r.status_code != 200:
        return None
    lang_code = LANGUAGE.split("-")[1] if "-" in LANGUAGE else LANGUAGE.upper()
    for result in r.json().get("results", []):
        if result["iso_3166_1"] == lang_code:
            return result.get("rating", "").strip() or None
    for result in r.json().get("results", []):
        if result["iso_3166_1"] == "US":
            return result.get("rating", "").strip() or None
    return None


def get_imdb_id(media_type, media_id):
    r = tmdb_get(f"{TMDB_BASE_URL}/{media_type}/{media_id}/external_ids")
    if r.status_code == 200:
        return r.json().get("imdb_id")
    return None


def get_logo(media_type, media_id):
    url_all = f"{TMDB_BASE_URL}/{media_type}/{media_id}/images"
    r = tmdb_get(url_all)
    if r.status_code != 200:
        return None
    all_logos = r.json().get("logos", [])
    all_logos = [l for l in all_logos if not l.get("file_path", "").endswith(".svg")]
    if not all_logos:
        return None

    def best(pool):
        return sorted(pool, key=lambda x: x.get("vote_average", 0), reverse=True)[0][
            "file_path"
        ]

    en = [l for l in all_logos if l.get("iso_639_1") == "en"]
    if en:
        return best(en)
    null_lang = [l for l in all_logos if not l.get("iso_639_1")]
    if null_lang:
        return best(null_lang)
    return best(all_logos)


def get_director(tmdb_id, is_movie):
    if is_movie:
        url = f"{TMDB_BASE_URL}/movie/{tmdb_id}/credits?language={LANGUAGE}"
        r = tmdb_get(url)
        if r.status_code == 200:
            for person in r.json().get("crew", []):
                if person.get("job") == "Director":
                    return person.get("name")
    else:
        url = f"{TMDB_BASE_URL}/tv/{tmdb_id}?language={LANGUAGE}"
        r = tmdb_get(url)
        if r.status_code == 200:
            creators = r.json().get("created_by", [])
            if creators:
                return creators[0].get("name")
    return None


# ─────────────────────────────────────────────
#  MDBLIST
# ─────────────────────────────────────────────
def get_mdblist_ratings(imdb_id):
    if not MDBLIST_API_KEY or not imdb_id:
        return {}
    # Try memory cache first to save API calls
    if os.path.exists(MEMORY_FILE):
        try:
            with open(MEMORY_FILE, "r", encoding="utf-8") as f:
                mem = json.load(f)
            if imdb_id in mem and mem[imdb_id].get("ratings"):
                cached_ratings = mem[imdb_id]["ratings"]
                if any(cached_ratings.values()):
                    print(f"[MDBList] Using cached ratings for {imdb_id}")
                    return cached_ratings
        except Exception:
            pass
    try:
        r = requests.get(
            f"https://mdblist.com/api/?apikey={MDBLIST_API_KEY}&i={imdb_id}", timeout=8
        )
        if r.status_code != 200:
            print(f"[MDBList] HTTP {r.status_code} for {imdb_id}")
            return {}
        data = r.json()
        if data.get("error"):
            print(f"[MDBList] API error for {imdb_id}")
            return {}
        result = {}
        for rating in data.get("ratings", []):
            src = rating.get("source", "").lower()
            val = rating.get("value")
            votes = rating.get("votes", 0)
            if not val or votes == 0:
                continue
            if src == "imdb":
                result["imdb"] = str(val)
            elif src == "letterboxd":
                result["letterboxd"] = str(val)
            elif src == "tomatoes":
                result["rt_critics"] = f"{int(val)}%"
            elif src == "tomatoesaudience":
                result["rt_audience"] = f"{int(val)}%"
            elif src == "tmdb":
                result["tmdb"] = str(val)
            elif src == "trakt":
                result["trakt"] = str(val)
        if not result:
            print(f"[MDBList] No ratings for {imdb_id}")
        return result
    except Exception as e:
        print(f"[MDBList] Fetch error: {type(e).__name__}")
        return {}


# ─────────────────────────────────────────────
#  UTILITY
# ─────────────────────────────────────────────
def clean_filename(s):
    return "".join(c if c.isalnum() or c in "._-" else "_" for c in s)


def resize_to_fill(image, w, h):
    img_ratio = image.width / image.height
    tgt_ratio = w / h
    if img_ratio > tgt_ratio:
        new_h = h
        new_w = int(image.width * h / image.height)
    else:
        new_w = w
        new_h = int(image.height * w / image.width)
    image = image.resize((new_w, new_h), Image.LANCZOS)
    left = (new_w - w) // 2
    top = (new_h - h) // 2
    return image.crop((left, top, left + w, top + h))


def resize_logo(image, max_w, max_h):
    ratio = min(max_w / image.width, max_h / image.height)
    return image.resize(
        (int(image.width * ratio), int(image.height * ratio)), Image.LANCZOS
    )


# ─────────────────────────────────────────────
#  GRADIENT OVERLAY (on backdrop)
# ─────────────────────────────────────────────
BOTTOM_SIZE = 0.60
BOTTOM_MIDPOINT = 0.50
LEFT_SIZE = 0.50
LEFT_MIDPOINT = 0.50
LEFT_ROTATION = 0


def make_gradient_overlay(w, h):
    sw, sh = w // 4, h // 4
    xs = np.arange(sw, dtype=np.float32)
    ys = np.arange(sh, dtype=np.float32)
    xg, yg = np.meshgrid(xs, ys)

    bottom_start = sh * (1.0 - BOTTOM_SIZE)
    raw_b = (yg - bottom_start) / (sh - bottom_start)
    raw_b = np.clip(raw_b, 0.0, 1.0)
    p_b = (
        np.log(BOTTOM_MIDPOINT) / np.log(0.5)
        if BOTTOM_MIDPOINT not in (0.5, 1.0)
        else (1.0 if BOTTOM_MIDPOINT == 0.5 else 4.0)
    )
    bottom_alpha = np.clip(raw_b**p_b, 0.0, 1.0)

    angle_rad = np.radians(LEFT_ROTATION)
    cx, cy = sw / 2.0, sh / 2.0
    if LEFT_ROTATION == 0:
        raw_l = xg / (sw * LEFT_SIZE)
    else:
        rx = (xg - cx) * np.cos(angle_rad) - (yg - cy) * np.sin(angle_rad)
        rx_min = (0 - cx) * np.cos(angle_rad) - (sh / 2 - cy) * np.sin(angle_rad)
        rx_max = (sw * LEFT_SIZE - cx) * np.cos(angle_rad) - (sh / 2 - cy) * np.sin(
            angle_rad
        )
        raw_l = (rx - rx_min) / (rx_max - rx_min)
    raw_l = np.clip(raw_l, 0.0, 1.0)
    p_l = (
        np.log(LEFT_MIDPOINT) / np.log(0.5)
        if LEFT_MIDPOINT not in (0.5, 1.0)
        else (1.0 if LEFT_MIDPOINT == 0.5 else 4.0)
    )
    left_alpha = np.clip(1.0 - raw_l**p_l, 0.0, 1.0)

    combined = 1.0 - (1.0 - left_alpha) * (1.0 - bottom_alpha)
    combined = np.clip(combined, 0.0, 1.0)
    alpha_u8 = (combined * 255).astype(np.uint8)
    zeros = np.zeros_like(alpha_u8)
    rgba = np.stack([zeros, zeros, zeros, alpha_u8], axis=-1)
    small = Image.fromarray(rgba, mode="RGBA")
    return small.resize((w, h), Image.LANCZOS)


# ─────────────────────────────────────────────
#  CANVAS BUILDERS (one per variant)
# ─────────────────────────────────────────────
def create_color_canvas(image):
    bg = image.convert("RGB").resize((CANVAS_W, CANVAS_H), Image.LANCZOS)
    bg = bg.filter(ImageFilter.GaussianBlur(radius=BLUR_RADIUS))
    bg_arr = np.array(bg).astype(np.float32)
    bg_arr *= CANVAS_DARKEN
    noise = (np.random.default_rng().random(bg_arr.shape, dtype=np.float32) * 2 - 1) * DITHER_STRENGTH
    bg_arr = np.clip(bg_arr + noise, 0, 255).astype(np.uint8)
    return Image.fromarray(bg_arr, mode="RGB")


def build_vignette_mask(h, w):
    y, x = np.ogrid[0:h, 0:w]
    rx = w * VIGNETTE_FADE
    ry = h * VIGNETTE_FADE
    dist_x = np.clip((x - VIGNETTE_OFFSET_L) / rx, 0, 1).astype(np.float32)
    dist_y = np.clip((h - y - VIGNETTE_OFFSET_B) / ry, 0, 1).astype(np.float32)
    alpha = np.minimum(dist_x, dist_y)
    alpha = (alpha**VIGNETTE_POWER * 255).astype(np.uint8)
    mask = Image.fromarray(alpha, mode="L")
    return mask.filter(ImageFilter.GaussianBlur(radius=VIGNETTE_BLUR))


def build_canvas_DARK(original):
    return Image.new("RGBA", (CANVAS_W, CANVAS_H), (0, 0, 0, 255))


def build_canvas_COLOR(original):
    c = create_color_canvas(original)
    return c.convert("RGBA")


# ─────────────────────────────────────────────
#  SUBJECT POSITION ANALYSIS
# ─────────────────────────────────────────────
def analyse_subject_position(image):
    small = image.resize((320, 180), Image.LANCZOS)
    small = small.filter(ImageFilter.GaussianBlur(radius=6))
    gray = np.array(small.convert("L"), dtype=np.float32)
    gx = np.abs(np.diff(gray, axis=1))
    gy = np.abs(np.diff(gray, axis=0))
    edges = gx[: gy.shape[0], : gx.shape[1]] + gy[: gy.shape[0], : gx.shape[1]]
    w = edges.shape[1]
    left = edges[:, : w // 3].mean()
    middle = edges[:, w // 3 : 2 * w // 3].mean()
    right = edges[:, 2 * w // 3 :].mean()
    return left, right, middle


def compute_shift(original):
    if not SUBJECT_SHIFT_ENABLED:
        return 0
    left_w, right_w, middle_w = analyse_subject_position(original)
    left_is_busy = left_w > right_w * LEFT_BUSY_THRESHOLD
    right_is_quiet = right_w < middle_w * 0.75
    left_is_quiet = left_w < middle_w * 0.75
    if left_is_busy:
        ratio = min((left_w / right_w - 1.0), 1.0)
        shift = int(ratio * MAX_SHIFT_PX)
        print(f"[Shift] Subject on left — shifting {shift}px right")
    elif right_is_quiet and not left_is_quiet:
        shift = int(MAX_SHIFT_PX * 0.25)
        print(f"[Shift] Right side quiet — nudging {shift}px right")
    elif left_is_quiet and right_is_quiet:
        shift = int(MAX_SHIFT_PX * 0.15)
        print(f"[Shift] Both sides quiet — gentle nudge {shift}px right")
    else:
        shift = 0
    return shift


# ─────────────────────────────────────────────
#  CERT / RATING BADGE ICONS
# ─────────────────────────────────────────────
ICONS_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "icons")
CERT_ICONS_DIR = ICONS_DIR

_cert_icon_cache = {}
_icon_cache = {}

BADGE_H = 157
BADGE_PAD = 40
BADGE_GAP = 32
BADGE_R = 20
ICON_W = 130
BADGE_MARGIN_V = 30


def _load_cert_icon(certification, target_height):
    if not certification:
        return None
    cache_key = (certification, target_height)
    if cache_key in _cert_icon_cache:
        return _cert_icon_cache[cache_key]
    fname = certification.lower().strip().replace(" ", "-")
    path = os.path.join(CERT_ICONS_DIR, f"{fname}.png")
    if not os.path.exists(path):
        print(f"[Cert icon] Not found: {path}")
        _cert_icon_cache[cache_key] = None
        return None
    try:
        img = Image.open(path).convert("RGBA")
        ratio = target_height / img.height
        img = img.resize((int(img.width * ratio), target_height), Image.LANCZOS)
        _cert_icon_cache[cache_key] = img
        return img
    except Exception as e:
        print(f"[Cert icon] Load failed ({fname}): {e}")
        _cert_icon_cache[cache_key] = None
        return None


def _load_icon(source):
    if source in _icon_cache:
        return _icon_cache[source]
    path = os.path.join(ICONS_DIR, f"{source}.png")
    if os.path.exists(path):
        try:
            img = Image.open(path).convert("RGBA")
            pad = 20
            ratio = min(
                (ICON_W - pad * 2) / img.width, (BADGE_H - pad * 2) / img.height
            )
            img = img.resize(
                (int(img.width * ratio), int(img.height * ratio)), Image.LANCZOS
            )
            _icon_cache[source] = img
            return img
        except Exception as e:
            print(f"Icon load failed ({source}): {e}")
    _icon_cache[source] = None
    return None


def draw_rating_badge(canvas, x, y, source, value):
    if not value:
        return x
    label_map = {
    "imdb": "IMDB",
    "letterboxd": "Letterboxd",
    "rt_critics": "Rotten Tomatoes",
    "rt_audience": "RT Audience",
    "tmdb": "TMDB",
    "trakt": "Trakt",
    "rt1": "Rotten Tomatoes",
    "rt2": "Rotten Tomatoes",
    "rt3": "Rotten Tomatoes",
    "rt4": "Rotten Tomatoes",
    }
    label = label_map.get(source, source.upper())
    f_score = font("medium", 60)
    f_label = font("light", 42)
    dummy = ImageDraw.Draw(canvas)
    score_w = int(dummy.textlength(value, font=f_score))
    label_w = int(dummy.textlength(label, font=f_label))
    text_w = max(score_w, label_w)
    icon_margin = 24
    icon_size = BADGE_H - icon_margin * 2
    icon_to_text = 32
    right_pad = 44
    badge_w = icon_margin + icon_size + icon_to_text + text_w + right_pad
    # Extend the sample past the glass edge so the blur includes nearby artwork.
    pad = 90
    sample = canvas.crop((x-pad, y-pad, x+badge_w+pad, y+BADGE_H+pad))
    badge_layer = sample.filter(ImageFilter.GaussianBlur(30)).crop(
        (pad, pad, pad+badge_w, pad+BADGE_H)
    ).convert("RGB")
    bounds = (0, 0, badge_w-1, BADGE_H-1)
    mask = Image.new("L", badge_layer.size)
    ImageDraw.Draw(mask).rounded_rectangle(bounds, radius=BADGE_R, fill=255)
    glass = ImageDraw.Draw(badge_layer, "RGBA")
    glass.rectangle(bounds, fill=(255, 255, 255, 38))
    bd = ImageDraw.Draw(badge_layer)
    ix0, iy0 = icon_margin, icon_margin
    ix1, iy1 = icon_margin + icon_size, icon_margin + icon_size
    icon_img = _load_icon(source)
    if icon_img:
        inner_pad = 14
        max_side = icon_size - inner_pad * 2
        ratio = min(max_side / icon_img.width, max_side / icon_img.height)
        sized = icon_img.resize(
            (int(icon_img.width * ratio), int(icon_img.height * ratio)), Image.LANCZOS
        )
        badge_layer.paste(
            sized,
            (
                ix0 + (icon_size - sized.width) // 2,
                iy0 + (icon_size - sized.height) // 2,
            ),
            sized,
        )
    else:
        abbrev = {"imdb": "IMDb", "rt": "RT", "tmdb": "TMDB"}.get(source, "?")
        bd.text(
            (ix0 + icon_size // 2, iy0 + icon_size // 2),
            abbrev,
            font=font("medium", 48),
            fill=(255, 255, 255, 230),
            anchor="mm",
        )
    tx = icon_margin + icon_size + icon_to_text
    ty_score = iy0
    ty_label = iy1 - 50
    bd.text((tx, ty_score), value, font=f_score, fill=(255, 255, 255, 255))
    bd.text((tx, ty_label), label, font=f_label, fill=(200, 200, 200, 255))
    canvas.paste(badge_layer, (x, y), mask)
    return x + badge_w + BADGE_GAP


def draw_rt_badge(canvas, x, y, rt_critics, rt_audience):
    def parse_pct(s):
        try:
            return int(str(s).replace("%", "").strip())
        except:
            return None

    critics_val = parse_pct(rt_critics)
    audience_val = parse_pct(rt_audience)
    critics_fresh = critics_val is not None and critics_val >= 60
    audience_fresh = audience_val is not None and audience_val >= 60
    if critics_fresh and audience_fresh:
        icon_key = "rt1"
    elif critics_fresh and not audience_fresh:
        icon_key = "rt2"
    elif not critics_fresh and audience_fresh:
        icon_key = "rt3"
    else:
        icon_key = "rt4"
    audience_str = f"{audience_val}%" if audience_val is not None else "N/A"
    value = (
        f"{critics_val}% - {audience_str}"
        if critics_val is not None
        else f"N/A - {audience_str}"
    )
    return draw_rating_badge(canvas, x, y, icon_key, value)


# ─────────────────────────────────────────────
#  CORE RENDER — shared text/badge drawing
# ─────────────────────────────────────────────
def render_on_canvas(
    canvas,
    title,
    is_movie,
    genre,
    year,
    tmdb_rating,
    tmdb_id,
    tagline,
    overview,
    duration,
    seasons,
    certification,
    imdb_id,
    ratings,
    director,
    logo_path,
    background_dir,
    output_name=None,
):
    """
    Draws all text, badges, logo onto a pre-built canvas.
    Returns the saved filename or None if logo is missing.
    """
    draw = ImageDraw.Draw(canvas)

    LEFT = 230
    MAX_LOGO_W = 1000
    MAX_LOGO_H = 480
    MAX_LOGO_TOP_GAP = 218
    WHITE_70 = (200, 200, 200, 255)
    BULLET = " • "
    LOGO_BOTTOM = 670

    # ── LOGO ─────────────────────────────────────────────────────────
    logo_drawn = False
    if logo_path:
        logo_url = f"https://image.tmdb.org/t/p/original{logo_path}"
        try:
            lr = requests.get(logo_url, timeout=10)
        except requests.RequestException as e:
            print(f"[Logo] Download failed for {title}: {e}")
            lr = None
        if lr is not None and lr.status_code == 200:
            try:
                if "image" not in lr.headers.get("Content-Type", ""):
                    raise ValueError(f"Not an image: {lr.headers.get('Content-Type')}")
                logo_img = Image.open(BytesIO(lr.content)).convert("RGBA")
                                # Remove solid black background if present
                # Detects logos with baked-in backgrounds (not transparent PNGs)
                img_arr   = np.array(logo_img)
                alpha_arr = img_arr[:, :, 3]
                # Check if most pixels are fully opaque — sign of baked background
                opaque_ratio = (alpha_arr == 255).mean()
                if opaque_ratio > 0.85:
                    # Almost entirely opaque — likely has a solid background
                    r_a, g_a, b_a = img_arr[:,:,0], img_arr[:,:,1], img_arr[:,:,2]
                    # Sample corner pixel to detect background color
                    bg_r = int(r_a[0, 0])
                    bg_g = int(g_a[0, 0])
                    bg_b = int(b_a[0, 0])
                    # Tolerance for background color matching
                    tolerance = 30
                    bg_mask = (
                        (np.abs(r_a.astype(int) - bg_r) < tolerance) &
                        (np.abs(g_a.astype(int) - bg_g) < tolerance) &
                        (np.abs(b_a.astype(int) - bg_b) < tolerance)
                    )
                    img_arr[bg_mask, 3] = 0   # make background transparent
                    logo_img = Image.fromarray(img_arr, mode="RGBA")
                    print(f"[Logo] Removed background color ({bg_r},{bg_g},{bg_b}) for {title}")
                # Brightness check — force white if dark logo
                r_ch, g_ch, b_ch, a_ch = logo_img.split()
                alpha_mask = np.array(a_ch) > 30   # only look at visible pixels
                r_arr = np.array(r_ch)[alpha_mask]
                g_arr = np.array(g_ch)[alpha_mask]
                b_arr = np.array(b_ch)[alpha_mask]
                if len(r_arr) > 0:
                    avg_brightness = (r_arr.mean() * 0.299 +
                                      g_arr.mean() * 0.587 +
                                      b_arr.mean() * 0.114)
                else:
                    avg_brightness = 255  # no visible pixels — don't touch it
                if avg_brightness < 80:
                    white = Image.new("RGBA", logo_img.size, (255, 255, 255, 0))
                    white.putalpha(a_ch)
                    logo_img = white
                    print(f"[Logo] Dark logo forced white for {title}")
                max_allowed_h = LOGO_BOTTOM - MAX_LOGO_TOP_GAP
                logo_img = resize_logo(logo_img, MAX_LOGO_W, max_allowed_h)
                logo_top = LOGO_BOTTOM - logo_img.height
                canvas.paste(logo_img, (LEFT, logo_top), logo_img)
                logo_drawn = True
            except Exception as e:
                print(f"[Logo] Paste failed: {e}")

    if not logo_drawn:
        missing_dir = os.path.join(DATA_DIR, "missing_logos")
        missing_log = os.path.join(missing_dir, "missing_logos.txt")
        os.makedirs(missing_dir, exist_ok=True)
        with open(missing_log, "a", encoding="utf-8") as f:
            f.write(f"{title} | {'movie' if is_movie else 'tv'} | TMDB {tmdb_id}\n")
        print(f"[Logo] Missing: {title} — skipping")
        return None

    # ── LAYOUT ANCHORS ───────────────────────────────────────────────
    META_PX = 72
    TAG_PX = 95
    OVW_PX = 54
    OVW_LEAD = 8
    META_BOTTOM = LOGO_BOTTOM + 100
    BADGE_BOTTOM = META_BOTTOM + 200
    TAG_BOTTOM = BADGE_BOTTOM + 136

    bullet_font = font("light", 60)

    def draw_text_segment(text, x, y, f, fill=WHITE_70):
        draw.text((x, y), text, font=f, fill=fill)
        return x + int(draw.textlength(text, font=f))

    def draw_bullet(x, y):
        draw.text((x, y), BULLET, font=bullet_font, fill=WHITE_70)
        return x + int(draw.textlength(BULLET, font=bullet_font))

    # ── DIRECTOR LINE ────────────────────────────────────────────────
    META_Y = META_BOTTOM - META_PX
    f_dir_label = bullet_font
    f_dir_name = font("light_italic", 60)
    f_meta = bullet_font
    cur_x = LEFT
    if director:
        label = "Director : " if is_movie else "Creator : "
        cur_x = draw_text_segment(label, cur_x, META_Y, f_dir_label)
        cur_x = draw_text_segment(director, cur_x, META_Y, f_dir_name)
        cur_x = draw_bullet(cur_x, META_Y)
    year_str = str(year)[:4] if year else ""
    if year_str:
        cur_x = draw_text_segment(year_str, cur_x, META_Y, f_meta)
    if is_movie and duration:
        cur_x = draw_bullet(cur_x, META_Y)
        cur_x = draw_text_segment(duration, cur_x, META_Y, f_meta)
    elif not is_movie and seasons:
        cur_x = draw_bullet(cur_x, META_Y)
        cur_x = draw_text_segment(
            f"{seasons} {'Season' if seasons == 1 else 'Seasons'}",
            cur_x,
            META_Y,
            f_meta,
        )

    # ── RATING BADGES ────────────────────────────────────────────────
    BADGE_Y = BADGE_BOTTOM - BADGE_H
    bx = LEFT
    if is_movie:
        if ratings.get("imdb"):
            bx = draw_rating_badge(canvas, bx, BADGE_Y, "imdb", ratings["imdb"])
        if ratings.get("letterboxd"):
            bx = draw_rating_badge(
                canvas, bx, BADGE_Y, "letterboxd", ratings["letterboxd"]
            )
        if ratings.get("rt_critics"):
            bx = draw_rt_badge(
                canvas, bx, BADGE_Y, ratings["rt_critics"], ratings.get("rt_audience")
            )
    else:
        if ratings.get("imdb"):
            bx = draw_rating_badge(canvas, bx, BADGE_Y, "imdb", ratings["imdb"])
        if tmdb_rating:
            bx = draw_rating_badge(canvas, bx, BADGE_Y, "tmdb", str(tmdb_rating))
        if ratings.get("rt_critics"):
            bx = draw_rt_badge(
                canvas, bx, BADGE_Y, ratings["rt_critics"], ratings.get("rt_audience")
            )
        if ratings.get("trakt"):
            bx = draw_rating_badge(canvas, bx, BADGE_Y, "trakt", ratings["trakt"])

    if bx == LEFT:
        TAG_BOTTOM -= BADGE_H + 41
    # ── TAGLINE ──────────────────────────────────────────────────────
    max_tag_w = int(CANVAS_W * 0.45)
    tag_sizes = [79, 65, 52]
    tagline_lines = []
    tagline_size = 79
    if tagline:
        for size in tag_sizes:
            f_try = font("tagline", size)
            if int(ImageDraw.Draw(canvas).textlength(tagline, font=f_try)) <= max_tag_w:
                tagline_lines = [tagline]
                tagline_size = size
                break
            wrapped_try = textwrap.wrap(tagline, width=55)
            if len(wrapped_try) <= 2 and all(
                int(ImageDraw.Draw(canvas).textlength(ln, font=f_try)) <= max_tag_w
                for ln in wrapped_try
            ):
                tagline_lines = wrapped_try
                tagline_size = size
                break
        if not tagline_lines:
            wrapped_try = textwrap.wrap(tagline, width=55)
            if len(wrapped_try) <= 2:
                tagline_lines = wrapped_try
                tagline_size = tag_sizes[-1]

    f_tag = font("tagline", tagline_size)
    tagline_line_count = len(tagline_lines)
    TAG_LINE_H = int(tagline_size * 1.25)

    if tagline_lines:
        TAGLINE_Y = TAG_BOTTOM - TAG_PX
        for i, tl in enumerate(tagline_lines):
            draw.text((LEFT, TAGLINE_Y + i * TAG_LINE_H), tl, font=f_tag, fill=WHITE_70)
        OVW_Y = TAGLINE_Y + tagline_line_count * TAG_LINE_H + 20
    else:
        OVW_Y = TAG_BOTTOM - TAG_PX

    # ── OVERVIEW ─────────────────────────────────────────────────────
    f_ovw = font("medium", 52)
    ovw_bottom_y = OVW_Y
    if overview:
        max_lines = 5 if not tagline_lines else (4 if tagline_line_count == 1 else 3)
        wrapped = textwrap.wrap(overview, width=80)
        if len(wrapped) > max_lines:
            wrapped = wrapped[:max_lines]
            last = wrapped[-1]
            while (
                int(ImageDraw.Draw(canvas).textlength(last + "...", font=f_ovw))
                > max_tag_w
            ):
                last = last[:-1]
            wrapped[-1] = last + "..."
        for i, ln in enumerate(wrapped):
            ly = OVW_Y + i * (OVW_PX + OVW_LEAD)
            draw.text((LEFT, ly), ln, font=f_ovw, fill=WHITE_70)
            ovw_bottom_y = ly + OVW_PX + OVW_LEAD

    # ── CERT + GENRE ─────────────────────────────────────────────────
    CERT_GENRE_Y = ovw_bottom_y + 40
    f_cert_genre = font("light", 52)
    bbox_cap = f_cert_genre.getbbox("AH")
    text_render_h = bbox_cap[3] - bbox_cap[1]
    cx = LEFT
    cert_icon_drawn = False
    if certification:
        cert_icon = _load_cert_icon(certification, text_render_h)
        if cert_icon:
            cap_top_offset = f_cert_genre.getbbox("A")[1]
            canvas.paste(cert_icon, (cx, CERT_GENRE_Y + cap_top_offset), cert_icon)
            cx += cert_icon.width
            cert_icon_drawn = True
        else:
            cx = draw_text_segment(certification, cx, CERT_GENRE_Y, f_cert_genre)
            cert_icon_drawn = True
    if genre:
        if cert_icon_drawn:
            f_b = f_cert_genre
            draw.text((cx, CERT_GENRE_Y), " • ", font=f_b, fill=WHITE_70)
            cx += int(draw.textlength(" • ", font=f_b))
        cx = draw_text_segment(genre, cx, CERT_GENRE_Y, f_cert_genre)

    # ── SAVE ─────────────────────────────────────────────────────────
    out = canvas.convert("RGB")
    subdir = background_dir
    os.makedirs(subdir, exist_ok=True)
    filename = os.path.join(subdir, output_name or f"{'movie' if is_movie else 'tv'}-{tmdb_id}.jpg")
    out.save(filename + ".tmp", format="JPEG", quality=95)
    os.replace(filename + ".tmp", filename)
    print(f"Saved: {filename}")
    return filename


# ─────────────────────────────────────────────
#  PROCESS ONE ITEM — both variants
# ─────────────────────────────────────────────
def process_item(
    image_url,
    title,
    is_movie,
    genre,
    year,
    tmdb_rating,
    tmdb_id,
    tagline,
    overview,
    duration,
    seasons,
    certification,
    imdb_id,
    ratings,
    director,
    theme=None,
    output_name=None,
):
    # Download backdrop once
    r = requests.get(image_url, timeout=10)
    if r.status_code != 200:
        print(f"[Skip] Backdrop download failed: {title}")
        return {}
    original = Image.open(BytesIO(r.content)).convert("RGB")

    # Fetch logo once
    media_type = "movie" if is_movie else "tv"
    logo_path = get_logo(media_type, tmdb_id)

    # Compute shift once
    shift = compute_shift(original)
    shrunk_w = int(CANVAS_W * BACKDROP_SCALE)
    shrunk_h = int(CANVAS_H * BACKDROP_SCALE)
    backdrop = resize_to_fill(original.convert("RGBA"), CANVAS_W, CANVAS_H)
    enhancer = ImageEnhance.Brightness(backdrop.convert("RGB"))
    backdrop = enhancer.enhance(0.65).convert("RGBA")
    backdrop_small = backdrop.resize((shrunk_w, shrunk_h), Image.LANCZOS)
    grad_overlay = make_gradient_overlay(shrunk_w, shrunk_h)
    backdrop_small.paste(grad_overlay, (0, 0), grad_overlay)
    mask = build_vignette_mask(shrunk_h, shrunk_w)
    backdrop_small.putalpha(mask)
    offset_x = (CANVAS_W - shrunk_w) + shift

    saved_files = {}

    common_args = dict(
        output_name=output_name,
        title=title,
        is_movie=is_movie,
        genre=genre,
        year=year,
        tmdb_rating=tmdb_rating,
        tmdb_id=tmdb_id,
        tagline=tagline,
        overview=overview,
        duration=duration,
        seasons=seasons,
        certification=certification,
        imdb_id=imdb_id,
        ratings=ratings,
        director=director,
        logo_path=logo_path,
    )

    if VARIANT_DARK and theme in (None, "DARK"):
        canvas = build_canvas_DARK(original)
        canvas.paste(backdrop_small, (offset_x, 0), backdrop_small)
        f = render_on_canvas(canvas, background_dir=DIR_DARK, **common_args)
        if f:
            saved_files["dark"] = f

    if VARIANT_COLOR and theme in (None, "COLOR"):
        canvas = build_canvas_COLOR(original)
        canvas.paste(backdrop_small, (offset_x, 0), backdrop_small)
        f = render_on_canvas(canvas, background_dir=DIR_COLOR, **common_args)
        if f:
            saved_files["color"] = f

    return saved_files


# ─────────────────────────────────────────────
#  MEMORY
# ─────────────────────────────────────────────
def load_memory():
    if os.path.exists(MEMORY_FILE):
        try:
            with open(MEMORY_FILE, "r", encoding="utf-8") as f:
                return json.load(f)
        except Exception as e:
            print(f"[Memory] Load error: {e}")
    return {}


def save_memory(memory):
    try:

        def make_serializable(obj):
            if isinstance(obj, set):
                return list(obj)
            if isinstance(obj, dict):
                return {k: make_serializable(v) for k, v in obj.items()}
            if isinstance(obj, list):
                return [make_serializable(i) for i in obj]
            return obj

        with open(MEMORY_FILE + ".tmp", "w", encoding="utf-8") as f:
            json.dump(make_serializable(memory), f, indent=2, ensure_ascii=False)
        os.replace(MEMORY_FILE + ".tmp", MEMORY_FILE)
    except Exception as e:
        print(f"[Memory] Save error: {e}")
        raise


def ratings_hash(ratings):
    parts = []
    for key in sorted(ratings.keys()):
        val = ratings.get(key)
        if val:
            parts.append(f"{key}:{val}")
    return "|".join(parts)


def is_unreleased(release_date_str):
    if not release_date_str:
        return True
    try:
        release = datetime.strptime(release_date_str[:10], "%Y-%m-%d").date()
        return release > datetime.now().date()
    except Exception:
        return True


# ─────────────────────────────────────────────
#  SOURCE FETCHERS
# ─────────────────────────────────────────────
def fetch_json(url, params=None):
    try:
        r = tmdb_get(url, params)
        return r.json() if r.status_code == 200 else {}
    except Exception as e:
        print(f"Error fetching {url}: {e}")
        return {}


def resolve_tmdb_from_tvdb(tvdb_id):
    result = fetch_json(
        f"{TMDB_BASE_URL}/find/{tvdb_id}?language={LANGUAGE}",
        params={"external_source": "tvdb_id"},
    )
    if result.get("tv_results"):
        return result["tv_results"][0]["id"]
    return None


def get_tmdb_details(tmdb_id, is_movie):
    media_type = "movie" if is_movie else "tv"
    data = fetch_json(
        f"{TMDB_BASE_URL}/{media_type}/{tmdb_id}?language={LANGUAGE}",
    )
    release_str = data.get("release_date") or data.get("first_air_date") or ""
    return {
        "title": data.get("title") or data.get("name", ""),
        "overview": data.get("overview", ""),
        "tagline": data.get("tagline", ""),
        "genre": ", ".join(g["name"] for g in data.get("genres", [])),
        "year": release_str[:4],
        "release_date": release_str,
        "tmdb_rating": round(data.get("vote_average", 0), 1),
        "runtime": data.get("runtime"),
        "seasons": data.get("number_of_seasons"),
        "backdrop_path": data.get("backdrop_path"),
        "director": get_director(tmdb_id, is_movie),
    }


def get_trakt_history():
    return _trakt_titles("history") if TRAKT_HISTORY_ENABLED else []


def get_trakt_watchlist():
    return _trakt_titles("watchlist") if TRAKT_WATCHLIST_ENABLED else []


def _trakt_titles(source):
    if not TRAKT_ENABLED or not TRAKT_CLIENT_ID or not TRAKT_USERNAME:
        return []
    trakt_headers = {
        "Content-Type": "application/json",
        "trakt-api-version": "2",
        "trakt-api-key": TRAKT_CLIENT_ID,
    }
    entries = set()
    for media_type, is_movie in [("movies", True), ("shows", False)]:
        params = {"limit": TRAKT_WATCHLIST_LIMIT}
        if source == "history":
            start = datetime.utcnow() - timedelta(days=TRAKT_HISTORY_MONTHS * 30)
            params = {"limit": TRAKT_HISTORY_LIMIT, "start_at": start.strftime("%Y-%m-%dT%H:%M:%S.000Z")}
        url = f"https://api.trakt.tv/users/{TRAKT_USERNAME}/{source}/{media_type}"
        try:
            r = requests.get(url, headers=trakt_headers, params=params, timeout=10, allow_redirects=False)
            if r.status_code != 200:
                print(f"[Trakt] {source} HTTP {r.status_code}")
                return []
            for item in r.json():
                obj = item.get("movie" if is_movie else "show") or {}
                tmdb_id = (obj.get("ids") or {}).get("tmdb")
                if tmdb_id and str(tmdb_id).isdigit() and int(tmdb_id) > 0:
                    entries.add((int(tmdb_id), is_movie))
        except Exception as e:
            print(f"[Trakt] {source} error ({media_type}): {type(e).__name__}")
            return []
    return list(entries)


def get_trakt_list():
    if not TRAKT_ENABLED or not TRAKT_LIST_ENABLED or not TRAKT_CLIENT_ID or not TRAKT_USERNAME:
        return []
    trakt_headers = {
        "Content-Type": "application/json",
        "trakt-api-version": "2",
        "trakt-api-key": TRAKT_CLIENT_ID,
    }
    entries = set()
    for list_name in TRAKT_LIST_NAMES:
        url = f"https://api.trakt.tv/users/{TRAKT_USERNAME}/lists/{list_name}/items"
        try:
            r = requests.get(url, headers=trakt_headers, timeout=10)
            if r.status_code == 200:
                for item in r.json():
                    item_type = item.get("type")
                    is_movie = item_type == "movie"
                    obj = item.get("movie") or item.get("show") or {}
                    tmdb_id = obj.get("ids", {}).get("tmdb")
                    if tmdb_id:
                        print(f"[Trakt List] {obj.get('title', '?')} → TMDB {tmdb_id}")
                        entries.add((tmdb_id, is_movie))
        except Exception as e:
            print(f"[Trakt List] Error '{list_name}': {e}")
    return list(entries)


def resolve_tmdb_from_imdb(imdb_id, is_movie):
    result = fetch_json(
        f"{TMDB_BASE_URL}/find/{imdb_id}?language={LANGUAGE}",
        params={"external_source": "imdb_id"},
    )
    pool = result.get("movie_results" if is_movie else "tv_results") or []
    return pool[0]["id"] if pool else None


def _simkl_load_token():
    try:
        with open(SIMKL_TOKEN_FILE, "r", encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        pass
    if SIMKL_ACCESS_TOKEN:
        return {"access_token": SIMKL_ACCESS_TOKEN, "refresh_token": None, "expires_at": None}
    return None


def _simkl_refresh(tok):
    """Refresh the access token (V2 tokens last 7 days). This process is the only owner
    of the grant — refreshing from two places would invalidate each other's tokens."""
    if not tok or not tok.get("refresh_token"):
        return None
    form = {"grant_type": "refresh_token", "client_id": SIMKL_CLIENT_ID,
            "refresh_token": tok["refresh_token"]}
    if SIMKL_CLIENT_SECRET:
        form["client_secret"] = SIMKL_CLIENT_SECRET
    try:
        r = requests.post("https://api.simkl.com/oauth2/token", data=form,
                          headers={"User-Agent": SIMKL_UA}, timeout=15)
        j = r.json()
    except Exception as e:
        print(f"[Simkl] Token refresh failed: {e}")
        return None
    if r.status_code != 200 or not j.get("access_token"):
        print(f"[Simkl] Token refresh rejected (HTTP {r.status_code})")
        return None
    new = {
        "access_token": j["access_token"],
        "refresh_token": j.get("refresh_token") or tok["refresh_token"],  # non-rotating
        "expires_at": int(datetime.now().timestamp()) + int(j.get("expires_in", 7 * 86400)),
        "scope": j.get("scope", tok.get("scope")),
        "client_id": SIMKL_CLIENT_ID,
    }
    try:
        with open(SIMKL_TOKEN_FILE, "w", encoding="utf-8") as f:
            json.dump(new, f)
        os.chmod(SIMKL_TOKEN_FILE, 0o600)
    except OSError as e:
        print(f"[Simkl] Could not save refreshed token: {e}")
    print("[Simkl] Access token refreshed")
    return new


def get_simkl_history():
    """Last SIMKL_HISTORY_LIMIT movies/shows watched within SIMKL_HISTORY_DAYS -> [(tmdb_id, is_movie)].
    Also fills SIMKL_WATCHED_AT so run_generation can keep the newest ones and expire the rest."""
    SIMKL_WATCHED_AT.clear()
    return _simkl_titles(False) if SIMKL_HISTORY_ENABLED else []


def get_simkl_planned():
    return _simkl_titles(True) if SIMKL_PLANNED_ENABLED else []


def _simkl_sync(tok):
    """Read changes since the last successful activity snapshot, including removals."""
    def fetch(path, **params):
        nonlocal tok
        for attempt in range(2):
            response = requests.get(
                f"https://api.simkl.com/sync/{path}",
                headers={"Authorization": f"Bearer {tok['access_token']}", "User-Agent": SIMKL_UA},
                params={"client_id": SIMKL_CLIENT_ID, "app-name": "lobbycard", "app-version": "1.0", **params},
                timeout=20, allow_redirects=False)
            if response.status_code == 200:
                return response.json() or {}
            if response.status_code == 401 and not attempt:
                refreshed = _simkl_refresh(tok)
                if refreshed:
                    tok = refreshed
                    continue
            raise ValueError(f"Simkl HTTP {response.status_code}")

    path = os.path.join(DATA_DIR, "simkl-items.json")
    activity = fetch("activities")
    if not activity.get("all"):
        raise ValueError("Missing Simkl activity")
    owner = hashlib.sha256(tok["access_token"].encode()).hexdigest()
    try:
        with open(path, encoding="utf-8") as f:
            state = json.load(f)
    except (OSError, ValueError):
        state = {}
    if state.get("owner") != owner:
        state = {}
    previous = state.get("activity", {})
    index = state.get("items", {})
    if previous.get("all") == activity["all"]:
        return index
    delta = fetch("all-items", **({"date_from": previous["all"]} if previous else {}))
    groups = {"movies": "movies", "shows": "tv_shows", "anime": "anime"}
    removed = previous and any(
        (previous.get(k) or {}).get("removed_from_list") != (activity.get(k) or {}).get("removed_from_list")
        for k in groups.values())
    live = fetch("all-items", extended="simkl_ids_only") if removed else {}
    for kind in groups:
        entries = index.setdefault(kind, {})
        key = "movie" if kind == "movies" else "show"
        for row in delta.get(kind) or []:
            ids = (row.get(key) or {}).get("ids") or {}
            if not ids.get("simkl"):
                continue
            entries[str(ids["simkl"])] = {key: {"ids": ids}, "status": row.get("status"),
                "last_watched_at": row.get("last_watched_at"),
                "added_to_watchlist_at": row.get("added_to_watchlist_at")}
        if removed:
            ids = {str((row.get(key) or row)["ids"]["simkl"]) for row in live.get(kind) or []}
            index[kind] = {k: v for k, v in entries.items() if k in ids}
    with open(path + ".tmp", "w", encoding="utf-8") as f:
        os.fchmod(f.fileno(), 0o600)
        json.dump({"owner": owner, "activity": activity, "items": index}, f)
    os.replace(path + ".tmp", path)
    return index


def _simkl_titles(planned):
    if not SIMKL_ENABLED:
        return []
    if not SIMKL_CLIENT_ID:
        print("[Simkl] Enabled but SIMKL_CLIENT_ID missing in .env")
        return []
    tok = _simkl_load_token()
    if not tok:
        print("[Simkl] Configure SIMKL_ACCESS_TOKEN in .env")
        return []
    if tok.get("expires_at") and tok["expires_at"] - datetime.now().timestamp() < 86400:
        tok = _simkl_refresh(tok) or tok

    fmt = "%Y-%m-%dT%H:%M:%SZ"
    cutoff = (datetime.utcnow() - timedelta(days=SIMKL_HISTORY_DAYS)).strftime(fmt)
    kinds = [("movies", "movie", True), ("shows", "show", False)]
    if SIMKL_INCLUDE_ANIME:
        kinds.append(("anime", "show", False))

    try:
        index = _simkl_sync(tok)
    except (OSError, ValueError, KeyError, TypeError) as exc:
        print(f"[Simkl] Sync failed: {type(exc).__name__}")
        return []

    candidates = []  # (watched_ts, is_movie, media_obj)
    for list_type, obj_key, is_movie in kinds:
        try:
            items = index.get(list_type, {}).values()
            kept = 0
            for item in items:
                if item.get("status") not in (("plantowatch",) if planned else ("completed", "watching")):
                    continue
                ts = item.get("added_to_watchlist_at" if planned else "last_watched_at") or ""
                if not planned and ts < cutoff:
                    continue
                obj = item.get(obj_key) or item.get("show") or item.get("movie") or {}
                candidates.append((ts, is_movie, obj))
                kept += 1
            print(f"[Simkl] {list_type}: {kept} {'planned' if planned else 'recently watched'}")
        except Exception as e:
            print(f"[Simkl] Sync error ({list_type}): {type(e).__name__}")
            return []

    candidates.sort(key=lambda x: x[0], reverse=True)
    entries = []
    for ts, is_movie, obj in candidates:
        if len(entries) >= (SIMKL_PLANNED_LIMIT if planned else SIMKL_HISTORY_LIMIT):
            break
        ids = obj.get("ids", {}) or {}
        tmdb_id = ids.get("tmdb")
        if not tmdb_id and ids.get("imdb"):
            tmdb_id = resolve_tmdb_from_imdb(ids["imdb"], is_movie)
        if not tmdb_id and not is_movie and ids.get("tvdb"):
            tmdb_id = resolve_tmdb_from_tvdb(ids["tvdb"])
        try:
            tmdb_id = int(tmdb_id) if tmdb_id else None
        except (TypeError, ValueError):
            tmdb_id = None
        if not tmdb_id or (tmdb_id, is_movie) in entries:
            continue
        if not planned:
            SIMKL_WATCHED_AT[(tmdb_id, is_movie)] = ts
        entries.append((tmdb_id, is_movie))
    return entries


def jellyfin_link(item_id):
    if isinstance(item_id, str) and re.fullmatch(r"[A-Za-z0-9_-]+", item_id):
        return f"jellyfin://items/{item_id}"
    return ""


def refresh_jellyfin_links(memory, unavailable):
    """Refresh metadata independently of the render batch and ratings cache."""
    for item in memory.values():
        entry = (item.get("tmdb_id"), item.get("is_movie"))
        link = JELLYFIN_LINKS.get(entry, "")
        if unavailable:
            old = item.get("deep_link") or ""
            if old.startswith("jellyfin://items/"):
                link = jellyfin_link(old.removeprefix("jellyfin://items/"))
            elif old.startswith(f"{JELLYFIN_URL}/web/index.html#!/details?id="):
                link = jellyfin_link(old.split("?id=", 1)[1])
        item["deep_link"] = link if JELLYFIN_ENABLED else ""


def get_jellyfin_library():
    """Movies + series in your Jellyfin library (newest added first) -> [(tmdb_id, is_movie)].
    Also records a deep link per item so tapping the wallpaper opens it in Jellyfin."""
    JELLYFIN_LINKS.clear()
    if not JELLYFIN_ENABLED:
        return []
    if not (JELLYFIN_URL and JELLYFIN_API_KEY and JELLYFIN_USER_ID):
        print("[Jellyfin] Enabled but JELLYFIN_URL / JELLYFIN_API_KEY / JELLYFIN_USER_ID missing")
        return []
    url = f"{JELLYFIN_URL}/Users/{JELLYFIN_USER_ID}/Items"
    params = {
        "Recursive": "true",
        "IncludeItemTypes": "Movie,Series",
        "Fields": "ProviderIds",
        "SortBy": "DateCreated",
        "SortOrder": "Descending",
        "Limit": JELLYFIN_LIMIT,
    }
    variants = [
        ("Authorization: MediaBrowser", {"Authorization": (
            f'MediaBrowser Client="Lobbycard", Device="Docker", '
            f'DeviceId="lobbycard", Version="1.0", Token="{JELLYFIN_API_KEY}"')}, {}),
        ("X-Emby-Token header", {"X-Emby-Token": JELLYFIN_API_KEY}, {}),
        ("api_key query param", {}, {"api_key": JELLYFIN_API_KEY}),
    ]
    data = None
    for label, hdrs, extra in variants:
        try:
            r = requests.get(url, headers=hdrs, params={**params, **extra}, timeout=15)
        except requests.RequestException as e:
            print(f"[Jellyfin] Connection failed: {type(e).__name__}")
            return []
        if r.status_code == 200:
            data = r.json()
            print(f"[Jellyfin] Connected using {label}")
            break
        print(f"[Jellyfin] {label}: HTTP {r.status_code}")
    if data is None:
        print("[Jellyfin] All auth methods failed. Check JELLYFIN_API_KEY (Dashboard → Advanced → API Keys; "
              "no quotes/spaces) and that JELLYFIN_USER_ID is the user's GUID.")
        return []
    entries = []
    for item in data.get("Items", []) or []:
        tmdb_id = (item.get("ProviderIds") or {}).get("Tmdb")
        try:
            tmdb_id = int(tmdb_id) if tmdb_id else None
        except (TypeError, ValueError):
            tmdb_id = None
        if not tmdb_id:
            continue
        is_movie = item.get("Type") == "Movie"
        link = jellyfin_link(item.get("Id"))
        if link:
            JELLYFIN_LINKS[(tmdb_id, is_movie)] = link
        print(f"[Jellyfin] {item.get('Name', '?')} → TMDB {tmdb_id}")
        entries.append((tmdb_id, is_movie))
    return entries


def is_anime(item):
    """TMDB has no 'anime' flag: Japanese-origin animation is the usual definition."""
    return 16 in (item.get("genre_ids") or []) and (
        item.get("original_language") == "ja" or "JP" in (item.get("origin_country") or []))


def get_tmdb_trending():
    if not TMDB_TRENDING_ENABLED:
        return []
    entries = set()
    for media_type, is_movie, enabled in [
        ("movie", True, TMDB_TRENDING_MOVIES),
        ("tv", False, TMDB_TRENDING_TV),
    ]:
        if not enabled:
            continue
        url = f"{TMDB_BASE_URL}/trending/{media_type}/{TMDB_TRENDING_WINDOW}?language={LANGUAGE}"
        try:
            r = tmdb_get(url)
            if r.status_code == 200:
                for item in r.json().get("results", []):
                    tmdb_id = item.get("id")
                    t = item.get("title") or item.get("name", "?")
                    if TMDB_EXCLUDE_ANIME and is_anime(item):
                        print(f"[TMDB] Skipping anime: {t}")
                        continue
                    if tmdb_id:
                        print(f"[TMDB Trending] {t} → TMDB {tmdb_id}")
                        entries.add((tmdb_id, is_movie))
        except Exception as e:
            print(f"[TMDB Trending] Error ({media_type}): {e}")
    return list(entries)

def get_tmdb_new():
    if not TMDB_NEW_ENABLED:
        return []
    entries = set()
    for endpoint, is_movie, enabled in [
        ("movie/now_playing", True,  TMDB_NEW_MOVIES),
        ("tv/on_the_air",     False, TMDB_NEW_TV),
    ]:
        if not enabled:
            continue
        url = f"{TMDB_BASE_URL}/{endpoint}?language={LANGUAGE}"
        try:
            r = tmdb_get(url)
            if r.status_code == 200:
                for item in r.json().get("results", []):
                    tmdb_id = item.get("id")
                    t       = item.get("title") or item.get("name", "?")
                    if TMDB_EXCLUDE_ANIME and is_anime(item):
                        print(f"[TMDB] Skipping anime: {t}")
                        continue
                    if tmdb_id:
                        print(f"[TMDB New] {t} → TMDB {tmdb_id}")
                        entries.add((tmdb_id, is_movie))
        except Exception as e:
            print(f"[TMDB New] Error ({endpoint}): {e}")
    return list(entries)
# -------

def delete_wallpaper_files(item):
    """Delete every rendered variant of a title."""
    filename = os.path.basename(item.get("image_path") or "")
    if not filename.endswith(".jpg"):
        return
    for d in (DIR_DARK, DIR_COLOR):
        path = os.path.join(d, filename)
        if os.path.exists(path):
            try:
                os.remove(path)
            except OSError as e:
                print(f"[Remove] Could not delete {path}: {e}")

# ─────────────────────────────────────────────
#  MAIN
# ─────────────────────────────────────────────

# ─────────────────────────────────────────────
#  run_generation() — called by app.py
# ─────────────────────────────────────────────

def _now():
    return datetime.now().strftime("%Y-%m-%d %H:%M")


def tag_entry(memory, key, source_names, active=None):
    """Record which sources currently list a wallpaper (+ Simkl watch time)."""
    v = memory[key]
    seen = v.setdefault("seen", {})
    now = _now()
    for name in source_names:
        seen[name] = now
    if "Simkl" in source_names:
        ts = SIMKL_WATCHED_AT.get((v.get("tmdb_id"), v.get("is_movie")))
        if ts:
            v["simkl_watched_at"] = ts
    if active is not None:
        active.add(key)


def retire_wallpapers(memory, active, suspect_sources, managed_sources=None):
    """
    Delete wallpapers that are no longer part of the current set.
      • Listed by any source during THIS run            -> stays.
      • Simkl: stays while it's among the newest SIMKL_HISTORY_LIMIT watches (even on a quiet week).
      • Backed by an enabled source that returned nothing this run -> stays (assume the fetch failed).
      • WALLPAPER_GRACE_DAYS > 0 -> stays until it hasn't been listed for that long.
    """
    if not (SIMKL_ENABLED and SIMKL_HISTORY_ENABLED):
        for v in memory.values():
            (v.get("seen") or {}).pop("Simkl", None)

    # rolling Simkl window
    tagged = sorted(
        ((v.get("simkl_watched_at") or "", k) for k, v in memory.items() if "Simkl" in (v.get("seen") or {})),
        reverse=True,
    )
    for _, k in tagged[SIMKL_HISTORY_LIMIT:]:
        print(f"[Remove] Pushed out of the newest {SIMKL_HISTORY_LIMIT} Simkl watches: {memory[k].get('title')}")
        memory[k]["seen"].pop("Simkl", None)
        memory[k].pop("simkl_watched_at", None)

    cutoff = datetime.now() - timedelta(days=WALLPAPER_GRACE_DAYS) if WALLPAPER_GRACE_DAYS > 0 else None
    removed = 0
    for k in list(memory):
        v = memory[k]
        seen = v.get("seen") or {}
        if k in active or "Simkl" in seen or "TV selection" in seen:
            continue
        if managed_sources is not None and any(name not in managed_sources for name in seen):
            continue
        if any(name in suspect_sources for name in seen):
            continue
        if cutoff is not None:
            recent = False
            for ts in seen.values():
                try:
                    if datetime.strptime(ts, "%Y-%m-%d %H:%M") >= cutoff:
                        recent = True
                        break
                except ValueError:
                    recent = True        # unreadable timestamp: don't delete on a guess
                    break
            if recent:
                continue
        title = v.get("title", k)
        print(f"[Remove] No longer in any source: {title}")
        delete_wallpaper_files(v)
        del memory[k]
        removed += 1
    return removed


def generation_sources():
    sources = [
        ("jellyfin", "Jellyfin", get_jellyfin_library, JELLYFIN_ENABLED),
        ("simkl_history", "Simkl", get_simkl_history, SIMKL_ENABLED and SIMKL_HISTORY_ENABLED),
        ("simkl_planned", "Simkl planned", get_simkl_planned, SIMKL_ENABLED and SIMKL_PLANNED_ENABLED),
        ("trakt_history", "Trakt history", get_trakt_history, TRAKT_ENABLED and TRAKT_HISTORY_ENABLED),
        ("trakt_watchlist", "Trakt watchlist", get_trakt_watchlist, TRAKT_ENABLED and TRAKT_WATCHLIST_ENABLED),
        ("trakt_list", "Trakt list", get_trakt_list, TRAKT_ENABLED and TRAKT_LIST_ENABLED),
        ("tmdb_trending", "TMDB trending", get_tmdb_trending, TMDB_TRENDING_ENABLED),
        ("tmdb_new", "TMDB new", get_tmdb_new, TMDB_NEW_ENABLED),
    ]
    return sources


def run_generation(batch_size=None, family_only=False, source_id=None, titles=None, theme=None,
                   published=None, cancelled=None):
    memory = load_memory()
    excluded = load_excluded_titles()

    # entries created before retention existed: give them a grace period instead of expiring instantly
    for v in memory.values():
        if not v.get("seen"):
            v["seen"] = {"Legacy": _now()}

    configured_sources = generation_sources() if titles is None else []
    if source_id and source_id != "all":
        configured_sources = [entry for entry in configured_sources if entry[0] == source_id]
        if not configured_sources:
            raise ValueError(f"Unknown generation source: {source_id}")
    sources = [(name, fn) for _, name, fn, enabled in configured_sources if enabled]
    if titles is not None:
        sources = [("TV selection", lambda: titles)]
        batch_size = None
    entry_sources = {}          # (tmdb_id, is_movie) -> {source names}, insertion-ordered
    source_counts = {}
    print("\n[Sources]")
    for name, fn in sources:
        try:
            found = fn()
        except Exception as e:
            print(f"  {name:<14} ERROR: {e}")
            found = []
        print(f"  {name:<14} {len(found)} entries")
        source_counts[name] = len(found)
        for entry in found:
            entry_sources.setdefault(entry, set()).add(name)

    # an enabled source that returned nothing is treated as "fetch failed", not "library emptied"
    suspect_sources = {name for name, count in source_counts.items() if not count}
    if titles is None and source_id in (None, "all", "jellyfin"):
        refresh_jellyfin_links(memory, unavailable="Jellyfin" in suspect_sources)
    for n in sorted(suspect_sources):
        print(f"[Keep] {n} is enabled but returned 0 entries — keeping its wallpapers this run")

    # everything the sources list right now is "active"; refresh it without any network calls
    active = set()
    index = {(v.get("tmdb_id"), v.get("is_movie")): k for k, v in memory.items()}
    for entry, names in entry_sources.items():
        if entry in index:
            tag_entry(memory, index[entry], names, active)

    # Simkl titles are always processed; batch_size only limits the other sources
    simkl_entries = [e for e, n in entry_sources.items() if "Simkl" in n]
    other_entries = [e for e, n in entry_sources.items() if "Simkl" not in n]
    if batch_size:
        import random
        random.shuffle(other_entries)
        other_entries = other_entries[:batch_size]
    unique_entries = simkl_entries + other_entries

    print(f"\n[run_generation] {len(unique_entries)} entries to process "
          f"({len(simkl_entries)} Simkl + {len(other_entries)} other)\n")

    # Only replace TV-managed entries after their replacements are safely on disk.
    selected = set(titles or ())
    ready = set()

    def publish(key):
        ready.add(key)
        retired = []
        if titles is not None:
            candidates = [k for k, v in memory.items() if "TV selection" in (v.get("seen") or {})
                          and (v.get("tmdb_id"), v.get("is_movie")) not in selected]
            candidates.sort(key=lambda k: memory[k].get("last_processed", ""))
            excess = sum("TV selection" in (v.get("seen") or {}) for v in memory.values()) - len(selected)
            count = max(0, excess) if len(ready) == len(selected) else int(excess > 0)
            for k in candidates[:count]:
                retired.append(memory.pop(k))
        save_memory(memory)
        for item in retired:
            delete_wallpaper_files(item)
        if published:
            published(memory[key])

    for tmdb_id, is_movie in unique_entries:
        if cancelled and cancelled():
            break
        try:
            names = entry_sources[(tmdb_id, is_movie)]
            details = get_tmdb_details(tmdb_id, is_movie)
            title   = details["title"]

            if title in excluded:
                print(f"[Skip] Excluded: {title}")
                continue

            if not details["backdrop_path"]:
                print(f"[Skip] No backdrop: {title}")
                continue

            if titles is None and is_unreleased(details["release_date"]):
                print(f"[Skip] Unreleased: {title}")
                continue

            media_type    = "movie" if is_movie else "tv"
            imdb_id       = get_imdb_id(media_type, tmdb_id)
            certification = get_movie_certification(tmdb_id) if is_movie else get_tv_certification(tmdb_id)
            if family_only and not is_family_certification(certification):
                print(f"[Skip] Not family rated ({certification or 'unrated'}): {title}")
                continue
            ratings       = get_mdblist_ratings(imdb_id) if imdb_id else {}

            rating_count = sum(1 for k in ["imdb","letterboxd","rt_critics","tmdb","trakt"] if ratings.get(k))
            if titles is None and (not imdb_id or rating_count < 2):
                print(f"[Skip] Not enough ratings ({rating_count}/2): {title}")
                continue

            cache_key         = imdb_id or index.get((tmdb_id, is_movie)) or f"tmdb_{media_type}_{tmdb_id}"
            r_hash            = ratings_hash(ratings)
            cached            = memory.get(cache_key, {})
            hashes = dict(cached.get("theme_hashes", {}))
            if "theme_hashes" not in cached:
                hashes = dict.fromkeys(("color", "dark"), cached.get("ratings_hash"))
            filename = os.path.basename(cached.get("image_path") or "")
            variants = [("color", DIR_COLOR, VARIANT_COLOR), ("dark", DIR_DARK, VARIANT_DARK)]
            needed = [key for key, folder, enabled in variants
                      if enabled and theme in (None, key.upper()) and
                      (hashes.get(key) != r_hash or not os.path.isfile(os.path.join(folder, filename)))]
            if not needed:
                print(f"[Cache] Up to date: {title}")
                tag_entry(memory, cache_key, names, active)
                publish(cache_key)
                continue

            print(f"[Render] {title}: {', '.join(needed)}")

            runtime  = details["runtime"]
            duration = f"{runtime} min" if runtime else None

            saved_files = process_item(
                output_name   = filename if filename.endswith(".jpg") else None,
                theme         = needed[0].upper() if len(needed) == 1 else None,
                image_url     = f"{TMDB_IMG_BASE}{details['backdrop_path']}",
                title         = title,
                is_movie      = is_movie,
                genre         = details["genre"],
                year          = details["year"],
                tmdb_rating   = details["tmdb_rating"],
                tmdb_id       = tmdb_id,
                tagline       = details["tagline"],
                overview      = details["overview"],
                duration      = duration if is_movie else None,
                seasons       = details["seasons"] if not is_movie else None,
                certification = certification,
                imdb_id       = imdb_id,
                ratings       = ratings,
                director      = details.get("director"),
            )

            if not saved_files:
                print(f"[Skip] Nothing rendered (missing logo?): {title}")
                continue

            memory[cache_key] = {
                "title":          title,
                "tmdb_id":        tmdb_id,
                "is_movie":       is_movie,
                "last_processed": _now(),
                "ratings_hash":   r_hash,
                "theme_hashes":   {**hashes, **dict.fromkeys(saved_files, r_hash)},
                "ratings":        ratings,
                # fields app.py needs
                "year":           details["year"],
                "genre":          details["genre"],
                "certification":  certification,
                "deep_link":      JELLYFIN_LINKS.get((tmdb_id, is_movie), cached.get("deep_link", "")),
                "image_path":     saved_files.get("color") or saved_files.get("dark") or "",
                # retention bookkeeping (carry over what other sources already recorded)
                "seen":           dict(cached.get("seen", {})),
            }
            if cached.get("simkl_watched_at"):
                memory[cache_key]["simkl_watched_at"] = cached["simkl_watched_at"]
            tag_entry(memory, cache_key, names, active)
            publish(cache_key)
        except Exception as e:
            import traceback
            print(f"[ERROR] {tmdb_id} failed, continuing with next: {e}")
            traceback.print_exc()
            continue

    managed_sources = None if not source_id or source_id == "all" else {
        name for _, name, _, _ in configured_sources
    }
    removed = 0 if titles is not None else retire_wallpapers(memory, active, suspect_sources, managed_sources)
    save_memory(memory)
    simkl_kept = sum(1 for v in memory.values() if "Simkl" in (v.get("seen") or {}))
    print(f"\n[run_generation] Done — {len(memory)} wallpapers ({simkl_kept} from Simkl), {removed} removed")


# ─────────────────────────────────────────────
#  __main__ — direct CLI usage still works
# ─────────────────────────────────────────────

if __name__ == "__main__":
    import argparse
    parser = argparse.ArgumentParser(description="Lobbycard wallpaper generator")
    parser.add_argument("--ids",   nargs="+", type=int, help="TMDB movie IDs")
    parser.add_argument("--tvids", nargs="+", type=int, help="TMDB TV show IDs")
    args = parser.parse_args()

    if args.ids or args.tvids:
        all_entries = []
        if args.ids:   all_entries.extend([(i, True)  for i in args.ids])
        if args.tvids: all_entries.extend([(i, False) for i in args.tvids])
        print(f"\n[Manual Mode] {len(all_entries)} IDs\n")
        memory = load_memory()
        for tmdb_id, is_movie in all_entries:
            details = get_tmdb_details(tmdb_id, is_movie)
            title   = details["title"]
            media_type    = "movie" if is_movie else "tv"
            imdb_id       = get_imdb_id(media_type, tmdb_id)
            certification = get_movie_certification(tmdb_id) if is_movie else get_tv_certification(tmdb_id)
            ratings       = get_mdblist_ratings(imdb_id) if imdb_id else {}
            runtime       = details["runtime"]
            process_item(
                image_url=f"{TMDB_IMG_BASE}{details['backdrop_path']}",
                title=title, is_movie=is_movie, genre=details["genre"],
                year=details["year"], tmdb_rating=details["tmdb_rating"],
                tmdb_id=tmdb_id, tagline=details["tagline"],
                overview=details["overview"],
                duration=f"{runtime} min" if runtime else None,
                seasons=details["seasons"] if not is_movie else None,
                certification=certification, imdb_id=imdb_id,
                ratings=ratings, director=details.get("director"),
            )
        save_memory(memory)
    else:
        run_generation()
