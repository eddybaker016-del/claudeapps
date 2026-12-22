"""Weekly cleanup of merged branches, old releases and old build logs (see cleanup.yml)."""
import datetime as dt
import json
import os
import re
import subprocess
import urllib.request

REPO = os.environ["REPO"]
DRY = os.environ.get("DRY_RUN") == "true"
KEEP_RELEASES = int(os.environ.get("KEEP_RELEASES", "5"))
KEEP_LOG_DAYS = int(os.environ.get("KEEP_LOG_DAYS", "30"))
# Version files the apps read from the newest release, taken from APPS in versions.py.
_here = os.path.dirname(os.path.abspath(__file__))
VERSION_FILES = re.findall(r'"([\w-]*version\.json)"', open(os.path.join(_here, "versions.py")).read())


def api(path, method="GET"):
    args = ["gh", "api", "-X", method, path]
    out = subprocess.run(args, capture_output=True, text=True)
    if out.returncode != 0:
        raise RuntimeError(f"{method} {path}: {out.stderr.strip()}")
    return json.loads(out.stdout) if out.stdout.strip() else None


def pages(path):
    sep = "&" if "?" in path else "?"
    n = 1
    while True:
        got = api(f"{path}{sep}per_page=100&page={n}")
        items = got if isinstance(got, list) else got.get("workflow_runs", [])
        if not items:
            return
        yield from items
        n += 1


def delete(what, path):
    print(("would delete " if DRY else "deleting ") + what)
    if not DRY:
        try:
            api(path, "DELETE")
        except RuntimeError as e:
            print(f"  skipped: {e}")


# 1. Branches whose pull request is merged, with nothing pushed since that merge and no open pull request.
owner = REPO.split("/")[0]
for b in list(pages(f"repos/{REPO}/branches")):
    name = b["name"]
    if name == "main" or b.get("protected"):
        continue
    prs = api(f"repos/{REPO}/pulls?state=all&head={owner}:{name}&per_page=100")
    merged_heads = {p["head"]["sha"] for p in prs or [] if p["merged_at"]}
    if b["commit"]["sha"] in merged_heads and not any(p["state"] == "open" for p in prs):
        delete(f"branch {name}", f"repos/{REPO}/git/refs/heads/{name}")

# 2. Old releases. Keep the newest few and every release an app still updates from.
# The "footprint" release is the Windows app's fixed download: never counted, never deleted.
releases = sorted((r for r in pages(f"repos/{REPO}/releases") if r["tag_name"] != "footprint"), key=lambda r: r["created_at"], reverse=True)
if releases and KEEP_RELEASES > 0:
    keep = {r["tag_name"] for r in releases[:KEEP_RELEASES]}
    newest = releases[0]["tag_name"]
    for f in VERSION_FILES:
        try:
            url = f"https://github.com/{REPO}/releases/download/{newest}/{f}"
            with urllib.request.urlopen(url, timeout=30) as r:
                m = re.search(r"/download/([^/]+)/", json.loads(r.read().decode()).get("apkUrl", ""))
            if m:
                keep.add(m.group(1))
        except Exception as e:  # can't tell what's in use: keep everything
            print(f"Could not read {f} ({e}); not deleting any release.")
            keep = {r["tag_name"] for r in releases}
            break
    print("keeping releases: " + ", ".join(sorted(keep)))
    for r in releases:
        if r["tag_name"] not in keep:
            delete(f"release {r['tag_name']} (tag kept)", f"repos/{REPO}/releases/{r['id']}")

# 3. Build logs older than KEEP_LOG_DAYS.
cutoff = dt.datetime.now(dt.timezone.utc) - dt.timedelta(days=KEEP_LOG_DAYS)
old = [r for r in pages(f"repos/{REPO}/actions/runs?status=completed")
       if dt.datetime.fromisoformat(r["created_at"].replace("Z", "+00:00")) < cutoff]
for r in old:
    delete(f"build log {r['name']} #{r['run_number']}", f"repos/{REPO}/actions/runs/{r['id']}")
print("done")
