"""Gallery and manual generation controls for the Lobbycard server."""

from flask import Blueprint, jsonify, request
import os
import json
import re
import threading
from uuid import uuid4
from html import escape
from datetime import datetime
from wallpaper_engine import run_generation, generation_sources, DIR_COLOR, DIR_DARK, MEMORY_FILE, load_memory as get_memory, save_memory

# Prefer COLOR and fall back to DARK.
THEMES = {"COLOR": DIR_COLOR, "DARK": DIR_DARK}

app = Blueprint("gallery", __name__)

EXCLUDE_FILE  = os.path.join(os.path.dirname(os.path.abspath(__file__)), "data", "excluded.json")
_gen_running  = False
_gen_lock     = threading.Lock()
_cancel = threading.Event()
JOB_FILE = os.path.join(os.path.dirname(MEMORY_FILE), "tv_job.json")


def last_job():
    try:
        with open(JOB_FILE, encoding="utf-8") as f:
            job = json.load(f)
    except FileNotFoundError:
        return {}
    if job["state"] == "running" and not _gen_running:
        job["state"] = "interrupted"
    return job


def save_job(job):
    os.makedirs(os.path.dirname(JOB_FILE), exist_ok=True)
    with open(JOB_FILE + ".tmp", "w", encoding="utf-8") as f:
        json.dump(job, f)
    os.replace(JOB_FILE + ".tmp", JOB_FILE)


