#!/usr/bin/env python3
"""Check LiveScore football stage codes used by the app catalog."""
import os, sys, urllib.request, urllib.error, json
OUT = sys.argv[1]; os.makedirs(OUT, exist_ok=True)
log = open(os.path.join(OUT, "index.txt"), "w")
MOB = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Mobile Safari/537.36"
L = "https://prod-cdn-public-api.livescore.com/v1/api/app"
codes = ["champions-league/league-stage", "europa-league/league-stage", "conference-league/league-stage", "europa-conference-league/league-stage",
         "serbia/super-liga", "serbia/prva-liga", "serbia/serbian-cup", "england/premier-league", "spain/laliga", "italy/serie-a", "germany/bundesliga", "france/ligue-1",
         "croatia/1st-league", "bosnia/premier-league", "slovenia/prva-liga", "holland/eredivisie", "portugal/liga-portugal", "portugal/primeira-liga",
         "turkey/super-lig", "greece/super-league", "scotland/scotland-premiership", "england/championship"]
for c in codes:
    u = f"{L}/stage/soccer/{c}/1?locale=en&MD=1"
    try:
        with urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": MOB}), timeout=25) as r:
            j = json.loads(r.read()); st = j.get("Stages", [])
            log.write(f"200 {c}: {[(s.get('CompN'), s.get('Snm'), len(s.get('Events', [])), 'LeagueTable' in s) for s in st][:3]}\n")
    except urllib.error.HTTPError as e:
        log.write(f"{e.code} {c}\n")
for kind in ("live/soccer/1", "category/soccer/europa-league/1", "category/soccer/conference-league/1", "category/soccer/portugal/1", "category/soccer/holland/1"):
    try:
        with urllib.request.urlopen(urllib.request.Request(f"{L}/{kind}?locale=en&MD=1&countryCode=RS", headers={"User-Agent": MOB}), timeout=25) as r:
            j = json.loads(r.read()); log.write(f"200 {kind}: {[(s.get('Ccd'), s.get('Scd')) for s in j.get('Stages', [])][:8]}\n")
    except urllib.error.HTTPError as e:
        log.write(f"{e.code} {kind}\n")
log.close(); print(open(os.path.join(OUT, "index.txt")).read())
