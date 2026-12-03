package net.kravos.sports.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** LiveScore public CDN API — football (since FotMob locked its API), basketball, tennis, ice hockey, cricket. */
class LiveScore(private val net: Net) {
    private val L = "https://prod-cdn-public-api.livescore.com/v1/api/app"
    private val YMD = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val ESD = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")

    private fun offsetHours(): Int = ZoneId.systemDefault().rules.getOffset(java.time.Instant.now()).totalSeconds / 3600

    /** Competitions also covered by a richer source are skipped here. */
    private val SKIP = setOf("euroleague", "eurocup")

    fun logo(img: String?) = img?.let { "https://lsm-static-prod.livescore.com/medium/$it" }

    suspend fun day(sport: Sport, date: LocalDate, today: Boolean): List<Event> {
        val off = offsetHours()
        val url = "$L/date/${sport.lsSlug}/${date.format(YMD)}/$off?countryCode=RS&locale=en&MD=1"
        val body = net.get(url, if (today) 15 else if (date.isBefore(LocalDate.now())) 600 else 120)
        return withContext(Dispatchers.Default) { parseStages(JSONObject(body), sport, off) }
    }

    suspend fun live(sport: Sport): List<Event> {
        val off = offsetHours()
        val body = net.get("$L/live/${sport.lsSlug}/$off?countryCode=RS&locale=en&MD=1", 10)
        return withContext(Dispatchers.Default) { parseStages(JSONObject(body), sport, off) }
    }

    private fun parseStages(root: JSONObject, sport: Sport, off: Int): List<Event> =
        root.arr("Stages").mapObj { st ->
            val aba = st.str("Cnm").equals("Adriatic", true) || st.str("Snm")?.contains("ABA League", true) == true
            val comp = if (aba) "ABA liga" else st.str("CompN") ?: st.str("Cnm") ?: ""
            if (comp.lowercase().replace(" ", "") in SKIP) return@mapObj null
            val stageName = if (aba) st.str("Snm")?.substringAfter(':', "")?.trim()?.replace("Group", "Grupa")?.ifBlank { null } else st.str("Snm")
            val country = st.str("CompD") ?: st.str("Cnm")
            val t = Tournament(
                key = if (sport == Sport.FOOTBALL) leagueKey(st) else null,
                groupKey = "${Src.LS}:${st.str("CompId") ?: st.str("Sid")}",
                name = if (sport == Sport.TENNIS) listOfNotNull(st.str("Cnm"), stageName).joinToString(" – ") else comp,
                categoryName = if (sport == Sport.TENNIS) null else listOfNotNull(country?.takeIf { it != comp }, stageName?.takeIf { it != "Regular season" }).joinToString(" · ").ifBlank { null },
                country = lsCountry(country, st.str("CompCnmt")) ?: lsCountry(st.str("Ccd"), null),
                logo = st.str("badgeUrl")?.let { "https://lsm-static-prod.livescore.com/high/enet/badges/$it" },
            )
            st.arr("Events").mapObj { e -> event(e, sport, t, off) }
        }.flatten()

    private fun team(arr: org.json.JSONArray?, sport: Sport): Team {
        val o = arr?.optJSONObject(0)
        val names = (0 until (arr?.length() ?: 0)).mapNotNull { arr?.optJSONObject(it)?.str("Nm") }
        val name = names.joinToString(" / ").ifBlank { "?" }
        return Team(
            key = "${Src.LS}:${o?.str("ID") ?: name}",
            name = name, shortName = name,
            code = o?.str("Abr"), logo = logo(o?.str("Img")), sport = sport.slug,
        )
    }

