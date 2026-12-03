#!/usr/bin/env python3
"""Replacement football sources after FotMob went 401: LiveScore (app) and ESPN (web)."""
import os, sys, urllib.request, urllib.error, datetime, json
OUT = sys.argv[1]; os.makedirs(OUT, exist_ok=True)
log = open(os.path.join(OUT, "index.txt"), "w")
MOB = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Mobile Safari/537.36"
def get(u, name=None, origin=False):
    h = {"User-Agent": MOB, "Accept": "application/json, */*"}
    if origin: h["Origin"] = "https://sports.kravos.net"
    try:
        with urllib.request.urlopen(urllib.request.Request(u, headers=h), timeout=25) as r:
            b = r.read(); code = r.status; ac = r.headers.get("access-control-allow-origin")
    except urllib.error.HTTPError as e:
        b = e.read(); code = e.code; ac = e.headers.get("access-control-allow-origin")
    try: j = json.loads(b); ks = list(j.keys())[:14] if isinstance(j, dict) else type(j).__name__
    except Exception: j = None; ks = repr(b[:80])
    log.write(f"{code} acao={ac} len={len(b)} {name or ''} keys={ks}\n   {u}\n")
    if name and j is not None: json.dump(j, open(os.path.join(OUT, name + ".json"), "w"))
    return j
L = "https://prod-cdn-public-api.livescore.com/v1/api/app"
y = (datetime.date.today() - datetime.timedelta(days=1)).strftime("%Y%m%d")
d = datetime.date.today().strftime("%Y%m%d")
day = get(f"{L}/date/soccer/{y}/1?countryCode=RS&locale=en&MD=1", "ls_soccer_yday") or {}
get(f"{L}/date/soccer/{d}/1?countryCode=RS&locale=en&MD=1", "ls_soccer_today")
eid = None; stage = None
for st in day.get("Stages", []):
    if (st.get("Cnm"), st.get("Snm")) in (("England", "Premier League"), ("Spain", "LaLiga"), ("Italy", "Serie A"), ("Serbia", "Super Liga"), ("Germany", "Bundesliga"), ("France", "Ligue 1")) or st.get("CompN") in ("Premier League", "LaLiga"):
        for e in st.get("Events", []):
            if e.get("Eps") == "FT": eid = e["Eid"]; stage = st; break
    if eid: break
if not eid:
    for st in day.get("Stages", []):
        for e in st.get("Events", []):
            if e.get("Eps") == "FT": eid = e["Eid"]; stage = st; break
        if eid: break
log.write(f"picked {eid} {stage and (stage.get('Cnm'), stage.get('Snm'), stage.get('Ccd'), stage.get('Scd'), stage.get('Sid'), stage.get('CompId'))}\n")
log.write("serbia stages: " + str([(s.get('Cnm'), s.get('Snm'), s.get('Ccd'), s.get('Scd')) for s in day.get('Stages', []) if s.get('Cnm') == 'Serbia']) + "\n")
if eid:
    for kind in ("scoreboard", "incidents", "statistics", "lineups", "commentary", "h2h"):
        get(f"{L}/{kind}/soccer/{eid}?locale=en", f"ls_{kind}")
    if stage:
        for u, n in ((f"{L}/stage/soccer/{stage.get('Ccd')}/{stage.get('Scd')}/1?locale=en&MD=1", "ls_stage"),
                     (f"{L}/competition/{stage.get('CompId')}/1?locale=en&MD=1", "ls_comp"),
                     (f"{L}/leagueTable/soccer/{stage.get('Sid')}?locale=en", "ls_table")):
            get(u, n)
E = "https://site.api.espn.com/apis/site/v2/sports/soccer"
for lg in ("all", "eng.1", "srb.1", "uefa.champions", "esp.1"):
    j = get(f"{E}/{lg}/scoreboard?dates={y}", f"espn_{lg.replace('.', '_')}", origin=True)
    if j: log.write(f"   events={len(j.get('events', []))} leagues={[l.get('name') for l in j.get('leagues', [])][:3]}\n")
j = get(f"{E}/eng.1/scoreboard?dates={y}") or {}
ev = (j.get("events") or [{}])[0].get("id")
if ev:
    s = get(f"{E}/eng.1/summary?event={ev}", "espn_summary", origin=True)
    if s: log.write(f"   summary keys={list(s.keys())}\n")
get("https://site.api.espn.com/apis/v2/sports/soccer/eng.1/standings", "espn_standings", origin=True)
get("https://site.api.espn.com/apis/site/v2/sports/soccer/srb.1/standings", "espn_srb_standings", origin=True)
log.close(); print(open(os.path.join(OUT, "index.txt")).read())
