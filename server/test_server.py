"""Offline regression tests. Run from server/ with python -m unittest."""
import json
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

import app
import gallery
import wallpaper_engine as engine


class ServerTests(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root = Path(tmp.name)
        self.themes = {name: str(root / name) for name in ("COLOR", "DARK")}
        for directory in self.themes.values():
            Path(directory).mkdir()
        for mod, attr, value in (
            (gallery, "THEMES", self.themes),
            (gallery, "EXCLUDE_FILE", str(root / "excluded.json")),
            (gallery, "JOB_FILE", str(root / "tv_job.json")),
            (gallery, "LAST_RUN_FILE", str(root / "last_run.json")),
            (engine, "DIR_COLOR", self.themes["COLOR"]),
            (engine, "DIR_DARK", self.themes["DARK"]),
            (engine, "MEMORY_FILE", str(root / "memory.json")),
            (engine, "DATA_DIR", str(root)),
            (engine, "JELLYFIN_LINKS", {}),
        ):
            override = patch.object(mod, attr, value)
            override.start()
            self.addCleanup(override.stop)
        self.client = app.app.test_client()

    def test_server_source_list_and_generation_selection(self):
        configured = [("tmdb_trending", "TMDB trending", engine.get_tmdb_trending, True)]
        with patch.object(gallery, "generation_sources", return_value=configured):
            sources = self.client.get("/api/sources")
            self.assertEqual(sources.status_code, 200)
            self.assertEqual(sources.get_json(), [
                {"id": "all", "label": "All enabled"},
                {"id": "tmdb_trending", "label": "TMDB trending"},
            ])
            with patch.object(gallery, "start_generation", return_value=True) as start:
                response = self.client.post("/api/generate", json={"source": "tmdb_trending"})
            self.assertEqual(response.status_code, 202)
            start.assert_called_once_with(False, "tmdb_trending")
            self.assertEqual(self.client.post("/api/generate", json={"source": "unknown"}).status_code, 400)

    def test_job_progress_replay_and_cancel(self):
        self.assertEqual(self.client.post("/api/generate").status_code, 404)
        self.assertIn(b"Regenerate last batch", self.client.get("/").data)
        with patch.object(gallery.threading, "Thread") as thread:
            body = dict(titles=["movie/1", "tv/3"], theme="DARK", label="TMDB Popular")
            job_id = self.client.post("/api/render", json=body).get_json()["id"]
            def render(**kwargs):
                kwargs["published"](dict(tmdb_id=1, is_movie=True))
                job = self.client.get("/api/status").get_json()["job"]
                self.assertEqual((job["ready"], job["state"]), (["movie/1"], "running"))
                self.assertEqual(self.client.post("/api/cancel?id=wrong").status_code, 409)
                self.assertEqual(self.client.post("/api/cancel?id=" + job_id).status_code, 202)
                self.assertTrue(kwargs["cancelled"]())
            with patch.object(gallery, "run_generation", side_effect=render):
                gallery._run_generation(*thread.call_args.kwargs["args"])
            self.assertEqual(gallery.last_job()["state"], "cancelled")
            with patch.object(gallery, "start_generation", return_value="new") as start:
                self.assertEqual(self.client.post("/api/generate").status_code, 202)
                start.assert_called_once_with(False, titles=[(1, True), (3, False)], theme="DARK", label="TMDB Popular")
        gallery._cancel.clear()

    def test_rolling_cleanup_only_after_success(self):
        memory = {}
        for n in (1, 2):
            memory[str(n)] = dict(tmdb_id=n, is_movie=True, image_path=f"{n}.jpg",
                                  seen={"TV selection": "old"}, title=str(n))
            Path(engine.DIR_COLOR, f"{n}.jpg").write_bytes(b"jpeg")
        engine.save_memory(memory)
        details = dict(title="New", backdrop_path="/test", release_date="", runtime=90,
                       genre="", year="2026", tmdb_rating=7, tagline="", overview="")
        def render(**kwargs):
            self.assertTrue(Path(engine.DIR_COLOR, "1.jpg").exists())
            Path(engine.DIR_COLOR, "3.jpg").write_bytes(b"new")
            return {"color": "3.jpg"}
        with patch.object(engine, "get_tmdb_details", return_value=details), \
             patch.object(engine, "get_imdb_id", return_value="3"), \
             patch.object(engine, "get_movie_certification", return_value="PG"), \
             patch.object(engine, "get_mdblist_ratings", return_value={}), \
             patch.object(engine, "process_item", return_value={}) as process:
            engine.run_generation(titles=[(3, True)], theme="COLOR")
            self.assertEqual(set(engine.load_memory()), {"1", "2"})
            process.side_effect = render
            engine.run_generation(titles=[(3, True)], theme="COLOR")
        self.assertEqual(set(engine.load_memory()), {"3"})
        self.assertEqual(list(Path(engine.DIR_COLOR).glob("*.jpg")), [Path(engine.DIR_COLOR, "3.jpg")])

    def test_tv_selection_is_explicit_and_typed(self):
        with patch.object(gallery, "start_generation", return_value=True) as start:
            for invalid in [[], ["tv/0"], ["movie/1"] * 101, ["movie/1", "bad"], [42]]:
                self.assertEqual(self.client.post("/api/render", json={"titles": invalid}).status_code, 400)
            start.assert_not_called()
            body = {"titles": ["movie/42", "tv/42", "movie/42"], "family": True, "theme": "COLOR"}
            self.assertEqual(self.client.post("/api/render", json={**body, "theme": "other"}).status_code, 400)
            self.assertEqual(self.client.post("/api/render", json=body).status_code, 202)
            start.assert_called_once_with(True, titles=[(42, True), (42, False)], theme="COLOR", label="TV selection")
            start.return_value = False
            self.assertEqual(self.client.post("/api/render", json=body).status_code, 409)
        engine.save_memory({"film": dict(title="Film", image_path="film.jpg", tmdb_id=42, is_movie=True)})
        Path(self.themes["COLOR"], "film.jpg").write_bytes(b"color")
        endpoint = "/api/wallpaper/status"
        self.assertEqual(self.client.post(endpoint, json={"titles": []}).status_code, 400)
        self.assertEqual(self.client.post(endpoint, json={"titles": ["tv/42"]}).status_code, 404)
        self.assertEqual(self.client.post(endpoint, json={"titles": ["movie/42"]}).get_json()["path"], "movie/42")

    def test_artwork_selection_validates_paths_and_limits(self):
        self.assertTrue(self.client.get("/api/status").get_json()["supportsMultipleBackdrops"])
        self.assertEqual(gallery.tv_titles({"titles": ["tv/7/still.jpg", "tv/7/still.jpg"]}),
                         [(7, False, "/still.jpg")])
        for paths in (["movie/2/../bad.jpg"], ["movie/2/https://other.example/a.jpg"],
                      ["movie/2/file.jpg?x"], ["movie/2", "movie/2/file.jpg"],
                      [f"movie/2/{i}.jpg" for i in range(6)]):
            self.assertEqual(self.client.post("/api/render", json={"titles": paths}).status_code, 400)

    def test_focused_render_returns_jpeg_without_changing_batch(self):
        from io import BytesIO
        from PIL import Image
        url = "/api/render/focus"
        body = dict(titles=["movie/42"], theme="DARK", family=True, look={"artworkOnly": True})
        gallery.save_job({"id": "original", "state": "complete", "titles": [[7, False]]})
        engine.save_memory({"existing": {"title": "Keep"}})
        original = gallery.last_job()
        data = dict(title="Sample", backdrop_path="/first.jpg", release_date="2020-01-01",
                    images={"backdrops": [
                        dict(file_path="/first.jpg", iso_639_1="en", width=3840, height=2160),
                        dict(file_path="/clean.jpg", iso_639_1=None, width=1280, height=720),
                    ]})
        backdrop = BytesIO()
        Image.new("RGB", (320, 180), "blue").save(backdrop, "JPEG")
        with patch.object(engine, "fetch_json", return_value=data), \
             patch.object(engine, "get_director", return_value=""), \
             patch.object(engine, "get_imdb_id", return_value="tt42"), \
             patch.object(engine, "get_movie_certification", return_value="PG") as cert, \
             patch.object(engine.requests, "get") as download, \
             patch.object(engine, "save_memory") as save:
            download.return_value.status_code = 200
            download.return_value.content = backdrop.getvalue()
            response = self.client.post(url, json=body)
            self.assertEqual(response.status_code, 200)
            self.assertEqual(response.mimetype, "image/jpeg")
            self.assertIn("no-store", response.headers["Cache-Control"])
            with Image.open(BytesIO(response.data)) as image:
                self.assertEqual(image.size, (3840, 2160))
            cert.return_value = "R"
            self.assertEqual(self.client.post(url, json=body).status_code, 404)
            gallery.save_excluded(["Sample"])
            self.assertEqual(self.client.post(url, json={**body, "family": False}).status_code, 404)
            download.assert_called_once()
            self.assertTrue(download.call_args.args[0].endswith("/clean.jpg"))
            save.assert_not_called()
        self.assertEqual(gallery.last_job(), original)
        self.assertEqual(engine.load_memory(), {"existing": {"title": "Keep"}})
        for folder in self.themes.values():
            self.assertEqual(list(Path(folder).iterdir()), [])

    def test_focus_rejects_batches_and_yields_to_existing_jobs(self):
        url = "/api/render/focus"
        body = dict(titles=["tv/42"], theme="COLOR")
        for changes in ({"titles": ["tv/42", "movie/7"]}, {"titles": ["tv/42/first.jpg"]},
                        {"family": "no"}, {"theme": None}, {"localDay": "invalid"}):
            self.assertEqual(self.client.post(url, json={**body, **changes}).status_code, 400)
        with patch.object(gallery, "_gen_running", True):
            self.assertEqual(self.client.post(url, json=body).status_code, 409)
        with patch.object(gallery, "_focus_running", True):
            self.assertEqual(self.client.post(url, json=body).status_code, 409)
            self.assertEqual(self.client.post("/api/render", json=body).status_code, 409)
        with patch.object(gallery, "run_generation", return_value=None):
            self.assertEqual(self.client.post(url, json=body).status_code, 404)
            self.assertFalse(gallery._focus_running)

    def test_multiple_backdrops_render_import_replay_and_exclude(self):
        paths = ["movie/42/first.jpg", "movie/42/second.jpg"]
        body = dict(titles=paths, theme="COLOR", look={"artworkOnly": True})
        endpoint = "/api/wallpaper/status?batch=1&theme=COLOR"
        data = dict(title="Sample", backdrop_path="/first.jpg", release_date="2020-01-01",
                    images={"backdrops": [{"file_path": "/second.jpg"}]})
        def render(**kwargs):
            path = Path(engine.DIR_COLOR, kwargs["output_name"])
            path.write_text(kwargs["image_url"])
            return {"color": str(path)}

        with patch.object(gallery.threading, "Thread") as thread, \
             patch.object(engine, "fetch_json", return_value=data) as fetch, \
             patch.object(engine, "get_director", return_value=""), \
             patch.object(engine, "get_imdb_id", return_value="tt42"), \
             patch.object(engine, "get_movie_certification", return_value="PG"), \
             patch.object(engine, "process_item", side_effect=render) as process:
            self.assertEqual(self.client.post("/api/render", json=body).status_code, 202)
            gallery._run_generation(*thread.call_args.kwargs["args"])
            job = self.client.get("/api/status").get_json()["job"]
            self.assertEqual((job["state"], job["ready"], job["total"]), ("complete", paths, 2))
            fetch.assert_called_once()
            self.assertIn("images", fetch.call_args.args[1]["append_to_response"])
            cards = self.client.post(endpoint, json=body).get_json()["cards"]
            self.assertCountEqual([c["path"] for c in cards], paths)
            self.assertEqual(len({c["imageUrl"] for c in cards}), 2)
            self.assertEqual(len(list(Path(engine.DIR_COLOR).glob("*.jpg"))), 2)
            for card in cards:
                response = self.client.post(endpoint, json={"titles": [card["path"]]})
                self.assertEqual(response.get_json()["cards"], [card])
            self.assertEqual(self.client.post("/api/generate").status_code, 202)
            gallery._run_generation(*thread.call_args.kwargs["args"])
            self.assertEqual(process.call_count, 2)
            engine.run_generation(titles=[(42, True, "/unlisted.jpg")], theme="COLOR", look=body["look"])
            self.assertEqual(process.call_count, 2)
            self.assertEqual(len(engine.load_memory()), 2)
            key = next(iter(engine.load_memory()))
            self.assertEqual(self.client.post(f"/api/exclude/{key}").status_code, 200)
            self.assertEqual(engine.load_memory(), {})
            self.assertFalse(list(Path(engine.DIR_COLOR).glob("*.jpg")))

    def test_batch_returns_both_selected_titles_only_in_requested_theme(self):
        memory = {}
        for n in (1, 2, 3):
            memory[str(n)] = dict(title=str(n), image_path=f"{n}.jpg", tmdb_id=n, is_movie=True)
            Path(self.themes["COLOR"], f"{n}.jpg").write_bytes(b"color")
        engine.save_memory(memory)
        endpoint = "/api/wallpaper/status?batch=1&theme="
        body = {"titles": ["movie/1", "movie/2"]}
        cards = self.client.post(endpoint + "COLOR", json=body).get_json()["cards"]
        self.assertCountEqual([card["path"] for card in cards], body["titles"])
        self.assertEqual(self.client.post(endpoint + "DARK", json=body).status_code, 404)

    def test_tv_render_skips_server_feeds_and_keeps_gallery(self):
        engine.save_memory({"old": dict(title="Old", tmdb_id=1, is_movie=True)})
        with patch.object(engine, "generation_sources") as feeds, \
                patch.object(engine, "get_tmdb_details", return_value={"title": "Test", "backdrop_path": ""}) as details:
            engine.run_generation(titles=[(42, False)])
            feeds.assert_not_called()
            details.assert_called_once_with(42, False, engine.looks.load_look()["availability"])
        self.assertIn("old", engine.load_memory())

    def test_wallpaper_status_filters_by_selected_server_source(self):
        engine.save_memory({
            "trending": dict(title="Trending Film", image_path="Trending Film.jpg", is_movie=True,
                             seen={"TMDB trending": "2026-12-20 12:00"}),
            "jellyfin": dict(title="Library Film", image_path="Library Film.jpg", is_movie=True,
                             seen={"Jellyfin": "2026-12-20 12:00"}),
        })
        Path(self.themes["COLOR"], "Trending Film.jpg").write_bytes(b"color")
        Path(self.themes["COLOR"], "Library Film.jpg").write_bytes(b"color")
        configured = [
            ("tmdb_trending", "TMDB trending", engine.get_tmdb_trending, True),
            ("jellyfin", "Jellyfin", engine.get_jellyfin_library, True),
        ]
        with patch.object(gallery, "generation_sources", return_value=configured):
            response = self.client.get("/api/wallpaper/status?theme=COLOR&source=tmdb_trending")
            self.assertEqual(response.status_code, 200)
            self.assertEqual(response.get_json()["title"], "Trending Film")
            self.assertEqual(
                self.client.get("/api/wallpaper/status?source=not-enabled").status_code, 400)

    @patch("requests.get")
    def test_watchlist_without_history(self, get):
        get.return_value.status_code = 200
        get.return_value.json.side_effect = [[{kind: {"ids": {"tmdb": 42}}}] * 2 for kind in ("movie", "show")]
        with patch.multiple(engine, TRAKT_ENABLED=True, TRAKT_CLIENT_ID="sample",
                            TRAKT_USERNAME="test", TRAKT_HISTORY_ENABLED=False, TRAKT_WATCHLIST_ENABLED=True):
            self.assertEqual(engine.get_trakt_history(), [])
            self.assertEqual(set(engine.get_trakt_watchlist()), {(42, True), (42, False)})
        self.assertTrue(get.call_args.args[0].endswith("/watchlist/shows"))
        self.assertNotIn("start_at", get.call_args.kwargs["params"])

    @patch("requests.get")
    def test_planned_is_not_watched(self, get):
        get.return_value.status_code = 200
        get.return_value.json.side_effect = [{"all": "first"}, {"shows": [
            {"status": "plantowatch", "added_to_watchlist_at": "2000-01-01", "show": {"ids": {"simkl": 3, "tmdb": "12"}}},
            {"status": "completed", "show": {"ids": {"simkl": 4, "tmdb": 42}}}]},
            {"all": "first"}, {"all": "next", "tv_shows": {"removed_from_list": "today"}}, {}, {}]
        with patch.multiple(engine, SIMKL_ENABLED=True, SIMKL_CLIENT_ID="sample", SIMKL_INCLUDE_ANIME=False,
                            SIMKL_PLANNED_ENABLED=True, SIMKL_WATCHED_AT={}, SIMKL_ACCESS_TOKEN="test",
                            SIMKL_TOKEN_FILE=str(Path(engine.DATA_DIR) / "missing")):
            self.assertEqual(engine.get_simkl_planned(), [(12, False)])
            self.assertEqual(engine.SIMKL_WATCHED_AT, {})
            self.assertNotIn("date_from", get.call_args.kwargs["params"])
            self.assertEqual(engine.get_simkl_planned(), [(12, False)])
            self.assertEqual(get.call_count, 3)
            self.assertEqual(engine.get_simkl_planned(), [])
            self.assertEqual(get.call_args_list[-2].kwargs["params"]["date_from"], "first")
            self.assertEqual(get.call_args.kwargs["params"]["extended"], "simkl_ids_only")

    @patch("requests.get")
    def test_tmdb_credentials(self, get):
        get.return_value.status_code = 200
        for token in ("sample-token", None):
            with patch.multiple(engine, TMDB_BEARER_TOKEN=token, TMDB_API_KEY="sample-key"):
                engine.tmdb_get("https://example.invalid", {"external_source": "imdb_id"})
                kwargs = get.call_args.kwargs
                self.assertEqual("Authorization" in kwargs["headers"], bool(token))
                self.assertEqual("api_key" in kwargs["params"], not token)
                self.assertEqual(kwargs["params"]["external_source"], "imdb_id")

    @patch("requests.get")
    def test_jellyfin_cache(self, get):
        get.return_value.status_code = 200
        get.return_value.json.return_value = {"Items": [
            {"ProviderIds": {"Tmdb": "1"}, "Type": "Movie", "Id": "film"},
            {"ProviderIds": {"Tmdb": "1"}, "Type": "Series", "Id": "series"},
            {"ProviderIds": {"Tmdb": "2"}, "Type": "Movie"},
        ]}
        memory = {}
        with patch.multiple(engine, JELLYFIN_ENABLED=True, JELLYFIN_USER_ID="test",
                            JELLYFIN_URL="https://example.invalid", JELLYFIN_API_KEY="test"):
            for entry in engine.get_jellyfin_library():
                memory[entry] = dict(tmdb_id=entry[0], is_movie=entry[1])
            engine.refresh_jellyfin_links(memory, unavailable=False)
            self.assertEqual(memory[1, True]["deep_link"], "jellyfin://items/film")
            self.assertEqual(memory[1, False]["deep_link"], "jellyfin://items/series")
            self.assertEqual(memory[2, True]["deep_link"], "")
            engine.JELLYFIN_LINKS.clear()
            engine.refresh_jellyfin_links(memory, unavailable=True)
            self.assertEqual(memory[1, True]["deep_link"], "jellyfin://items/film")
        with patch.object(engine, "JELLYFIN_ENABLED", False):
            engine.refresh_jellyfin_links(memory, unavailable=False)
            self.assertFalse(any(item["deep_link"] for item in memory.values()))

    def test_family_filter_and_exclude_by_title(self):
        engine.save_memory({
            "family": dict(title="Family Film", image_path="Family Film.jpg", is_movie=True,
                           certification="PG", year="2026", genre="Family"),
            "grown": dict(title="Grown Film", image_path="Grown Film.jpg", is_movie=True,
                          certification="R", year="2026", genre="Thriller"),
        })
        for title in ("Family Film", "Grown Film"):
            Path(self.themes["DARK"], title + ".jpg").write_bytes(b"dark")
        endpoint = "/api/wallpaper/status?theme=DARK"
        self.assertEqual(self.client.get(endpoint + "&family=1").get_json()["title"], "Family Film")
        self.assertEqual(self.client.get(endpoint + "&family=1").get_json()["certification"], "PG")
        self.assertEqual(self.client.post("/api/exclude", json={"title": "Family Film"}).status_code, 200)
        self.assertEqual(self.client.get(endpoint + "&family=1").status_code, 404)
        self.assertEqual(self.client.get(endpoint).get_json()["title"], "Grown Film")
        self.assertIn("Family Film", json.loads(
            (Path(engine.DATA_DIR) / "excluded.json").read_text(encoding="utf-8")))

    def test_restore_one_title_is_idempotent_and_keeps_other_exclusions(self):
        gallery.save_excluded(["Restore me", "Keep excluded"])
        for _ in range(2):
            response = self.client.post("/api/excluded/restore", json={"title": "Restore me"})
            self.assertEqual(response.status_code, 200)
        self.assertEqual(gallery.get_excluded(), ["Keep excluded"])
        self.assertEqual(self.client.post("/api/excluded/restore", json={"title": []}).status_code, 400)
        with patch.object(gallery, "_focus_running", True):
            self.assertEqual(self.client.post("/api/excluded/restore",
                                              json={"title": "Keep excluded"}).status_code, 409)
        self.assertEqual(gallery.get_excluded(), ["Keep excluded"])

    def test_excluded_titles_and_family_certifications(self):
        (Path(engine.DATA_DIR) / "excluded.json").write_text(json.dumps(["Blocked"]), encoding="utf-8")
        self.assertEqual(engine.load_excluded_titles(), {"Blocked"})
        for cert in ("G", "pg", "TV-Y", "TV-Y7", "TV-G", "TV-PG"):
            self.assertTrue(engine.is_family_certification(cert))
        for cert in ("R", "TV-MA", "PG-13", None, ""):
            self.assertFalse(engine.is_family_certification(cert))

    def test_wallpaper(self):
        endpoint = "/api/wallpaper/status"
        self.assertEqual(self.client.get(endpoint).status_code, 503)
        engine.save_memory({"id": dict(title="Demo", image_path="Demo.jpg", is_movie=True,
                                       certification="PG", year="2026", genre="Drama, Crime",
                                       deep_link="jellyfin://items/film")})
        Path(self.themes["DARK"], "Demo.jpg").write_bytes(b"dark")
        for query in ("theme=COLOR", "age=R", "layout=series", "year=2025", "genre=Art"):
            self.assertEqual(self.client.get(endpoint + "?" + query).status_code, 404)
        self.assertEqual(self.client.get(endpoint + "?theme=other").status_code, 400)
        for query in ("", "?theme=dark&age=PG&layout=movies&genre=crime&year=2026"):
            data = self.client.get(endpoint + query).get_json()
            self.assertEqual(data["actionUrl"], "jellyfin://items/film")
            with self.client.get(data["imageUrl"]) as image:
                self.assertEqual(image.data, b"dark")
        self.assertEqual(self.client.post("/api/exclude/id").status_code, 200)
        self.assertEqual(self.client.get("/image/Demo.jpg").status_code, 404)