    private fun event(e: JSONObject, sport: Sport, t: Tournament, off: Int): Event? {
        val id = e.str("Eid") ?: return null
        val eps = e.str("Eps") ?: "NS"
        val status = when {
            eps == "NS" -> Status.NS
            eps in setOf("FT", "AET", "AP", "AOT", "Ret.", "W.O.", "AW", "Fin") -> Status("finished", when (eps) { "AOT", "AET" -> "AET"; "AP" -> "AP"; "Ret." -> "retired"; "W.O." -> "walkover"; else -> "Ended" })
            eps.startsWith("Canc") || eps.startsWith("Postp") || eps.startsWith("Aband") || eps == "Susp." -> Status.cancelled(eps)
            else -> Status.live(eps)
        }
        val start = runCatching { LocalDateTime.parse(e.optLong("Esd").toString(), ESD).toEpochSecond(ZoneOffset.ofHours(off)) }.getOrDefault(0L)
        fun periods(side: Int): List<Int?> {
            val keys = when (sport) {
                Sport.TENNIS -> (1..5).map { "Tr${side}S$it" }
                Sport.ICE_HOCKEY -> (1..3).map { "Tr${side}Pe$it" }
                else -> (1..4).map { "Tr${side}Q$it" }
            }
            return keys.map { e.int(it) }.let { l -> l.subList(0, (l.indexOfLast { it != null } + 1)) }
        }
        fun tb(side: Int) = if (sport == Sport.TENNIS) (1..5).map { e.int("Tr${side}S${it}T") } else emptyList()
        val shown = !status.notStarted
        val h = Score(if (shown) e.int("Tr1") else null, if (shown) periods(1) else emptyList(), tb(1), overtime = e.int("Tr1OT"), point = e.str("Tr1G"))
        val a = Score(if (shown) e.int("Tr2") else null, if (shown) periods(2) else emptyList(), tb(2), overtime = e.int("Tr2OT"), point = e.str("Tr2G"))
        val winner = e.int("Ewt").takeIf { status.finished && it in 1..2 }
            ?: if (status.finished && h.current != null && a.current != null) (if (h.current > a.current) 1 else if (a.current > h.current) 2 else 3) else null
        return Event(
            key = "${Src.LS}:${sport.lsSlug}:$id",
            sport = sport.slug, tournament = t,
            home = team(e.optJSONArray("T1"), sport), away = team(e.optJSONArray("T2"), sport),
            homeScore = h, awayScore = a, status = status, start = start, winner = winner,
            clock = if (status.live) lsClock(eps, sport) else null,
            serving = e.int("Esrv")?.takeIf { status.live },
        )
    }

    private fun lsClock(eps: String, sport: Sport): String = when {
        eps.matches(Regex("Q\\d")) -> "${eps.drop(1)}. četv."
        eps.matches(Regex("\\dQ")) -> "${eps.take(1)}. četv."
        eps == "HT" -> "Poluvreme"
        eps == "OT" -> "Produžetak"
        eps.matches(Regex("S\\d")) -> "${eps.drop(1)}. set"
        eps.matches(Regex("P\\d")) -> "${eps.drop(1)}. tr."
        eps.startsWith("Break") || eps == "Pause" -> "Pauza"
        eps == "ET" -> "Produžeci"
        eps == "Pen." || eps == "PS" -> "Penali"
        else -> eps
    }

