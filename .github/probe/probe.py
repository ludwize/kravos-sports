#!/usr/bin/env python3
"""Is FotMob still answering /api/data/matches like the app calls it?"""
import os, sys, urllib.request, urllib.error, datetime, json
OUT = sys.argv[1]; os.makedirs(OUT, exist_ok=True)
log = open(os.path.join(OUT, "index.txt"), "w")
d = datetime.date.today().strftime("%Y%m%d")
MOB = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Mobile Safari/537.36"
DESK = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
urls = [f"https://www.fotmob.com/api/data/matches?date={d}&timezone=Europe%2FBelgrade&ccode3=SRB",
        f"https://www.fotmob.com/api/matches?date={d}&timezone=Europe%2FBelgrade&ccode3=SRB",
        "https://www.fotmob.com/api/data/allLeagues?locale=en&country=SRB",
        "https://www.fotmob.com/api/allLeagues?locale=en&country=SRB",
        "https://www.fotmob.com/api/data/leagues?id=47"]
for u in urls:
    for lab, ua in (("mob", MOB), ("desk", DESK)):
        try:
            with urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": ua, "Accept": "application/json, */*"}), timeout=25) as r:
                b = r.read(); code = r.status; hd = dict(r.headers)
        except urllib.error.HTTPError as e:
            b = e.read(); code = e.code; hd = dict(e.headers)
        info = ""
        try:
            j = json.loads(b); info = f"keys={list(j.keys())[:8]}" + (f" leagues={len(j.get('leagues', []))}" if 'leagues' in j else "")
        except Exception:
            info = repr(b[:200])
        log.write(f"{code} {lab} len={len(b)} {info}\n   {u}\n")
        if lab == "mob" and "matches" in u and "data" in u:
            open(os.path.join(OUT, "fm_matches_now.json"), "wb").write(b)
log.close(); print(open(os.path.join(OUT, "index.txt")).read())
