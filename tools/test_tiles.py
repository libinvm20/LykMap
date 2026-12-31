"""Optional browser regression check. Requires playwright and Chromium, no game files."""
import os
import struct
import zlib
from pathlib import Path
from urllib.parse import urlsplit

from playwright.sync_api import sync_playwright

WEB = Path(__file__).resolve().parents[1] / "src/main/resources/web"
DETAIL = "/tiles/overworld/16/30/51.png"
OVERVIEW = "/tiles/overworld/1/3.png"


def solid(red):
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    header = struct.pack(">IIBBBBB", 256, 256, 8, 2, 0, 0, 0)
    rows = (b"\0" + bytes([red, 50, 80]) * 256) * 256
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header)
            + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b""))


def check(browser, mobile):
    page = browser.new_page(viewport={"width": 360 if mobile else 1280, "height": 720},
                            device_scale_factor=2 if mobile else 1, is_mobile=mobile, has_touch=mobile)
    errors, paths = [], []
    page.on("pageerror", lambda e: errors.append(str(e)))
    page.add_init_script("window.EventSource = class {constructor() { window.stream = this } }")
    state = {"title": "Test", "status": "live", "players": [], "markers": [], "branding": 0,
             "dayTime": 0, "weather": "clear", "changes": {"revision": 0, "tiles": []},
             "rendering": {"status": "ready", "max": 16, "levels": True, "version": "first"}}
    red = 140

    def respond(route):
        path = urlsplit(route.request.url).path
        paths.append(path)
        if path in ["/", "/app.js", "/style.css", "/logo", "/favicon"]:
            name = {"/": "index.html", "/logo": "logo.svg", "/favicon": "logo.svg"}.get(path, path[1:])
            route.fulfill(path=WEB / name)
        elif path == DETAIL and paths.count(DETAIL) == 1:
            route.fulfill(status=202, headers={"Retry-After": "1"})
        elif path in (DETAIL, OVERVIEW):
            route.fulfill(content_type="image/png", body=solid(red if path == DETAIL else 70))
        elif path.startswith("/tiles/") and path.endswith(".png"):
            route.fulfill(status=204)
        else:
            errors.append("Unexpected request " + path)
            route.abort()

    def publish():
        page.evaluate("s => window.stream.onmessage({data: JSON.stringify(s)})", state)

    def expect_pixel(value):
        page.wait_for_function("""r => {
          const c = document.getElementById('terrain');
          return c.getContext('2d').getImageData(c.width/2, c.height/2, 1, 1).data[0] === r;
        }""", arg=value, timeout=8000)

    page.route("**/*", respond)
    page.goto("http://lykmap.test/#world=overworld&x=489&z=826&zoom=27")
    publish()
    expect_pixel(70)
    expect_pixel(red)
    red = 180
    state["changes"] = {"revision": 1, "tiles": ["overworld/1/3"]}
    publish()
    expect_pixel(red)
    # A configuration reload can temporarily report an in-progress pack load.
    # Keeping the same pixel style (e.g. a new disk limit) must reuse the detail tile.
    detail_requests = paths.count(DETAIL)
    ready = state["rendering"]
    state["rendering"] = {"status": "loading", "max": 1, "levels": True, "version": ""}
    publish()
    expect_pixel(70)
    state["rendering"] = ready
    publish()
    expect_pixel(red)
    assert paths.count(DETAIL) == detail_requests
    red = 210
    state["rendering"]["version"] = "second"
    publish()
    expect_pixel(red)
    page.locator("#layerButton").click()
    page.locator("#detail").uncheck()
    expect_pixel(70)
    page.locator("#detail").check()
    expect_pixel(red)
    assert not errors, errors
    page.close()


if __name__ == "__main__":
    with sync_playwright() as playwright:
        chromium = playwright.chromium.launch(executable_path=os.getenv("CHROMIUM"))
        for touch in (True, False):
            check(chromium, touch)
        chromium.close()
        print("Server tile checks passed on mobile and desktop.")