    suspend fun match(sportSlug: String, id: String, live: Boolean): MatchDetail {
        val sport = Sport.entries.firstOrNull { it.lsSlug == sportSlug } ?: Sport.BASKETBALL
        val off = offsetHours()
        if (sport == Sport.FOOTBALL) return soccerMatch(id, live, off)
        val body = net.get("$L/scoreboard/$sportSlug/$id?locale=en", if (live) 10 else 300)
        val o = JSONObject(body)
        val stg = o.obj("Stg")
        val t = Tournament(null, "ls", stg?.str("CompN") ?: stg?.str("Cnm") ?: "", stg?.str("CompD") ?: stg?.str("Snm"))
        val ev = event(o, sport, t, off) ?: error("Utakmica nije pronađena")
        // lineups (names only)
        val box = runCatching {
            val lu = JSONObject(net.get("$L/lineups/$sportSlug/$id?locale=en", 600))
            val sides = lu.arr("Lu")
            fun rows(tnb: Int) = (0 until sides.length()).mapNotNull { sides.optJSONObject(it) }.firstOrNull { it.optInt("Tnb") == tnb }
                ?.arr("Ps")?.mapObj { p -> BoxRow(p.str("Snm") ?: "${p.str("Fn") ?: ""} ${p.str("Ln") ?: ""}".trim(), p.str("Snu"), p.str("Pon") == "STARTER", emptyList()) }.orEmpty()
            val h = rows(1); val a = rows(2)
            if (h.isEmpty() && a.isEmpty()) null else BoxScore(emptyList(), h, a)
        }.getOrNull()
        return MatchDetail(event = ev, box = box)
    }

    // ---------------------------------------------------------------- football

    /** League page key: "ls:lg:soccer:<country code>:<stage code>". */
    private fun leagueKey(st: JSONObject?): String? {
        st ?: return null
        val c = st.str("Ccd") ?: return null
        val sc = st.str("Scd") ?: return null
        return "${Src.LS}:lg:soccer:$c:$sc"
    }

    private fun soccerTournament(st: JSONObject?): Tournament = Tournament(
        key = leagueKey(st), groupKey = "${Src.LS}:${st?.str("CompId") ?: st?.str("Sid")}",
        name = st?.str("CompN") ?: st?.str("Snm") ?: "",
        categoryName = listOfNotNull(st?.str("CompD") ?: st?.str("Cnm"), st?.str("Snm")?.takeIf { it != st.str("CompN") }).joinToString(" · ").ifBlank { null },
        country = lsCountry(st?.str("CompD") ?: st?.str("Cnm"), st?.str("CompCnmt")) ?: lsCountry(st?.str("Ccd"), null),
        logo = st?.str("badgeUrl")?.let { "https://lsm-static-prod.livescore.com/high/enet/badges/$it" },
    )

