#!/usr/bin/env python3
"""LiveScore team / search endpoints (football favourites and search after FotMob)."""
import os, sys, urllib.request, urllib.error, json
OUT = sys.argv[1]; os.makedirs(OUT, exist_ok=True)
log = open(os.path.join(OUT, "index.txt"), "w")
MOB = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Mobile Safari/537.36"
def get(u, name=None):
    try:
        with urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": MOB, "Accept": "application/json, */*"}), timeout=25) as r:
            b = r.read(); code = r.status
    except urllib.error.HTTPError as e:
        b = e.read(); code = e.code
    except Exception as e:
        b = str(e).encode(); code = "ERR"
    try: j = json.loads(b); ks = list(j.keys())[:16] if isinstance(j, dict) else f"list[{len(j)}]"
    except Exception: j = None; ks = repr(b[:100])
    log.write(f"{code} len={len(b)} {name or ''} keys={ks}\n   {u}\n")
    if name and j is not None: json.dump(j, open(os.path.join(OUT, name + ".json"), "w"))
    return j
T = "2773"  # Arsenal (LiveScore Tid)
for i, u in enumerate([
    f"https://prod-cdn-team-api.livescore.com/v1/api/app/team/{T}/details?locale=en&MD=1",
    f"https://prod-cdn-team-api.livescore.com/v1/api/app/team/{T}/fixtures?locale=en&MD=1",
    f"https://prod-cdn-team-api.livescore.com/v1/api/app/team/{T}/results?locale=en&MD=1",
    f"https://prod-cdn-public-api.livescore.com/v1/api/app/team/{T}/details?locale=en&MD=1",
    f"https://prod-cdn-public-api.livescore.com/v1/api/app/team/{T}/1?locale=en&MD=1",
    f"https://prod-cdn-team-api.livescore.com/v1/api/app/team/{T}/1?locale=en&MD=1",
    "https://prod-cdn-search-api.livescore.com/api/v2/search/soccer/arsenal?MD=1",
    "https://prod-cdn-search-api.livescore.com/api/v1/search/soccer/arsenal?MD=1",
    "https://search-api.livescore.com/api/v2/search/soccer/arsenal?MD=1",
    "https://prod-cdn-public-api.livescore.com/v1/api/app/search/soccer/arsenal?locale=en&MD=1",
    "https://prod-cdn-search-api.livescore.com/api/v2/search/soccer/partizan?MD=1",
    "https://prod-cdn-public-api.livescore.com/v1/api/app/stage/soccer/serbia/super-liga/1?locale=en&MD=1",
    "https://prod-cdn-public-api.livescore.com/v1/api/app/stage/soccer/serbia/superliga/1?locale=en&MD=1",
    "https://prod-cdn-public-api.livescore.com/v1/api/app/stage/soccer/champions-league/league-stage/1?locale=en&MD=1",
    "https://prod-cdn-public-api.livescore.com/v1/api/app/categories/soccer/1?locale=en&MD=1",
    "https://prod-cdn-public-api.livescore.com/v1/api/app/category/soccer/serbia/1?locale=en&MD=1",
]):
    get(u, f"t{i}")
log.close(); print(open(os.path.join(OUT, "index.txt")).read())
