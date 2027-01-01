"""Writes each app's version file for the release being published.

An app only gets a new version when its own folder changed. Otherwise its
version file keeps pointing at the release where that app last changed, so
the app doesn't offer an "update" that is just a rebuild with another app's
notes. Compares folder contents (git tree hashes) with earlier release tags.

Env: APP_CODE, APP_NAME (this run's version), REPO; ALL_APPS=true gives every
app a new version (a manual "update everything" run).
"""
import json
import os
import re
import subprocess
import urllib.request

APPS = (  # module folder, APK name, version file
    ("photos", "Photos.apk", "version.json"),
    ("dashcam", "Dashcam.apk", "dashcam-version.json"),
    ("approw", "AppRow.apk", "approw-version.json"),
    ("roadtrace", "RoadTrace.apk", "roadtrace-version.json"),
    ("tournee", "Tournee.apk", "tournee-version.json"),
    ("safenotes", "SafeNotes.apk", "safenotes-version.json"),
    ("cleaner", "Cleaner.apk", "cleaner-version.json"),
    ("news", "News.apk", "news-version.json"),
)


def git(*args):
    return subprocess.run(["git", *args], capture_output=True, text=True).stdout.strip()


def tree(ref, folder):
    return git("rev-parse", f"{ref}:{folder}")


code, name, repo = int(os.environ["APP_CODE"]), os.environ["APP_NAME"], os.environ["REPO"]
all_apps = os.environ.get("ALL_APPS") == "true"
tags = sorted((t for t in git("tag", "--list", "v1.0.*").split() if re.fullmatch(r"v1\.0\.\d+", t)),
              key=lambda t: int(t.rsplit(".", 1)[1]))
tags = [t for t in tags if t != f"v{name}"]  # earlier releases only

for folder, apk, out in APPS:
    now = tree("HEAD", folder)
    same = None
    if not all_apps and tags:
        # Keep the version the app has now (from the newest release's file) if its folder is unchanged since then.
        prev = None
        try:
            url = f"https://github.com/{repo}/releases/download/{tags[-1]}/{out}"
            with urllib.request.urlopen(url, timeout=30) as r:
                prev = json.loads(r.read().decode())
        except Exception:
            pass
        m = re.search(r"/download/(v1\.0\.\d+)/", (prev or {}).get("apkUrl", ""))
        if m and m.group(1) in tags and tree(m.group(1), folder) == now:
            same = m.group(1)
        elif prev is None:
            # No file to go by: earliest release in the unbroken run with this same folder.
            for t in reversed(tags):
                if tree(t, folder) != now:
                    break
                same = t
    if same is None:
        # Changed since the last release: new version, notes from this app's own commits.
        since = f"{tags[-1]}..HEAD" if tags else "HEAD"
        subjects = [s for s in git("log", "--format=%s", since, "--", f"{folder}/").splitlines() if s]
        v = {"versionCode": code, "versionName": name,
             "apkUrl": f"https://github.com/{repo}/releases/download/v{name}/{apk}",
             "notes": "; ".join(subjects[:3]) or "Fresh build (no changes to this app)"}
        print(f"{folder}: changed -> {name}")
    else:
        n = int(same.rsplit(".", 1)[1])
        v = {"versionCode": 100 + n, "versionName": f"1.0.{n}",
             "apkUrl": f"https://github.com/{repo}/releases/download/{same}/{apk}",
             "notes": git("log", "-1", "--format=%s", same, "--", f"{folder}/")}
        print(f"{folder}: unchanged, stays {same}")
    json.dump(v, open(out, "w"))