    private suspend fun soccerMatch(id: String, live: Boolean, off: Int): MatchDetail = coroutineScope {
        val sbA = async { JSONObject(net.get("$L/scoreboard/soccer/$id?locale=en", if (live) 10 else 300)) }
        val incA = async { runCatching { JSONObject(net.get("$L/incidents/soccer/$id?locale=en", if (live) 15 else 600)) }.getOrNull() }
        val stA = async { runCatching { JSONObject(net.get("$L/statistics/soccer/$id?locale=en", if (live) 30 else 600)) }.getOrNull() }
        val luA = async { runCatching { JSONObject(net.get("$L/lineups/soccer/$id?locale=en", if (live) 60 else 600)) }.getOrNull() }
        val sb = sbA.await()
        val stg = sb.obj("Stg")
        val t = soccerTournament(stg)
        val ev0 = event(sb, Sport.FOOTBALL, t, off) ?: error("Utakmica nije pronađena")
        val inc = incA.await(); val stj = stA.await(); val luj = luA.await()

        // ---- lineups (names are needed for substitutions and shots too)
        val names = HashMap<String, String>()
        fun lineupSide(tnb: Int): TeamLineup? {
            val side = luj?.arr("Lu")?.mapObj { it }?.firstOrNull { it.optInt("Tnb") == tnb } ?: return null
            val ps = side.arr("Ps").mapObj { p ->
                val pid = p.str("Pid") ?: p.str("Aid") ?: return@mapObj null
                val full = listOfNotNull(p.str("Fn"), p.str("Ln")).joinToString(" ").ifBlank { p.str("Snm") ?: "?" }
                names[pid] = p.str("Snm") ?: p.str("Ln") ?: full
                val fp = p.str("Fp")
                Triple(fp, LineupPlayer(
                    id = pid, name = full, shortName = p.str("Snm") ?: p.str("Ln") ?: full,
                    number = p.str("Snu"),
                    position = when (p.int("Pos")) { 1 -> "G"; 2 -> "D"; 3 -> "M"; 4 -> "F"; else -> null },
                    substitute = fp == null,
                    rating = p.obj("Rating")?.dbl("Rt"),
                ), fp)
            }
            if (ps.isEmpty()) return null
            fun fpKey(f: String?) = f?.split(':')?.let { (it.getOrNull(0)?.toIntOrNull() ?: 99) * 100 + (it.getOrNull(1)?.toIntOrNull() ?: 0) } ?: 9999
            val starters = ps.filter { it.first != null }.sortedBy { fpKey(it.first) }.map { it.second }
            val subs = ps.filter { it.first == null }.map { it.second }
            val fo = side.optJSONArray("Fo")
            val formation = fo?.let { a -> (0 until a.length()).map { a.optInt(it) }.joinToString("-") }?.takeIf { it.isNotBlank() }
            return TeamLineup(formation, starters + subs)
        }
        val hl = lineupSide(1); val al = lineupSide(2)
        val lineups = if (hl == null && al == null) null else Lineups(true, hl, al)

        // ---- incidents
        val incidents = mutableListOf<Incident>()
        fun one(x: JSONObject, assist: String? = null) {
            val code = x.int("IT") ?: return
            val time = x.int("Min"); val added = x.int("MinEx")?.takeIf { it > 0 }
            val home = when (x.int("Nm")) { 1 -> true; 2 -> false; else -> null }
            val sc = x.optJSONArray("Sc")
            val who = x.str("Pn") ?: listOfNotNull(x.str("Fn"), x.str("Ln")).joinToString(" ").ifBlank { null }
            when {
                sc != null -> incidents += Incident("goal", cls = when (code) { 37 -> "penalty"; 39 -> "ownGoal"; else -> "regular" },
                    time = time, addedTime = added, isHome = home, player = who, assist = assist,
                    homeScore = sc.optInt(0), awayScore = sc.optInt(1))
                code == 43 -> incidents += Incident("card", cls = "yellow", time = time, addedTime = added, isHome = home, player = who)
                code == 44 -> incidents += Incident("card", cls = "yellowRed", time = time, addedTime = added, isHome = home, player = who)
                code == 45 -> incidents += Incident("card", cls = "red", time = time, addedTime = added, isHome = home, player = who)
            }
        }
        inc?.obj("Incs")?.let { m ->
            val pers = m.keys().asSequence().toList().sortedBy { it.toIntOrNull() ?: 0 }
            for (per in pers) {
                m.optJSONArray(per)?.mapObj { it }?.forEach { x ->
                    val sub = x.optJSONArray("Incs")
                    if (sub != null && sub.length() > 0) {
                        val parts = sub.mapObj { it }
                        val goal = parts.firstOrNull { it.optJSONArray("Sc") != null && it.int("IT") != 63 } ?: parts.first()
                        val ast = parts.firstOrNull { it.int("IT") == 63 }?.let { a -> a.str("Pn") ?: a.str("Ln") }
                        one(goal, ast)
                        parts.filter { it !== goal && it.int("IT") != 63 && it.optJSONArray("Sc") == null }.forEach { one(it) }
                    } else one(x)
                }
                if (per == "1" && pers.size > 1) {
                    incidents += Incident("period", time = 45, text = "Poluvreme", homeScore = sb.int("Trh1"), awayScore = sb.int("Trh2"))
                }
            }
        }
        // substitutions (IT 5 = player coming on, IDo = player going off)
        luj?.obj("Subs")?.let { m ->
            m.keys().forEach { per ->
                m.optJSONArray(per)?.mapObj { it }?.filter { it.int("IT") == 5 }?.forEach { x ->
                    incidents += Incident("substitution", time = x.int("Min"), addedTime = x.int("MinEx")?.takeIf { it > 0 },
                        isHome = x.int("Nm") == 1, playerIn = x.str("Pn"),
                        playerOut = x.str("IDo")?.let { names[it] } ?: x.str("PnumO")?.let { "#$it" })
                }
            }
        }
        if (ev0.status.finished) incidents += Incident("period", time = 90, text = when (ev0.status.description) { "AET" -> "Posle produžetaka"; "AP" -> "Penali"; else -> "Kraj" },
            homeScore = ev0.homeScore.current, awayScore = ev0.awayScore.current)
        val sorted = incidents.sortedWith(compareBy<Incident>({ it.time ?: 0 }, { if (it.type == "period") 1 else 0 }, { it.addedTime ?: 0 }))

        // ---- statistics
        fun statsOf(o: JSONObject?): List<StatGroup> {
            val arr = o?.optJSONArray("Stat") ?: return emptyList()
            val h = arr.mapObj { it }.firstOrNull { it.optInt("Tnb") == 1 } ?: return emptyList()
            val a = arr.mapObj { it }.firstOrNull { it.optInt("Tnb") == 2 } ?: return emptyList()
            fun item(name: String, k: String, pct: Boolean = false, dec: Boolean = false, lower: Boolean = false): StatItem? {
                val hv = h.dbl(k) ?: return null; val av = a.dbl(k) ?: return null
                fun f(v: Double) = if (dec) "%.2f".format(v) else v.toInt().toString() + if (pct) "%" else ""
                return StatItem(name, f(hv), f(av), hv, av, lower)
            }
            val shotsH = listOf("Shon", "Shof", "Shbl").sumOf { h.dbl(it) ?: 0.0 }
            val shotsA = listOf("Shon", "Shof", "Shbl").sumOf { a.dbl(it) ?: 0.0 }
            val top = listOfNotNull(
                item("Posed lopte", "Pss", pct = true),
                item("Očekivani golovi (xG)", "Xg", dec = true),
                StatItem("Ukupno šuteva", shotsH.toInt().toString(), shotsA.toInt().toString(), shotsH, shotsA).takeIf { shotsH + shotsA > 0 },
                item("Šutevi u okvir", "Shon"),
                item("Korneri", "Cos"),
            )
            val shots = listOfNotNull(item("Šutevi u okvir", "Shon"), item("Šutevi van okvira", "Shof"), item("Blokirani šutevi", "Shbl"), item("Pogoci u okvir gola", "Shwd"))
            val other = listOfNotNull(item("Centaršutevi", "Crs"), item("Ofsajdi", "Ofs"), item("Auti", "Ths"), item("Udarci od gola", "Gks"))
            val disc = listOfNotNull(item("Prekršaji", "Fls", lower = true), item("Žuti kartoni", "Ycs", lower = true), item("Crveni kartoni", "Rcs", lower = true))
            return listOf(StatGroup("Najvažnije", top), StatGroup("Šutevi", shots), StatGroup("Ostalo", other), StatGroup("Disciplina", disc)).filter { it.items.isNotEmpty() }
        }
        val stats = statsOf(stj).takeIf { it.isNotEmpty() }?.let { listOf(StatPeriod("ALL", it)) }.orEmpty()

        // ---- shots (ST 1 on target, 2 off/blocked, 3 goal); x along the pitch towards goal, y across, both in %
        val shots = mutableListOf<Shot>()
        stj?.obj("shotsMap")?.let { m ->
            m.keys().forEach { per ->
                m.optJSONArray(per)?.mapObj { it }?.forEach { team ->
                    val isHome = team.str("Tnb") == "1"
                    team.arr("shots").mapObj { it }.forEach { sh ->
                        val x = sh.dbl("x") ?: return@forEach; val y = sh.dbl("y") ?: return@forEach
                        shots += Shot(isHome, sh.str("Aid")?.let { names[it] } ?: "", when (sh.int("ST")) { 3 -> "goal"; 1 -> "save"; else -> "miss" },
                            null, null, ((100 - x) * 1.05).toFloat().coerceIn(0f, 105f), y.toFloat(), null, null, null)
                    }
                }
            }
        }

        val info = buildList {
            sb.obj("Venue")?.let { v -> v.str("Vnm")?.let { add(InfoLine("Stadion", listOfNotNull(it, v.str("Vcy")).joinToString(", "))) }
                v.int("Vsp")?.takeIf { it > 0 }?.let { add(InfoLine("Kapacitet", "%,d".format(it).replace(',', '.'))) } }
            val best = listOfNotNull(hl, al).flatMap { it.players }.filter { it.rating != null }.maxByOrNull { it.rating!! }
            if (best != null && ev0.status.finished) add(0, InfoLine("Igrač utakmice", "${best.name} (${best.rating})"))
        }
        val reds = sorted.filter { it.type == "card" && it.cls != "yellow" }
        val ev = ev0.copy(homeRed = reds.count { it.isHome == true }, awayRed = reds.count { it.isHome == false })
        MatchDetail(
            event = ev, incidents = sorted, stats = stats, lineups = lineups, shots = shots, info = info,
            tableLeague = t.key,
            playerStats = listOfNotNull(hl, al).flatMap { it.players }.filter { it.rating != null }.associate { it.id to listOf("Ocena" to "%.1f".format(it.rating)) },
        )
    }

