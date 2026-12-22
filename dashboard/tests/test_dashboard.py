"""Browser smoke tests using synthetic report-schema fixtures, not measured runs.

Run with Python Playwright installed and its Chromium browser available.
Optionally set CHROMIUM_PATH to an existing Chromium executable.
"""
import json
import os
from pathlib import Path
from tempfile import TemporaryDirectory

from playwright.sync_api import sync_playwright, expect


def fixture(failed=True):
    latency = {"count": 1, "medianMs": 15.25, "p95Ms": 19}
    run = {"id": "test-run", "sessionId": "test-session", "baselineId": "base",
           "candidateId": "head", "parallelism": 4, "state": "COMPLETE",
           "durationMs": 50, "total": 1, "successful": 1, "failed": 0, "skipped": 0}
    differences = [{"category": "VALUE_CHANGED", "severity": "HIGH", "path": "/total",
                    "baseline": {"present": True, "json": "900", "truncated": False},
                    "candidate": {"present": True, "json": "990", "truncated": False}},
                   {"category": "VALUE_CHANGED", "severity": "HIGH", "path": "/message",
                    "baseline": {"present": False, "json": None, "truncated": False},
                    "candidate": {"present": True, "json": '"<img src=x onerror=alert(1)>"', "truncated": False}}]
    findings = [{"recordingId": "test", "sequence": 1, "method": "POST", "path": "/cart/price",
                 "skipReason": None, "assessment": {"highestSeverity": "HIGH",
                 "truncated": False, "comparisonFailure": False, "differences": differences}}] if failed else []
    return {"run": run, "rules": {"failAt": "HIGH"}, "passed": not failed,
            "regressedRequests": int(failed), "blockingRequests": int(failed),
            "comparisonFailures": 0, "baselineLatency": latency, "candidateLatency": latency,
            "endpoints": [{"method": "POST", "path": "/cart/price", "total": 1, "regressed": int(failed),
                           "failed": 0, "skipped": 0, "baseline": latency, "candidate": latency}],
            "findings": findings, "detailsTruncated": False}


def main():
    with TemporaryDirectory() as tmp, sync_playwright() as pw:
        kwargs = {"headless": True}
        if os.environ.get("CHROMIUM_PATH"):
            kwargs["executable_path"] = os.environ["CHROMIUM_PATH"]
        browser = pw.chromium.launch(**kwargs)
        page = browser.new_page(viewport={"width": 1440, "height": 900}, accept_downloads=True)
        errors = []
        page.on("pageerror", lambda e: errors.append(str(e)))
        page.goto((Path(__file__).resolve().parents[1] / "index.html").as_uri())
        expect(page.get_by_role("heading", name="Open a regression report")).to_be_visible()
        page.get_by_role("button", name="Explore illustrative example").click()
        expect(page.locator("#provenance")).to_contain_text("Illustrative")
        expect(page.locator("#export")).to_be_disabled()

        paths = []
        for name, data in [("clean.json", fixture(False)), ("regression.json", fixture(True))]:
            path = Path(tmp) / name
            path.write_text(json.dumps(data), encoding="utf-8")
            paths.append(path)
        page.locator("#file-input").set_input_files(paths)
        expect(page.locator("#alert")).to_contain_text("Imported 2 report(s)")
        expect(page.locator("#gate")).to_contain_text("GATE FAILED")
        expect(page.locator("#finding-list")).to_contain_text("900")
        expect(page.locator("#finding-list")).to_contain_text("990")
        expect(page.locator("#finding-list")).to_contain_text("<img src=x onerror=alert(1)>")
        assert page.locator("#finding-list img").count() == 0
        page.locator("#search").fill("not-a-path")
        expect(page.locator("#finding-list")).to_contain_text("No matching findings")
        page.locator("#search").fill("/total")
        expect(page.locator("#finding-list")).to_contain_text("900")
        page.locator("#severity").select_option("MEDIUM")
        expect(page.locator("#finding-list")).to_contain_text("No matching findings")
        page.locator("#severity").select_option("ALL")
        with page.expect_download() as result:
            page.locator("#export").click()
        assert result.value.path().read_bytes() == paths[1].read_bytes()
        page.locator("#report-select").select_option(label="clean.json")
        expect(page.locator("#gate")).to_contain_text("GATE PASSED")
        page.locator("#affected-only").check()
        expect(page.locator("#endpoint-body")).to_contain_text("No matching endpoints")
        invalid = Path(tmp) / "invalid.json"
        invalid.write_text("{}", encoding="utf-8")
        page.locator("#file-input").set_input_files(invalid)
        expect(page.locator("#alert")).to_contain_text("not a supported")
        expect(page.locator("#gate")).to_contain_text("GATE PASSED")
        page.locator("#report-select").select_option(label="regression.json")
        page.set_viewport_size({"width": 390, "height": 844})
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
        expect(page.locator("#finding-list")).to_contain_text("990")
        assert not errors, errors
        browser.close()
        print("DASHBOARD_BROWSER_TEST=PASS")


if __name__ == "__main__":
    main()
