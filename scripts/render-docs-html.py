#!/usr/bin/env python3
"""Render maintained Markdown guides into the static documentation site.

Usage:
  python scripts/render-docs-html.py          # update generated pages
  python scripts/render-docs-html.py --check  # fail if a generated page is stale
"""
import argparse
import html
import posixpath
import re
import sys
from pathlib import Path
from urllib.parse import urlsplit

import markdown

ROOT = Path(__file__).resolve().parents[1]


def render(m, root=ROOT):
    t = (root / m).read_text(encoding="utf8")
    body = markdown.markdown(t, extensions=["fenced_code", "tables", "toc", "sane_lists"])
    base = posixpath.dirname(m)

    def link(match):
        attr, url = match.group(1), html.unescape(match.group(2))
        u = urlsplit(url)
        if u.scheme or u.netloc or not u.path:
            return match.group(0)
        target = posixpath.normpath(posixpath.join(base, u.path))
        suffix = ("?" + u.query if u.query else "") + ("#" + u.fragment if u.fragment else "")
        if target.startswith("docs/"):
            directory = u.path.endswith("/")
            if target.endswith(".md") and (root / target[:-3] / "index.html").exists():
                target = target[:-3]
                directory = True
            new = posixpath.relpath(target, base)
            if directory and not new.endswith("/"):
                new += "/"
            new += suffix
        else:
            kind = "tree" if (root / target).is_dir() else "blob"
            new = f"https://github.com/vaquarkhan/aiv-integrity-gate/{kind}/main/{target}" + suffix
        return f'{attr}="{html.escape(new, quote=True)}"'

    return re.sub(r'\b(href|src)="([^"]*)"', link, body)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    stale = []
    count = 0
    start_tag = '<main class="md-page">'
    for page in sorted((ROOT / "docs").rglob("index.html")):
        raw = page.read_bytes().decode("utf8")
        text = raw.replace("\r\n", "\n")
        source = page.parent.with_suffix(".md")
        if start_tag not in text or not source.is_file():
            continue
        count += 1
        before, rest = text.split(start_tag, 1)
        _, after = rest.split("</main>", 1)
        updated = before + start_tag + render(source.relative_to(ROOT).as_posix()) + "</main>" + after
        if updated != text:
            stale.append(page.relative_to(ROOT).as_posix())
            if not args.check:
                if "\r\n" in raw:
                    updated = updated.replace("\n", "\r\n")
                page.write_bytes(updated.encode("utf8"))
    for name in stale:
        print(("Stale: " if args.check else "Updated: ") + name)
    if args.check and stale:
        print("Run python scripts/render-docs-html.py to update generated documentation.")
        return 1
    print(f"Documentation rendering OK: {count} pages")
    return 0


if __name__ == "__main__":
    sys.exit(main())