    /** League page from a stage: standings + fixtures/results. key = "lg:soccer:<ccd>:<scd>". */
    suspend fun league(ccd: String, scd: String): LeaguePage {
        val off = offsetHours()
        val root = JSONObject(net.get("$L/stage/soccer/$ccd/$scd/$off?locale=en&MD=1", 600))
        return withContext(Dispatchers.Default) {
            val stages = root.arr("Stages").mapObj { it }
            val st = stages.firstOrNull() ?: error("Liga nije pronađena")
            val t = soccerTournament(st)
            val tables = stages.flatMap { s ->
                s.obj("LeagueTable")?.arr("L")?.mapObj { it }.orEmpty().flatMap { l ->
                    l.arr("Tables").mapObj { tb ->
                        val rows = tb.arr("team").mapObj { r ->
                            StandingRow(
                                team = Team("${Src.LS}:${r.str("Tid")}", r.str("Tnm") ?: "?", r.str("Snm") ?: r.str("Tnm") ?: "?", logo = logo(r.str("Img")), sport = "football"),
                                position = r.int("rnk") ?: 0, played = r.int("pld") ?: 0, wins = r.int("win") ?: 0, draws = r.int("drw") ?: 0,
                                losses = r.int("lst") ?: 0, scoresFor = r.int("gf") ?: 0, scoresAgainst = r.int("ga") ?: 0, points = r.int("pts"),
                            )
                        }
                        if (rows.isEmpty()) null else StandingTable(tb.str("name") ?: if (stages.size > 1) s.str("Snm") ?: t.name else t.name, rows)
                    }
                }
            }
            val events = stages.flatMap { s -> s.arr("Events").mapObj { e -> event(e, Sport.FOOTBALL, soccerTournament(s), off) } }
            val now = System.currentTimeMillis() / 1000
            LeaguePage(
                key = "${Src.LS}:lg:soccer:$ccd:$scd", name = t.name, country = t.categoryName, logo = t.logo, sport = "football",
                seasons = emptyList(), season = null, tables = tables,
                results = events.filter { it.status.finished }.sortedByDescending { it.start }.take(30),
                fixtures = events.filter { !it.status.finished && !it.status.cancelled && it.start >= now - 3 * 3600 }.sortedBy { it.start }.take(30),
                top = emptyList(),
            )
        }
    }