@app.before_request
def protect_catalog():
    if _gen_running and request.path.startswith(("/api/delete/", "/api/exclude")) and request.method == "POST":
        return jsonify(error="Wait for rendering to finish or cancel the job first"), 409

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
    items    = sorted((i for i in memory.values() if i.get("image_path") and any(
                      os.path.isfile(os.path.join(d, os.path.basename(i["image_path"]))) for d in THEMES.values())),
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
  <button class="btn btn-primary" onclick="triggerGen()" id="genBtn" disabled>↻ Regenerate last batch</button>
  <button class="btn btn-danger" onclick="triggerGen(true)" id="cancelBtn" hidden>Cancel generation</button>
  <button class="btn btn-secondary" onclick="location.reload()">⟳ Refresh</button>
</div>
<div id="status"></div>
{f'<div class="excl-bar">⊘ {excl_count} excluded titles &nbsp;<button class="btn btn-danger" onclick="clearExcluded()">Clear excluded list</button></div>' if excl_count > 0 else ''}
<div class="grid" id="grid">
  {''.join([cards]) if cards else '<div class="empty">Choose a list and generate on your TV to start.</div>'}
</div>
<script>
let jobId = '', revision = null;
async function triggerGen(cancel = false) {{
  const status = document.getElementById('status');
  try {{
    const r = await fetch(cancel ? '/api/cancel?id=' + jobId : '/api/generate', {{method:'POST'}});
    if (!r.ok) throw new Error((await r.json()).error);
    await update();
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

async function update() {{
  try {{
    const r = await fetch('/api/status');
    const d = await r.json();
    const job = d.job;
    jobId = job.id || '';
    document.getElementById('count').textContent = d.wallpapers + ' wallpapers · ' + (d.bytes / 1048576).toFixed(1) + ' MB';
    document.getElementById('genBtn').disabled = d.generating || !jobId;
    document.getElementById('cancelBtn').hidden = job.state !== 'running';
    document.getElementById('status').textContent = jobId ?
      [job.label, job.theme || 'Both themes', job.state, job.ready.length + '/' + job.total + ' ready'].join(' · ') :
      'Generate from the TV to save a batch here.';
    const next = jobId + ':' + (job.ready || []).length + ':' + job.state;
    if (revision !== null && revision !== next) {{
      const page = await (await fetch('/')).text();
      const grid = new DOMParser().parseFromString(page, 'text/html').getElementById('grid');
      if (grid) document.getElementById('grid').replaceWith(grid);
    }}
    revision = next;
    document.querySelectorAll('.btn-delete,.btn-exclude,.excl-bar button').forEach(b => b.disabled = d.generating);
  }} catch(e) {{ document.getElementById('status').textContent = 'Server unavailable. Retrying…'; }}
}}
update();
setInterval(update, 3000);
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


def _run_generation(family_only=False, source_id=None, titles=None, theme=None, job=None):
    global _gen_running
    _gen_running = True
    try:
        batch = int(os.getenv("BATCH_SIZE", 20))
        def published(item):
            path = ("movie/" if item["is_movie"] else "tv/") + str(item["tmdb_id"])
            job["ready"].append(path)
            save_job(job)

        run_generation(batch_size=batch, family_only=family_only, source_id=source_id, titles=titles, theme=theme,
                       published=published if job else None, cancelled=_cancel.is_set)
        if job:
            job["state"] = ("cancelled" if _cancel.is_set else
                            "complete" if len(job["ready"]) == len(titles) else
                            "partial" if job["ready"] else "failed")
    except Exception:
        if job:
            job["state"] = "failed"
        import traceback
        traceback.print_exc()
    finally:
        try:
            if job:
                save_job(job)
            _record_last_run()
        finally:
            _gen_running = False


def start_generation(family_only=False, source_id=None, titles=None, theme=None, label="TV selection"):
    """Start one manual batch, unless another batch is running."""
    global _gen_running
    with _gen_lock:
        if _gen_running:
            return False
        job = None
        _cancel.clear()
        if titles:
            job = dict(id=uuid4().hex, state="running", label=label, theme=theme, family=family_only,
                       titles=titles, ready=[])
        _gen_running = True
        try:
            if job:
                save_job(job)
            threading.Thread(target=_run_generation, args=(family_only, source_id, titles, theme, job),
                             daemon=True).start()
        except Exception:
            _gen_running = False
            raise
        return job["id"] if job else True


def tv_titles(body):
    paths = body.get("titles") if isinstance(body, dict) else None
    if not isinstance(paths, list) or not 1 <= len(paths) <= 100:
        return []
    entries = {}
    for path in paths:
        if not isinstance(path, str) or not re.fullmatch(r"(movie|tv)/[1-9][0-9]{0,9}", path):
            return []
        kind, number = path.split("/")
        entries[int(number), kind == "movie"] = None
    return list(entries)


@app.route("/api/render", methods=["POST"])
def render_tv():
    body = request.get_json(silent=True)
    titles = tv_titles(body)
    if not titles:
        return jsonify(error="Expected 1–100 movie or TV IDs"), 400
    theme = body.get("theme")
    if theme is not None and theme not in ("COLOR", "DARK"):
        return jsonify(error="Choose COLOR or DARK"), 400
    label = body.get("label", "TV selection")
    if not isinstance(label, str) or not 1 <= len(label) <= 120:
        return jsonify(error="Invalid source label"), 400
    job_id = start_generation(bool(body.get("family")), titles=titles, theme=theme, label=label)
    if not job_id:
        return jsonify(error="Server busy"), 409
    return jsonify(message="Rendering TV selection", id=job_id), 202


@app.route("/api/cancel", methods=["POST"])
def cancel_job():
    with _gen_lock:
        job = last_job()
        if not _gen_running or job.get("state") != "running" or request.args.get("id") != job["id"]:
            return jsonify(error="Job no longer running"), 409
        _cancel.set()
    return jsonify(message="Stopping after this title"), 202


@app.route("/api/generate", methods=["POST"])
def trigger_generate():
    body = request.get_json(silent=True) or {}
    if "source" not in body:
        job = last_job()
        if not job:
            return jsonify(error="Generate a batch on the TV first"), 404
        job_id = start_generation(job["family"], titles=[tuple(t) for t in job["titles"]],
                                  theme=job["theme"], label=job["label"])
        if not job_id:
            return jsonify(error="Server busy"), 409
        return jsonify(id=job_id), 202
    source_id = body["source"]
    available = {key for key, _, _, enabled in generation_sources() if enabled}
    if source_id != "all" and source_id not in available:
        return jsonify({"error": "Source is not enabled on this server"}), 400
    if not start_generation(bool(body.get("family")), source_id):
        return jsonify({"message": "Already running"}), 202
    return jsonify({"message": "Generation started"}), 202


@app.route("/api/sources")
def api_sources():
    return jsonify([{"id": "all", "label": "All enabled"}] + [
        {"id": source_id, "label": label}
        for source_id, label, _, enabled in generation_sources() if enabled
    ])


@app.route("/api/status")
def api_status():
    job = last_job()
    if job:
        job["total"] = len(job.pop("titles"))
    files = []
    for directory in THEMES.values():
        if os.path.isdir(directory):
            for entry in os.scandir(directory):
                try:
                    if entry.name.endswith(".jpg") and entry.is_file():
                        files.append((entry.name, entry.stat().st_size))
                except FileNotFoundError:
                    continue
    return jsonify({
        "wallpapers": len({name for name, _ in files}),
        "bytes": sum(size for _, size in files),
        "job": job,
        "generating": _gen_running,
        "last_run":   (lambda d: d.strftime("%Y-%m-%d %H:%M") if d else None)(get_last_run()),
        "next_run":   None,
    })

