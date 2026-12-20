"""Gallery and manual generation controls for the Lobbycard server."""

from flask import Blueprint, jsonify, request
import os
import json
import threading
from html import escape
from datetime import datetime
from wallpaper_engine import run_generation, DIR_COLOR, DIR_DARK, MEMORY_FILE, load_memory as get_memory, save_memory

# Prefer COLOR and fall back to DARK.
THEMES = {"COLOR": DIR_COLOR, "DARK": DIR_DARK}

app = Blueprint("gallery", __name__)

EXCLUDE_FILE  = os.path.join(os.path.dirname(os.path.abspath(__file__)), "data", "excluded.json")
_gen_running  = False
_gen_lock     = threading.Lock()

# ─────────────────────────────────────────────
#  HELPERS
# ─────────────────────────────────────────────

def get_excluded():
    if os.path.exists(EXCLUDE_FILE):
        try:
            with open(EXCLUDE_FILE, "r", encoding="utf-8") as f:
                return json.load(f)
        except Exception:
            pass
    return []

def save_excluded(excluded):
    os.makedirs(os.path.dirname(EXCLUDE_FILE), exist_ok=True)
    with open(EXCLUDE_FILE, "w", encoding="utf-8") as f:
        json.dump(excluded, f, indent=2)

def find_key(memory, key):
    """Gallery cards use the image filename as id, but memory is keyed by IMDb id.
    Accept either."""
    if key in memory:
        return key
    for k, item in memory.items():
        fname = os.path.basename(item.get("image_path", "")).rsplit(".", 1)[0]
        if fname == key:
            return k
    return None

def get_server_base():
    return request.host_url.rstrip("/")

def remove_images(item):
    fname = os.path.basename(item.get("image_path", ""))
    for directory in THEMES.values():
        path = os.path.join(directory, fname)
        if os.path.isfile(path):
            os.remove(path)

# ─────────────────────────────────────────────
#  DELETE
# ─────────────────────────────────────────────

@app.route("/api/delete/<key>", methods=["POST"])
def delete_wallpaper(key):
    memory = get_memory()
    mkey   = find_key(memory, key)
    item   = memory.get(mkey) if mkey else None
    if not item:
        return jsonify({"error": "Not found"}), 404
    remove_images(item)
    del memory[mkey]
    save_memory(memory)
    return jsonify({"success": True})

# ─────────────────────────────────────────────
#  EXCLUDE
# ─────────────────────────────────────────────

@app.route("/api/exclude/<key>", methods=["POST"])
def exclude_wallpaper(key):
    memory   = get_memory()
    mkey     = find_key(memory, key)
    item     = memory.get(mkey) if mkey else None
    if not item:
        return jsonify({"error": "Not found"}), 404
    excluded = get_excluded()
    title    = item.get("title")
    if title and title not in excluded:
        excluded.append(title)
        save_excluded(excluded)
    remove_images(item)
    del memory[mkey]
    save_memory(memory)
    return jsonify({"success": True, "excluded": title})

@app.route("/api/excluded/list")
def list_excluded():
    return jsonify(get_excluded())

@app.route("/api/excluded/clear", methods=["POST"])
def clear_excluded():
    save_excluded([])
    return jsonify({"success": True})


@app.route("/api/exclude", methods=["POST"])
def exclude_by_title():
    data = request.get_json(silent=True) or {}
    title = (data.get("title") or "").strip()
    if not title:
        return jsonify({"error": "Missing title"}), 400
    excluded = get_excluded()
    if title not in excluded:
        excluded.append(title)
        save_excluded(excluded)
    memory = get_memory()
    for key in [k for k, v in memory.items() if v.get("title") == title]:
        remove_images(memory[key])
        del memory[key]
    save_memory(memory)
    return jsonify({"success": True, "excluded": title})

# ─────────────────────────────────────────────
#  GALLERY
# ─────────────────────────────────────────────