    /** Team page: fixtures across all competitions; standings from the domestic league. */
    suspend fun team(id: String): TeamPage {
        val off = offsetHours()
        val o = JSONObject(net.get("https://prod-cdn-team-api.livescore.com/v1/api/app/team/$id/details?locale=en&MD=1", 600))
        val team = Team("${Src.LS}:$id", o.str("Nm") ?: "?", o.str("Nm") ?: "?", o.str("Abr"), logo(o.str("Img")), o.str("CoId"), "football")
        val stages = o.arr("Stages").mapObj { it }
        val events = stages.flatMap { s -> s.arr("Events").mapObj { e -> event(e, Sport.FOOTBALL, soccerTournament(s), off) } }.distinctBy { it.key }
        val now = System.currentTimeMillis() / 1000
        val upcoming = events.filter { !it.status.finished && !it.status.cancelled && it.start > now - 3 * 3600 }.sortedBy { it.start }
        val past = events.filter { it.status.finished && it.start > now - 120L * 86400 }.sortedByDescending { it.start }
        val dom = o.str("DomCompId")
        val domStage = (stages.filter { it.str("CompId") == dom } + stages).firstOrNull { s -> s.arr("Events").mapObj { it }.any { e -> e.str("Eps") == "NS" } }
            ?: stages.firstOrNull { it.str("CompId") == dom }
        val lk = leagueKey(domStage)
        val tables = lk?.let { k ->
            runCatching { val p = k.split(':'); league(p[3], p[4]).tables.map { k to it } }.getOrNull()
        }.orEmpty()
        val info = listOfNotNull(o.str("CoNm")?.let { InfoLine("Zemlja", it) })
        return TeamPage(team, upcoming.take(10), past.take(10), tables, lk, info)
    }

