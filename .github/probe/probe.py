#!/usr/bin/env python3
"""ESPN soccer: does summary work without the league slug?"""
import os, sys, urllib.request, urllib.error, json
OUT = sys.argv[1]; os.makedirs(OUT, exist_ok=True)
log = open(os.path.join(OUT, "index.txt"), "w")
for u in ["https://site.api.espn.com/apis/site/v2/sports/soccer/all/summary?event=401879222",
          "https://site.api.espn.com/apis/site/v2/sports/soccer/summary?event=401879222",
          "https://site.web.api.espn.com/apis/site/v2/sports/soccer/all/summary?event=401879222"]:
    try:
        with urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": "Mozilla/5.0 Chrome/131", "Origin": "https://sports.kravos.net"}), timeout=25) as r:
            b = r.read(); j = json.loads(b)
            log.write(f"200 acao={r.headers.get('access-control-allow-origin')} len={len(b)} keys={list(j.keys())[:20]} league={(j.get('header') or {}).get('league', {}).get('name')} slug={(j.get('header') or {}).get('league', {}).get('slug')}\n  {u}\n")
    except urllib.error.HTTPError as e:
        log.write(f"{e.code} {u}\n")
log.close(); print(open(os.path.join(OUT, "index.txt")).read())
