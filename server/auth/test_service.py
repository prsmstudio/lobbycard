import os
import unittest
from unittest.mock import patch

import service


@patch.dict(os.environ, TRAKT_CLIENT_ID="public", TRAKT_CLIENT_SECRET="test-only",
            SIMKL_CLIENT_ID="simkl-public")
class AuthTest(unittest.TestCase):
    def setUp(self):
        self.http = service.app.test_client()
        service.pending.clear()
        service.limits.clear()

    def test_pair(self):
        with patch("service.requests.post") as post, patch("service.time.monotonic", return_value=0) as clock:
            reply = post.return_value
            reply.status_code = 200
            reply.json.return_value = dict(user_code="ABCD", device_code="private", interval=5, expires_in=90)
            start = self.http.post("/v1/trakt/start", json={})
            self.assertEqual(start.headers["Cache-Control"], "no-store")
            self.assertNotIn("device_code", start.json)
            self.assertNotIn("client_secret", post.call_args.kwargs["json"])
            def poll():
                return self.http.post("/v1/trakt/poll", json={"ticket": start.json["ticket"]})
            self.assertEqual(poll().status_code, 429)
            clock.return_value = 6
            reply.status_code = 400
            self.assertEqual(poll().status_code, 202)
            clock.return_value = 12
            reply.status_code = 200
            reply.json.return_value = dict(access_token="a", refresh_token="r", expires_in=900, extra="omit")
            result = poll()
            self.assertNotIn("extra", result.json)
            self.assertEqual(result.json["access_token"], "a")
            self.assertEqual(poll().status_code, 410)
            self.assertEqual(self.http.post("/v1/trakt/refresh", json={"refresh_token": "r"}).status_code, 200)
            self.assertFalse(post.call_args.kwargs["allow_redirects"])

    def test_rejection(self):
        self.assertEqual(self.http.get("/v1/simkl").json, {"client_id": "simkl-public"})
        self.assertEqual(self.http.get("/v1/trakt").json, {"client_id": "public"})
        self.assertEqual(self.http.post("/v1/trakt/refresh", json={}).status_code, 400)
        with patch("service.requests.post") as post:
            post.return_value.status_code = 401
            self.assertEqual(self.http.post("/v1/trakt/refresh", json={"refresh_token": "bad"}).status_code, 401)
            self.assertEqual(self.http.post("/v1/trakt/poll", json={"ticket": "bad"}).status_code, 410)
            self.assertEqual(post.call_count, 1)

    def test_limit(self):
        for _ in range(30):
            self.http.get("/v1/simkl")
        self.assertEqual(self.http.get("/v1/simkl").status_code, 429)

    def test_slow_down_denial_and_expiry(self):
        with patch("service.trakt") as upstream, patch("service.time.monotonic", return_value=0) as clock:
            init = (200, dict(user_code="ABCD", device_code="private", interval=5, expires_in=60))
            upstream.side_effect = [init, (429, {}), (418, {}), init]
            def start():
                return {"ticket": self.http.post("/v1/trakt/start", json={}).json["ticket"]}
            ticket = start()
            clock.return_value = 6
            self.assertEqual(self.http.post("/v1/trakt/poll", json=ticket).json["interval"], 10)
            clock.return_value = 17
            self.assertEqual(self.http.post("/v1/trakt/poll", json=ticket).status_code, 403)
            ticket = start()
            clock.return_value = 80
            self.assertEqual(self.http.post("/v1/trakt/poll", json=ticket).status_code, 410)
            self.assertFalse(service.pending)
