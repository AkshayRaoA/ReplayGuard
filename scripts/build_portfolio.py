"""Build a public static portfolio, copying only an explicit allowlist of assets."""
from __future__ import annotations

import argparse
import shutil
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parents[1]
ASSETS = {
    "portfolio/index.html": "index.html",
    "portfolio/styles.css": "styles.css",
    "dashboard/index.html": "explorer/index.html",
    "dashboard/styles.css": "explorer/styles.css",
    "dashboard/app.js": "explorer/app.js",
}


# A real, manually reviewed recording is optional. Never publish arbitrary files.
VIDEO_SOURCE = "portfolio/media/pr-failure.mp4"
VIDEO_DESTINATION = "media/pr-failure.mp4"
MAX_VIDEO_BYTES = 50 * 1024 * 1024
VIDEO_START = "<!-- CI_VIDEO_START -->"
VIDEO_END = "<!-- CI_VIDEO_END -->"
VIDEO_HTML = """<video controls preload="metadata" playsinline aria-label="Recording of the real GitHub pull request regression check">
      <source src="media/pr-failure.mp4" type="video/mp4">
      Your browser does not support embedded video.
    </video>
    <div class="ci-proof-details">
      <h3>Inspect the actual pull request</h3>
      <p>The API regression check failed and the automated PR summary reported 14 successful replay pairs and one blocking request.</p>
      <a class="primary" href="https://github.com/AkshayRaoA/ReplayGuard/pull/1">Open failing pull request ↗</a>
    </div>"""


class Links(HTMLParser):
    def __init__(self):
        super().__init__()
        self.links = []

    def handle_starttag(self, tag, attrs):
        for key, value in attrs:
            if key in {"href", "src"} and value:
                self.links.append(value)


def build(output: Path):
    output = output.resolve()
    if output.exists():
        raise FileExistsError(f"Output already exists: {output}")
    for source in ASSETS:
        if not (ROOT / source).is_file():
            raise FileNotFoundError(source)
    assets = dict(ASSETS)
    video = ROOT / VIDEO_SOURCE
    if video.exists():
        if (not video.is_file() or video.is_symlink()
                or not video.resolve().is_relative_to(ROOT)
                or not 0 < video.stat().st_size <= MAX_VIDEO_BYTES):
            raise ValueError("Expected a regular MP4 recording, at most 50 MiB")
        with video.open("rb") as stream:
            if stream.read(12)[4:8] != b"ftyp":
                raise ValueError("Expected MP4 file with an ftyp box")
        assets[VIDEO_SOURCE] = VIDEO_DESTINATION
    output.mkdir(parents=True)
    for source, destination in assets.items():
        target = output / destination
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(ROOT / source, target)

    landing = output / "index.html"
    html = landing.read_text(encoding="utf-8")
    if html.count(VIDEO_START) != 1 or html.count(VIDEO_END) != 1:
        raise RuntimeError("Missing or duplicate CI video markers")
    start = html.index(VIDEO_START)
    end = html.index(VIDEO_END)
    if end <= start:
        raise RuntimeError("Invalid CI video marker order")
    if VIDEO_SOURCE in assets:
        html = html[:start] + VIDEO_HTML + html[end + len(VIDEO_END):]
    else:
        html = html.replace(VIDEO_START, "").replace(VIDEO_END, "")
    landing.write_text(html, encoding="utf-8")
    print("CI_VIDEO=" + ("INCLUDED" if VIDEO_SOURCE in assets else "PR_LINK_ONLY"))

    for relative in assets.values():
        path = output / relative
        if path.suffix != ".html":
            continue
        links = Links()
        links.feed(path.read_text(encoding="utf-8"))
        for link in links.links:
            parsed = urlsplit(link)
            if parsed.scheme or parsed.netloc or not parsed.path:
                continue
            target = (path.parent / parsed.path).resolve()
            if not target.is_relative_to(output) or not target.exists():
                raise RuntimeError(f"Broken or nonlocal asset: {relative}: {link}")
    print("PORTFOLIO_BUILD=PASS")
    print("Static site:", output / "index.html")
    return output


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    build(parser.parse_args().output)
