"""Exercise the built H5 site in an isolated Chromium context with demo data."""
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import Thread

from playwright.sync_api import expect, sync_playwright


def check_window(page):
    def box(selector):
        element = page.locator(selector).first
        expect(element).to_be_visible()
        return element.bounding_box()

    for width, height in [(1920, 1080), (1366, 768), (390, 844), (375, 667), (1440, 900)]:
        page.set_viewport_size({"width": width, "height": height})
        w, h = (420, min(height - 40, 880)) if width >= 540 else (width, height)
        frame = dict(x=(width-w)/2, y=(height-h)/2, width=w, height=h)
        assert box("body") == frame
        assert box("uni-page") == frame
        assert page.evaluate("document.documentElement.scrollHeight") == height

    page.locator(".tour-skip").click()
    page.locator(".avatar").click()
    assert box(".study-drawer") == frame
    page.keyboard.press("Escape")
    expect(page.locator(".study-drawer")).to_have_count(0)
    page.locator(".course-entry").first.click()
    page.locator(".study-select-trigger").first.click()
    assert box(".study-select-overlay") == frame
    page.locator(".study-select-head uni-button").click()
    page.locator(".study-launcher").click()
    assert box(".assistant-backdrop") == frame
    draft = page.locator(".question-input textarea")
    draft.fill("功能需求")
    draft.press("Shift+Enter")
    expect(draft).to_have_value("功能需求\n")
    draft.press("Enter")
    expect(draft).to_have_value("")
    page.locator('[aria-label="收起课程问答"]').click()
    page.set_viewport_size({"width": 375, "height": 667})
    page.locator(".material-title").first.evaluate("el => el.textContent = 'A'.repeat(120) + '.pdf'")
    scroller = page.locator("uni-page")
    assert scroller.evaluate("el => el.scrollWidth === el.clientWidth")
    scroller.evaluate("el => el.scrollTop = el.scrollHeight")
    assert box(".study-nav")["y"] == 0
    assert box(".study-tabs")["y"] == box(".study-nav")["height"]
    assert scroller.evaluate("el => el.scrollTop > 0")
    assert page.evaluate("window.scrollY") == 0


if __name__ == "__main__":
    site = Path(__file__).resolve().parents[1] / "dist/build/h5"
    assert (site / "index.html").exists(), "Build H5 first"
    handler = partial(SimpleHTTPRequestHandler, directory=str(site))
    with ThreadingHTTPServer(("127.0.0.1", 0), handler) as server, sync_playwright() as pw:
        Thread(target=server.serve_forever, daemon=True).start()
        browser = pw.chromium.launch()
        try:
            page = browser.new_page()
            page.set_default_timeout(5000)
            origin = f"http://127.0.0.1:{server.server_port}/"
            page.route("**/*", lambda r: r.continue_() if r.request.url.startswith(origin) else r.abort())
            page.goto(origin)
            check_window(page)
            print("H5 window checks passed")
        finally:
            browser.close()
            server.shutdown()
