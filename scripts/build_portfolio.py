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
    output.mkdir(parents=True)
    for source, destination in ASSETS.items():
        target = output / destination
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(ROOT / source, target)

    for relative in ASSETS.values():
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
