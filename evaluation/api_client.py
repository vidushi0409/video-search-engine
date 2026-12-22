"""A small client for the Spring Boot API that logs in the way a browser does.

1. Any request gives the XSRF-TOKEN cookie (the CSRF token).
2. POST /api/auth/login with that token in the X-XSRF-TOKEN header sets the AUTH_TOKEN cookie.
3. Every later request sends both cookies, and every POST also the X-XSRF-TOKEN header.

The password is read from the environment variable VS_PASSWORD (or asked for), never from the
command line, where other programs and the shell history could see it.
"""

import getpass
import http.cookiejar
import json
import os
import urllib.error
import urllib.request


class ApiClient:
    def __init__(self, base_url: str):
        self.base_url = base_url.rstrip("/")
        self.cookies = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.cookies))

    def _cookie(self, name: str) -> str | None:
        return next((c.value for c in self.cookies if c.name == name), None)

    def request(self, method: str, path: str, body: bytes | None = None,
                content_type: str | None = None, timeout: float = 60) -> dict:
        headers = {}
        if content_type:
            headers["Content-Type"] = content_type
        if method != "GET":
            if self._cookie("XSRF-TOKEN") is None:
                self.get_quietly("/api/auth/me")            # any answer carries the token cookie
            headers["X-XSRF-TOKEN"] = self._cookie("XSRF-TOKEN") or ""
        req = urllib.request.Request(self.base_url + path, data=body, method=method, headers=headers)
        with self.opener.open(req, timeout=timeout) as response:
            text = response.read()
            return json.loads(text) if text else {}

    def get_quietly(self, path: str) -> None:
        try:
            self.opener.open(self.base_url + path, timeout=10).read()
        except urllib.error.HTTPError:
            pass                                             # 401 is expected before login

    def post_json(self, path: str, payload: dict) -> dict:
        return self.request("POST", path, json.dumps(payload).encode(), "application/json")

    def login(self, email: str, password: str | None = None) -> dict:
        if password is None:
            password = os.environ.get("VS_PASSWORD") or getpass.getpass(f"Password for {email}: ")
        return self.post_json("/api/auth/login", {"email": email, "password": password})
