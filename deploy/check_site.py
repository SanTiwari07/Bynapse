"""Run a fresh browser against the public site or the staged files without a server."""
import argparse
import hashlib
import mimetypes
from pathlib import Path
from urllib.parse import urlsplit

import requests
from playwright.sync_api import expect, sync_playwright

OUTPUT = Path(__file__).resolve().parents[1] / "build/deploy"
BASE = "https://bynapse.test/"


def mock_files(route):
    name = urlsplit(route.request.url).path[1:] or "index.html"
    if name not in {"index.html", "style.css", "icon.svg", "app.js", "worker.js", "buddy.js", "metro.png", "qr.png"}:
        return route.abort()
    mime = "application/javascript" if name.endswith(".js") else mimetypes.guess_type(name)[0]
    route.fulfill(path=OUTPUT / "site" / name, content_type=mime)


def verify_download(base):
    sha = hashlib.sha256()
    size = 0
    with requests.get(base + "bynapse-demo.apk", stream=True, timeout=(10, 90)) as response:
        response.raise_for_status()
        print("APK:", response.status_code, response.headers.get("Content-Type"), response.headers.get("Content-Disposition"))
        for chunk in response.iter_content(512 * 1024):
            sha.update(chunk)
            size += len(chunk)
    assert sha.digest() == hashlib.sha256((OUTPUT / "bynapse-demo.apk").read_bytes()).digest()
    assert requests.get(base + "bynapse-demo.apk.sha256", timeout=15).text.split()[0] == sha.hexdigest()
    print("Verified", size, "bytes", sha.hexdigest(), flush=True)


def check(browser, base, width, height):
    context = browser.new_context(viewport={"width": width, "height": height})
    if base == BASE:
        context.route("**/*", mock_files)
    page = context.new_page()
    errors, calls = [], []
    page.on("pageerror", lambda error: errors.append(str(error)))
    page.on("console", lambda msg: errors.append(msg.text) if msg.type == "error" else None)
    context.on("request", lambda req: calls.append(req.url))
    response = page.goto(base, wait_until="networkidle", timeout=45000)
    assert response.ok
    print("Screen", width, height, response.status, flush=True)
    page.screenshot(path=OUTPUT / f"site-{width}.png", full_page=True)
    if errors:
        print("Browser errors:", errors)
    expect(page.locator("#status")).to_have_text("On this device", timeout=12000)
    assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
    expect(page.locator(".primary")).to_have_attribute("href", "bynapse-demo.apk")
    page.locator(".links a").first.click()
    expect(page.locator("#messages")).to_contain_text("4 PM")
    # Chat must work with no connection after the JS assets arrive.
    request_count = len(calls)
    context.set_offline(True)
    page.locator("#suggest").click()
    expect(page.locator(".mine").last).to_contain_text("5 PM")
    page.locator("#suggest").click()
    expect(page.locator("#messages")).to_contain_text("5 PM, Juhu mein hai.")
    page.locator("#messages summary").last.click()
    expect(page.locator("#messages details").last).to_contain_text("4 PM")
    page.locator("#question").fill("What is 12 times 5?")
    page.locator("#question").press("Enter")
    expect(page.locator(".message").last).to_contain_text("60")
    assert len(calls) == request_count
    page.locator("[data-topic=packing]").click()
    expect(page.locator(".message").last).to_contain_text("charger")
    page.locator("#suggest").click()
    expect(page.locator(".message").last).to_contain_text("Packed")
    page.locator("#suggest").click()
    expect(page.locator(".message").last).to_contain_text("Only your charger")
    page.locator("[data-topic=private]").click()
    expect(page.locator("#messages")).to_contain_text("Saved privately")
    page.locator("#suggest").click()
    expect(page.locator("#messages")).to_contain_text("keeps it hidden")
    assert "4829" not in page.locator("body").inner_text()
    page.locator("#reset").click()
    expect(page.locator("#messages")).to_contain_text("Fresh chat")
    page.locator("#question").fill("When and where is my meeting?")
    page.locator("form button").click()
    expect(page.locator(".message").last).to_contain_text("don't know")
    assert len(calls) == request_count
    context.set_offline(False)
    assert all(url.startswith(base) and "?" not in url for url in calls)
    assert not errors, errors
    print("Chat, offline reply, evidence, arithmetic, packing, private note and reset passed", flush=True)
    context.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("url", nargs="?", default=BASE)
    parser.add_argument("--download", action="store_true")
    args = parser.parse_args()
    if args.download:
        verify_download(args.url)
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch()
        for width, height in ((1440, 900), (390, 844), (768, 1024), (320, 640)):
            check(browser, args.url, width, height)
        browser.close()
