"""Lobbycard LAN wallpaper API."""
import os
import random

from flask import Flask, abort, jsonify, request, send_file, url_for

import gallery
from wallpaper_engine import load_memory, is_family_certification

app = Flask(__name__)
app.register_blueprint(gallery.app)


def requested_theme():
    theme = request.args.get("theme", "").upper()
    if theme and theme not in gallery.THEMES:
        abort(400, description="Choose COLOR or DARK")
    return theme


def image_path(filename, theme):
    if not filename.endswith(".jpg") or os.path.basename(filename) != filename:
        return None
    for name, directory in gallery.THEMES.items():
        if not theme or name == theme:
            path = os.path.join(directory, filename)
            if os.path.isfile(path):
                return path
    return None


def available(memory, theme):
    excluded = set(gallery.get_excluded())
    for item in memory.values():
        if item.get("title") in excluded:
            continue
        filename = os.path.basename(item.get("image_path") or "")
        if image_path(filename, theme):
            yield item, filename


def genres(item):
    return [g.strip() for g in (item.get("genre") or "").split(",") if g.strip()]


def matches(item):
    if request.args.get("family", "").lower() in ("1", "true", "yes", "on") and \
            not is_family_certification(item.get("certification")):
        return False
    filters = {"genre": genres(item), "age": [item.get("certification")],
               "year": [str(item.get("year", ""))[:4]],
               "layout": ["movies" if item.get("is_movie") else "series"]}
    for key, values in filters.items():
        desired = request.args.get(key, "All").casefold()
        if desired not in ("", "all") and not any(
            value and desired == value.casefold() for value in values
        ):
            return False
    return True


def source_matches(item, source_label):
    if source_label is None:
        return True
    return source_label in (item.get("seen") or {})


@app.route("/api/wallpaper/status", methods=["GET", "POST"])
def wallpaper_status():
    theme = requested_theme()
    titles = None
    if request.method == "POST":
        titles = set(gallery.tv_titles(request.get_json(silent=True)))
        if not titles:
            return jsonify(error="Invalid TV selection"), 400
    memory = load_memory()
    if not memory:
        return jsonify(error="No wallpapers generated yet"), 503
    source_id = request.args.get("source", "all")
    sources = {row["id"]: row["label"] for row in gallery.api_sources().get_json()}
    if source_id not in sources:
        abort(400, description="Choose an enabled server source")
    source_label = None if source_id == "all" else sources[source_id]
    choices = [(item, name) for item, name in available(memory, theme)
               if matches(item) and source_matches(item, source_label)
               and (titles is None or (item.get("tmdb_id"), item.get("is_movie")) in titles)]
    if not choices:
        return jsonify(error="No matching wallpapers"), 404
    if titles is not None and request.args.get("batch") == "1":
        return jsonify(cards=[wallpaper_data(item, name, theme) for item, name in choices])
    return jsonify(wallpaper_data(*random.choice(choices), theme))


def wallpaper_data(item, filename, theme):
    return dict(
        path=("movie/" if item.get("is_movie") else "tv/") + str(item.get("tmdb_id")),
        imageUrl=url_for("serve_image", filename=filename, theme=theme or None, _external=True),
        actionUrl=item.get("deep_link") or "",
        title=item.get("title"), year=item.get("year"), genre=item.get("genre"),
        certification=item.get("certification") or "",
    )


@app.get("/api/themes/list")
def themes_list():
    return jsonify(list(gallery.THEMES))


@app.get("/api/layouts/list")
def layouts_list():
    return jsonify(["All", "movies", "series"])


@app.get("/api/genres/list")
@app.get("/api/ages/list")
@app.get("/api/year/list")
def filter_list():
    items = (item for item, _ in available(load_memory(), requested_theme()))
    if request.path == "/api/genres/list":
        values = {genre for item in items for genre in genres(item)}
    elif request.path == "/api/ages/list":
        values = {item["certification"] for item in items if item.get("certification")}
    else:
        years = {str(item.get("year", ""))[:4] for item in items}
        values = {year for year in years if year.isdigit()}
    return jsonify(["All"] + sorted(values, reverse=request.path == "/api/year/list"))


@app.get("/image/<filename>")
def serve_image(filename):
    path = image_path(filename, requested_theme())
    if not path:
        abort(404)
    return send_file(path, mimetype="image/jpeg")


if __name__ == "__main__":
    app.run(host="0.0.0.0", port=5000, debug=False)