@app.route("/")
def gallery():
    memory   = get_memory()
    excluded = get_excluded()
    base     = get_server_base()
    items    = sorted((i for i in memory.values() if i.get("image_path")),
                      key=lambda x: x.get("last_processed", x.get("generated_at", "")), reverse=True)

    cards = ""
    for item in items:
        fname     = item.get("image_path", "").split("/")[-1].replace(".jpg", "")
        img_url   = f"{base}/image/{fname}.jpg"
        tag       = "🎬" if item.get("is_movie") else "📺"
        title     = item.get("title", "")
        title_h   = escape(title)
        is_excl   = title in excluded
        excl_style = "opacity:0.4;" if is_excl else ""
        excl_label = "✓ Excluded" if is_excl else "✕ Exclude"
        excl_class = "btn-excluded" if is_excl else "btn-exclude"

        cards += f"""
        <div class="card" id="card-{fname}" style="{excl_style}">
          <img src="{img_url}" loading="lazy" onerror="this.style.display='none'">
          <div class="info">
            <span class="tag">{tag}</span>
            <strong>{title_h}</strong>
            <span>{escape(str(item.get('year','')))} · {escape(item.get('genre',''))}</span>
            <div class="actions">
              <button class="btn btn-delete" onclick="deleteCard('{fname}')">🗑 Delete</button>
              <button class="btn {excl_class}" onclick="excludeCard('{fname}')">{excl_label}</button>
            </div>
          </div>
        </div>"""

    total      = len(items)
    excl_count = len(excluded)

    return f"""<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Lobbycard</title>
<style>
  * {{ box-sizing: border-box; margin: 0; padding: 0; }}
  body {{ background: #0a0a0a; color: #eee; font-family: -apple-system, sans-serif; }}
  header {{ padding: 24px 32px; display: flex; align-items: center; justify-content: space-between;
            border-bottom: 1px solid #1e1e1e; background: #111; }}
  header h1 {{ font-size: 22px; font-weight: 600; letter-spacing: -0.5px; }}
  header span {{ color: #888; font-size: 14px; }}
  .toolbar {{ padding: 20px 32px; display: flex; gap: 12px; align-items: center; flex-wrap: wrap; }}
  .btn {{ padding: 9px 18px; border-radius: 8px; border: none; cursor: pointer;
          font-size: 13px; font-weight: 500; transition: opacity .15s; }}
  .btn:hover {{ opacity: 0.75; }}
  .btn-primary   {{ background: #3b82f6; color: white; }}
  .btn-secondary {{ background: #1e1e1e; color: #ccc; }}
  .btn-danger    {{ background: #7f1d1d; color: #fca5a5; }}
  .btn-delete    {{ background: #1e1e1e; color: #f87171; font-size: 12px; padding: 6px 12px; }}
  .btn-exclude   {{ background: #1e1e1e; color: #fbbf24; font-size: 12px; padding: 6px 12px; }}
  .btn-excluded  {{ background: #1e1e1e; color: #6b7280; font-size: 12px; padding: 6px 12px; }}
  #status {{ padding: 0 32px 12px; font-size: 13px; color: #888; min-height: 20px; }}
  .excl-bar {{ padding: 0 32px 16px; font-size: 13px; color: #6b7280; display: flex; align-items: center; gap: 12px; }}
  .grid {{ display: grid; grid-template-columns: repeat(auto-fill, minmax(340px, 1fr));
           gap: 16px; padding: 0 32px 32px; }}
  .card {{ background: #111; border-radius: 12px; overflow: hidden;
           border: 1px solid #1e1e1e; transition: transform .15s, border-color .15s; }}
  .card:hover {{ transform: translateY(-2px); border-color: #333; }}
  .card img {{ width: 100%; aspect-ratio: 16/9; object-fit: cover; display: block; background: #1a1a1a; }}
  .info {{ padding: 12px 16px; }}
  .info strong {{ display: block; font-size: 15px; margin-bottom: 4px; }}
  .info > span {{ font-size: 12px; color: #666; display: block; margin-bottom: 10px; }}
  .tag {{ float: right; font-size: 16px; }}
  .actions {{ display: flex; gap: 8px; }}
  .empty {{ grid-column: 1/-1; text-align: center; padding: 80px; color: #444; }}
  .generating {{ animation: pulse 1.5s infinite; }}
  @keyframes pulse {{ 0%,100%{{opacity:1}} 50%{{opacity:0.5}} }}
</style>
</head>
<body>
<header>
  <h1>🎟️ Lobbycard</h1>
  <span id="count">{total} wallpapers</span>
</header>
<div class="toolbar">
  <button class="btn btn-primary" onclick="triggerGen()" id="genBtn">↻ Generate New Batch</button>
  <button class="btn btn-secondary" onclick="location.reload()">⟳ Refresh</button>
</div>
<div id="status"></div>
{f'<div class="excl-bar">⊘ {excl_count} excluded titles &nbsp;<button class="btn btn-danger" onclick="clearExcluded()">Clear excluded list</button></div>' if excl_count > 0 else ''}
<div class="grid" id="grid">
  {''.join([cards]) if cards else '<div class="empty">No wallpapers yet.<br>Click Generate to start.</div>'}
</div>
<script>
async function triggerGen() {{
  const btn = document.getElementById('genBtn');
  const status = document.getElementById('status');
  btn.classList.add('generating');
  btn.textContent = '⏳ Generating...';
  status.textContent = 'Generation started — images will appear as they complete. Refresh to see them.';
  try {{
    await fetch('/api/generate', {{method:'POST'}});
  }} catch(e) {{
    status.textContent = 'Error: ' + e.message;
  }}
}}

async function deleteCard(key) {{
  if (!confirm('Delete this wallpaper?')) return;
  const r = await fetch('/api/delete/' + key, {{method:'POST'}});
  if (r.ok) document.getElementById('card-' + key)?.remove();
}}

async function excludeCard(key) {{
  if (!confirm('Exclude this title? It will never be generated again.')) return;
  const r = await fetch('/api/exclude/' + key, {{method:'POST'}});
  if (r.ok) document.getElementById('card-' + key)?.remove();
}}

async function clearExcluded() {{
  if (!confirm('Clear the excluded list? These titles can be generated again.')) return;
  await fetch('/api/excluded/clear', {{method:'POST'}});
  location.reload();
}}

setInterval(async () => {{
  try {{
    const r = await fetch('/api/status');
    const d = await r.json();
    document.getElementById('count').textContent = d.wallpapers + ' wallpapers';
    const btn = document.getElementById('genBtn');
    if (!d.generating) {{
      btn.classList.remove('generating');
      btn.textContent = '↻ Generate New Batch';
    }}
  }} catch(e) {{}}
}}, 5000);
</script>
</body>
</html>"""

