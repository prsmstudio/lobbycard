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
            (engine, "MEMORY_FILE", str(root / "memory.json")),
            (engine, "DATA_DIR", str(root)),
            (engine, "JELLYFIN_LINKS", {}),
        ):
            override = patch.object(mod, attr, value)
            override.start()
            self.addCleanup(override.stop)
        self.client = app.app.test_client()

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
