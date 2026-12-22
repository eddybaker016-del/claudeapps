#!/usr/bin/env python3
"""Checks a tour file, then prints the JavaScript that puts it online for the Tournée app.

    python3 tournee/cloud/publish.py /path/to/tournee-36141.json

Run the printed code, exactly as is, with the Cloudflare connector's `execute` tool. It adds the
tour, or replaces it if that id is already online (the app then updates it and keeps the green
stops). It refuses to write if the text was altered on the way. Nothing secret is printed or needed.
"""
import hashlib
import json
import re
import sys

STOP_KEYS = {"n", "day", "block", "client", "street", "city", "postal", "phones", "lat", "lon", "s", "e", "note", "check", "approx"}


def problems(t):
    out = []
    if t.get("format") != 1:
        out.append("format must be 1")
    if not re.fullmatch(r"[0-9A-Za-z_-]{1,40}", str(t.get("id", ""))):
        out.append("id is missing or has odd characters")
    stops, days = t.get("stops") or [], [d.get("key") for d in t.get("days") or []]
    if not stops:
        out.append("no stops")
    ns = [s.get("n") for s in stops]
    if sorted(ns, key=str) != sorted(range(1, len(stops) + 1), key=str):
        out.append("n must be 1, 2, 3... with no repeat across the whole tour")
    for s in stops:
        who = f"stop {s.get('n')}"
        if s.get("day") not in days or not re.fullmatch(r"\d{4}-\d\d-\d\d", str(s.get("day"))):
            out.append(f"{who}: day {s.get('day')} is not in days")
        if s.get("block") not in ("8-13", "13-17", "17-21"):
            out.append(f"{who}: unknown block {s.get('block')}")
        if set(s) - STOP_KEYS:
            out.append(f"{who}: unexpected fields {sorted(set(s) - STOP_KEYS)} (never client names)")
    return out


def main():
    with open(sys.argv[1], encoding="utf-8") as f:
        tour = json.load(f)
    bad = problems(tour)
    if bad:
        sys.exit("Not published:\n- " + "\n- ".join(bad))
    tour["id"] = str(tour["id"])
    body = json.dumps(tour, ensure_ascii=False, separators=(",", ":"))
    sha = hashlib.sha256(body.encode()).hexdigest()
    print(f"""async () => {{
  const body = JSON.stringify({body});
  const hash = new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(body)));
  if ([...hash].map((b) => b.toString(16).padStart(2, "0")).join("") !== "{sha}") throw new Error("The tour was altered while copying: nothing written");
  const dbs = await cloudflare.request({{ method: "GET", path: `/accounts/${{accountId}}/d1/database`, query: {{ name: "tournee" }} }});
  const db = dbs.result.find((d) => d.name === "tournee");
  const r = await cloudflare.request({{ method: "POST", path: `/accounts/${{accountId}}/d1/database/${{db.uuid}}/query`, body: {{
    sql: "INSERT INTO tours (id, version, body) VALUES (?1, CAST(unixepoch('subsec') * 1000 AS INTEGER), ?2) ON CONFLICT (id) DO UPDATE SET version = excluded.version, body = excluded.body WHERE body <> excluded.body",
    params: ["{tour['id']}", body] }} }});
  return r.result[0].meta.changes ? "Online: tour {tour['id']}, {len(tour['stops'])} stops" : "Already online, unchanged";
}}""")


if __name__ == "__main__":
    main()