    /** Football leagues shown in the Leagues tab and used for team search. */
    val catalog = listOf(
        LeagueGroup("Popularno", listOf(
            LeagueRef("${Src.LS}:lg:soccer:champions-league:league-stage", "Liga šampiona", "Evropa", null),
            LeagueRef("${Src.LS}:lg:soccer:europa-league:league-stage", "Liga Evrope", "Evropa", null),
            LeagueRef("${Src.LS}:lg:soccer:conference-league:league-stage", "Liga konferencija", "Evropa", null),
            LeagueRef("${Src.LS}:lg:soccer:serbia:super-liga", "Superliga Srbije", "Srbija", null),
            LeagueRef("${Src.LS}:lg:soccer:england:premier-league", "Premijer liga", "Engleska", null),
            LeagueRef("${Src.LS}:lg:soccer:spain:laliga", "LaLiga", "Španija", null),
            LeagueRef("${Src.LS}:lg:soccer:italy:serie-a", "Serija A", "Italija", null),
            LeagueRef("${Src.LS}:lg:soccer:germany:bundesliga", "Bundesliga", "Nemačka", null),
            LeagueRef("${Src.LS}:lg:soccer:france:ligue-1", "Liga 1", "Francuska", null),
        )),
        LeagueGroup("Srbija i region", listOf(
            LeagueRef("${Src.LS}:lg:soccer:serbia:prva-liga", "Prva liga Srbije", "Srbija", null),
            LeagueRef("${Src.LS}:lg:soccer:croatia:1st-league", "HNL", "Hrvatska", null),
            LeagueRef("${Src.LS}:lg:soccer:bosnia:premier-league", "Premijer liga BiH", "BiH", null),
            LeagueRef("${Src.LS}:lg:soccer:slovenia:prva-liga", "Prva liga Slovenije", "Slovenija", null),
        )),
        LeagueGroup("Ostale lige", listOf(
            LeagueRef("${Src.LS}:lg:soccer:holland:eredivisie", "Eredivisie", "Holandija", null),
            LeagueRef("${Src.LS}:lg:soccer:portugal:primeira-liga", "Liga Portugal", "Portugal", null),
            LeagueRef("${Src.LS}:lg:soccer:turkey:super-lig", "Süper Lig", "Turska", null),
            LeagueRef("${Src.LS}:lg:soccer:greece:super-league", "Super liga Grčke", "Grčka", null),
            LeagueRef("${Src.LS}:lg:soccer:scotland:scotland-premiership", "Premiership", "Škotska", null),
            LeagueRef("${Src.LS}:lg:soccer:england:championship", "Championship", "Engleska", null),
        )),
    )