# ─────────────────────────────────────────────
#  GENERATE
# ─────────────────────────────────────────────

LAST_RUN_FILE = os.path.join(os.path.dirname(MEMORY_FILE), "last_run.json")


def get_last_run():
    try:
        with open(LAST_RUN_FILE, "r", encoding="utf-8") as f:
            return datetime.fromtimestamp(json.load(f)["last_run"])
    except Exception:
        return None


def _record_last_run():
    try:
        os.makedirs(os.path.dirname(LAST_RUN_FILE), exist_ok=True)
        with open(LAST_RUN_FILE, "w", encoding="utf-8") as f:
            json.dump({"last_run": datetime.now().timestamp()}, f)
    except OSError as e:
        print(f"[Schedule] Could not save last run time: {e}")


def _run_generation(family_only=False):
    global _gen_running
    _gen_running = True
    try:
        batch = int(os.getenv("BATCH_SIZE", 20))
        run_generation(batch_size=batch, family_only=family_only)
    except Exception:
        import traceback
        traceback.print_exc()
    finally:
        _record_last_run()      # also on failure, so a broken run can't retry every minute
        _gen_running = False


def start_generation(family_only=False):
    """Start one manual batch, unless another batch is running."""
    global _gen_running
    with _gen_lock:
        if _gen_running:
            return False
        _gen_running = True   # set before the thread starts so two triggers can't both start one
        threading.Thread(target=_run_generation, args=(family_only,), daemon=True).start()
        return True


@app.route("/api/generate", methods=["POST"])
def trigger_generate():
    body = request.get_json(silent=True) or {}
    if not start_generation(bool(body.get("family"))):
        return jsonify({"message": "Already running"}), 202
    return jsonify({"message": "Generation started"}), 202


@app.route("/api/status")
def api_status():
    memory = get_memory()
    return jsonify({
        "wallpapers": len(memory),
        "generating": _gen_running,
        "last_run":   (lambda d: d.strftime("%Y-%m-%d %H:%M") if d else None)(get_last_run()),
        "next_run":   None,
    })

