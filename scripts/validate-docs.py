#!/usr/bin/env python3
# Copyright 2026 Vaquar Khan
# SPDX-License-Identifier: Apache-2.0
"""Validate local Markdown links, module README depth, and documentation hygiene."""
from pathlib import Path
from urllib.parse import unquote
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
errors = []
link_re = re.compile(r"(?<!!)\[[^\]]*\]\(([^)]+)\)|!\[[^\]]*\]\(([^)]+)\)")


def local_target_exists(doc: Path, target: str) -> bool:
    """Accept a real file, a pretty directory that maps to NAME.md, and Pages ../images links."""
    candidates = [(doc.parent / target).resolve()]
    docs_root = ROOT / "docs"
    try:
        doc.resolve().relative_to(docs_root.resolve())
        under_docs = True
    except ValueError:
        under_docs = False
    if under_docs and target.startswith("../images/"):
        candidates.append((docs_root / target[3:]).resolve())
    if under_docs and "/images/" in target.replace("\\", "/"):
        candidates.append((docs_root / "images" / Path(target).name).resolve())
    for resolved in candidates:
        if resolved.exists():
            return True
        if target.endswith("/"):
            stem = resolved.name
            parent = resolved.parent
            if (parent / f"{stem}.md").exists() or (parent / stem / "index.html").exists():
                return True
            if under_docs and (docs_root / f"{stem}.md").exists():
                return True
    return False


for doc in sorted(ROOT.rglob("*.md")):
    if any(part in {"target", ".git", "build"} for part in doc.parts):
        continue
    if "benchmarks" in doc.parts and "cache" in doc.parts:
        continue
    text = doc.read_text(encoding="utf-8")
    # A fenced block closes only on its own fence, so a ```` block may contain ``` lines.
    link_text = re.sub(r"^[ \t]*(`{3,}|~{3,})[^\n]*\n.*?^[ \t]*\1[ \t]*$", "", text, flags=re.DOTALL | re.MULTILINE)
    link_text = re.sub(r"```.*?```", "", link_text, flags=re.DOTALL)
    if "\u2014" in text or "\u2013" in text:
        errors.append(f"{doc.relative_to(ROOT)}: contains an em/en dash")
    for match in link_re.finditer(link_text):
        raw = (match.group(1) or match.group(2) or "").strip()
        raw = raw.split()[0].strip("<>")
        if not raw or raw.startswith(("http://", "https://", "mailto:", "#", "kiro-artifact:")):
            continue
        target = unquote(raw.split("#", 1)[0])
        if not target:
            continue
        if not local_target_exists(doc, target):
            line = text.count("\n", 0, match.start()) + 1
            errors.append(f"{doc.relative_to(ROOT)}:{line}: missing local target {target}")

modules = sorted(p for p in ROOT.iterdir() if p.is_dir() and p.name.startswith("aiv-"))
for module in modules:
    readme = module / "README.md"
    if not readme.exists():
        errors.append(f"{module.name}: missing README.md")
        continue
    text = readme.read_text(encoding="utf-8")
    lines = text.splitlines()
    headings = sum(1 for line in lines if line.startswith("## "))
    if len(lines) < 50:
        errors.append(f"{module.name}/README.md: only {len(lines)} lines")
    if headings < 5:
        errors.append(f"{module.name}/README.md: only {headings} level-2 sections")
    for required in ("test", "build", "config"):
        if required not in text.lower():
            errors.append(f"{module.name}/README.md: missing {required} guidance")

for stale in ("aiv-demo-fail.svg", "aiv-demo-pass.svg"):
    for doc in ROOT.rglob("*.md"):
        if stale in doc.read_text(encoding="utf-8"):
            errors.append(f"{doc.relative_to(ROOT)}: stale image reference {stale}")

slides_page = ROOT / "docs" / "slides" / "index.html"
if slides_page.is_file():
    slides_html = slides_page.read_text(encoding="utf-8")
    for link in re.findall(r'<a [^>]*class="thumb"[^>]*>', slides_html):
        if not re.search(r'aria-label="Slide \d+: [^"]+"', link):
            errors.append(f"docs/slides/index.html: thumbnail link without a 'Slide N: title' aria-label: {link[:80]}")
    for section in re.findall(r'<section class="slide" id="slide-\d+"[\s\S]*?</section>', slides_html):
        if re.search(r"GATE \d+ OF 18", section, re.IGNORECASE) and 'class="slide-now"' not in section:
            sid = re.search(r'id="(slide-\d+)"', section).group(1)
            errors.append(f"docs/slides/index.html: {sid} still says 'GATE n OF 18' without a slide-now note")

pipeline_flow = ROOT / "docs" / "images" / "fig-pipeline-flow.svg"
if pipeline_flow.is_file() and "#667085" in pipeline_flow.read_text(encoding="utf-8").lower():
    errors.append("docs/images/fig-pipeline-flow.svg: #667085 text is below 4.5:1 contrast on #E6F4F1")

for png in sorted((ROOT / "docs" / "images").glob("*.png")):
    if not png.read_bytes().startswith(b"\x89PNG\r\n\x1a\n"):
        errors.append(f"{png.relative_to(ROOT)}: .png file does not start with PNG signature")

if errors:
    print("Documentation validation failed:")
    for error in errors:
        print(" -", error)
    sys.exit(1)
print(f"Documentation validation OK: {len(modules)} module READMEs and local links checked")
