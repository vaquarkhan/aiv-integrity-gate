#!/usr/bin/env python3
"""Fetch 1 year of apache/iceberg PR metadata and per-PR file patches.

Saves:
  benchmarks/iceberg-1yr/index.json   - list of all PRs created >= SINCE
  benchmarks/iceberg-1yr/prs/<n>.json - PR metadata + GitHub pulls/<n>/files
"""
from __future__ import annotations

import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

HERE = Path(os.environ.get("AIV_BENCH_DIR") or Path(__file__).resolve().parent).resolve()
INDEX_PATH = HERE / "index.json"
PRS_DIR = HERE / "prs"
REPO = os.environ.get("AIV_BENCH_REPO", "apache/iceberg")
SINCE = os.environ.get("AIV_BENCH_SINCE") or os.environ.get("ICEBERG_SINCE", "2025-12-18T00:00:00Z")
WORKERS = int(os.environ.get("ICEBERG_FETCH_WORKERS", "8") or "8")
LIMIT = int(os.environ.get("ICEBERG_FETCH_LIMIT", "0") or "0")


def gh_token() -> str:
    tok = os.environ.get("GITHUB_TOKEN") or os.environ.get("GH_TOKEN")
    if tok:
        return tok.strip()
    out = subprocess.check_output(["gh", "auth", "token"], text=True).strip()
    return out


def api_get(endpoint: str) -> object:
    out = subprocess.check_output(
        ["gh", "api", endpoint],
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=60,
    )
    return json.loads(out)


def fetch_index() -> list[dict]:
    if INDEX_PATH.is_file() and os.environ.get("ICEBERG_REFRESH_INDEX") != "1":
        items = json.loads(INDEX_PATH.read_text(encoding="utf-8"))
        print(f"Loaded existing index: {len(items)} PRs from {INDEX_PATH}", flush=True)
        return items

    items: list[dict] = []
    page = 1
    while True:
        endpoint = (
            f"repos/{REPO}/pulls"
            f"?state=all&sort=created&direction=desc&per_page=100&page={page}"
        )
        batch = api_get(endpoint)
        if not isinstance(batch, list) or not batch:
            break
        stop = False
        for pr in batch:
            created = pr.get("created_at") or ""
            if created < SINCE:
                stop = True
                break
            items.append(
                {
                    "number": pr["number"],
                    "title": pr.get("title") or "",
                    "body": pr.get("body") or "",
                    "state": pr.get("state") or "",
                    "draft": bool(pr.get("draft")),
                    "created_at": created,
                    "updated_at": pr.get("updated_at") or "",
                    "closed_at": pr.get("closed_at"),
                    "merged_at": pr.get("merged_at"),
                    "author": (pr.get("user") or {}).get("login") or "",
                    "author_association": pr.get("author_association") or "",
                    "labels": [l.get("name") for l in (pr.get("labels") or []) if l.get("name")],
                    "base_ref": (pr.get("base") or {}).get("ref") or "",
                    "base_sha": (pr.get("base") or {}).get("sha") or "",
                    "head_sha": (pr.get("head") or {}).get("sha") or "",
                    "html_url": pr.get("html_url") or "",
                }
            )
        if page % 10 == 0 or stop:
            print(f"index page={page} collected={len(items)}", flush=True)
        if stop or len(batch) < 100:
            break
        page += 1

    HERE.mkdir(parents=True, exist_ok=True)
    INDEX_PATH.write_text(json.dumps(items, indent=2), encoding="utf-8")
    print(f"Saved {len(items)} PRs to {INDEX_PATH}", flush=True)
    return items


def fetch_one_pr_files(pr: dict) -> tuple[int, str]:
    num = int(pr["number"])
    out_path = PRS_DIR / f"{num}.json"
    if out_path.is_file():
        return num, "cached"
    files: list[dict] = []
    page = 1
    while True:
        endpoint = f"repos/{REPO}/pulls/{num}/files?per_page=100&page={page}"
        batch = api_get(endpoint)
        if not isinstance(batch, list) or not batch:
            break
        files.extend(batch)
        if len(batch) < 100 or page >= 3:
            break
        page += 1
    record = dict(pr)
    record["files"] = files
    out_path.write_text(json.dumps(record), encoding="utf-8")
    return num, "fetched"


def main() -> int:
    items = fetch_index()
    if "--index-only" in sys.argv:
        return 0

    PRS_DIR.mkdir(parents=True, exist_ok=True)
    todo = [pr for pr in items if not (PRS_DIR / f"{pr['number']}.json").is_file()]
    if LIMIT > 0:
        todo = todo[:LIMIT]
    print(f"Fetching files for {len(todo)} PRs (workers={WORKERS})...", flush=True)
    fetched = 0
    errors = 0
    t0 = time.time()
    with ThreadPoolExecutor(max_workers=WORKERS) as pool:
        futs = {pool.submit(fetch_one_pr_files, pr): pr["number"] for pr in todo}
        for i, fut in enumerate(as_completed(futs), 1):
            num = futs[fut]
            try:
                _, status = fut.result()
                if status == "fetched":
                    fetched += 1
            except Exception as e:
                errors += 1
                print(f"Error on PR #{num}: {e}", flush=True)
            if i % 200 == 0 or i == len(todo):
                dt = time.time() - t0
                print(f"progress {i}/{len(todo)} fetched={fetched} errors={errors} elapsed={dt:.1f}s", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