    /** Team search: teams from the standings of the catalog leagues (LiveScore has no search API). */
    suspend fun searchTeams(q: String): List<SearchHit> = coroutineScope {
        val n = q.trim().lowercase()
        if (n.length < 2) return@coroutineScope emptyList()
        val refs = catalog.flatMap { it.leagues }
        val teams = refs.map { r ->
            async {
                runCatching {
                    val p = r.key.split(':')
                    val root = JSONObject(net.get("$L/stage/soccer/${p[3]}/${p[4]}/${offsetHours()}?locale=en&MD=1", 6 * 3600))
                    root.arr("Stages").mapObj { it }.flatMap { s -> s.obj("LeagueTable")?.arr("L")?.mapObj { it }.orEmpty() }
                        .flatMap { l -> l.arr("Tables").mapObj { it } }.flatMap { tb -> tb.arr("team").mapObj { it } }
                        .map { t -> Team("${Src.LS}:${t.str("Tid")}", t.str("Tnm") ?: "?", t.str("Snm") ?: t.str("Tnm") ?: "?", logo = logo(t.str("Img")), country = r.country, sport = "football") }
                }.getOrDefault(emptyList())
            }
        }.awaitAll().flatten().distinctBy { it.key }
        val leagues = refs.filter { it.name.lowercase().contains(n) || (it.country ?: "").lowercase().contains(n) }
            .map { SearchHit.LeagueHit(it.key, it.name, it.country, "football", null) }
        leagues + teams.filter { it.name.lowercase().contains(n) || it.shortName.lowercase().contains(n) }.map { SearchHit.TeamHit(it) }
    }

    private fun lsCountry(name: String?, cont: String?): String? = when (name?.lowercase()) {
        null -> null
        "serbia" -> "SRB"; "europe", "uefa", "fiba europe" -> "EUR"; "usa" -> "USA"; "international", "world" -> "INT"
        "spain" -> "ESP"; "italy" -> "ITA"; "germany" -> "GER"; "france" -> "FRA"; "greece" -> "GRE"; "turkey", "türkiye", "turkiye" -> "TUR"
        "slovenia" -> "SVN"; "croatia" -> "CRO"; "bosnia and herzegovina" -> "BIH"; "montenegro" -> "MNE"; "adriatic", "aba league" -> "ABA"
        "lithuania" -> "LTU"; "israel" -> "ISR"; "england" -> "ENG"
        "netherlands", "holland" -> "NED"; "portugal" -> "POR"; "scotland" -> "SCO"; "belgium" -> "BEL"; "austria" -> "AUT"; "switzerland" -> "SUI"
        "bosnia" -> "BIH"; "macedonia", "north macedonia" -> "MKD"; "hungary" -> "HUN"; "romania" -> "ROU"; "bulgaria" -> "BUL"; "poland" -> "POL"
        "czech republic", "czech-republic" -> "CZE"; "slovakia" -> "SVK"; "ukraine" -> "UKR"; "russia" -> "RUS"; "denmark" -> "DEN"; "sweden" -> "SWE"
        "norway" -> "NOR"; "cyprus" -> "CYP"; "albania" -> "ALB"; "slovenia-2" -> "SVN"
        "champions-league", "europa-league", "conference-league", "europa-conference-league", "uefa-nations-league", "euro-2028", "european-championship" -> "EUR"
        "world-cup", "fifa-world-cup", "intl", "club-world-cup" -> "INT"
        else -> if (cont == "europe") "EUR" else name.take(3).uppercase()
    }
}
