package io.github.novatv.play.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.novatv.play.App
import io.github.novatv.play.Nav
import io.github.novatv.play.sports.Catalog
import io.github.novatv.play.sports.League
import io.github.novatv.play.sports.Sport
import io.github.novatv.play.sports.SportsCatalog
import io.github.novatv.play.sports.SportsLook
import io.github.novatv.play.sports.TeamInfo
import io.github.novatv.play.sports.bandColor
import io.github.novatv.play.sports.icon
import io.github.novatv.play.sports.parseTeamColor
import io.github.novatv.play.sports.sportsFrame
import io.github.novatv.play.toast

/**
 * Follow Teams & Leagues screen (matching NuvioPlus design):
 * - Left column: Sport categories with icons and followed counts
 * - Top: Horizontal Followed pills row ("FOLLOWING · X")
 * - Center: Horizontal league selector, Follow League toggle, and alphabetical team cards grid with team colors
 */
@Composable
fun SportsPickerScreen(nav: Nav) {
    val store = App.store
    var version by remember { mutableIntStateOf(0) }
    var selectedSport by remember { mutableStateOf(Sport.AMERICAN_FOOTBALL) }
    // Cricket's competitions come from the app's own list (ESPN has none); the rest from ESPN's catalogue.
    fun leaguesOf(sp: Sport) = if (sp == Sport.CRICKET) io.github.novatv.play.sports.Follow.cricketCompetitions() else SportsCatalog.leaguesForSport(sp)
    val leagues = remember(selectedSport) { leaguesOf(selectedSport) }
    var selectedLeague by remember(selectedSport) { mutableStateOf(leagues.firstOrNull()) }
    var searchQuery by remember { mutableStateOf("") }
    // The remote starts on the chosen sport, and Down from the top bar comes back to it (not stuck in the search box).
    val sportFocus = remember { FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(Unit) { kotlinx.coroutines.delay(150); runCatching { sportFocus.requestFocus() } }
    val downToSport = Modifier.focusProperties { down = sportFocus }

    val rawTeams by produceState<List<TeamInfo>>(emptyList(), selectedLeague, version) {
        val l = selectedLeague
        value = if (l != null) io.github.novatv.play.sports.Follow.cricketTeams(l) ?: SportsCatalog.teams(l) else emptyList()
    }

    val displayTeams = remember(rawTeams, searchQuery) {
        if (searchQuery.isBlank()) rawTeams
        else rawTeams.filter {
            it.name.contains(searchQuery, ignoreCase = true) ||
            it.fullName.contains(searchQuery, ignoreCase = true) ||
            (it.location != null && it.location.contains(searchQuery, ignoreCase = true))
        }
    }

    val followedTeams = remember(version) { store.sportsLeagueTeams }
    val followedComps = remember(version) { io.github.novatv.play.sports.Follow.followedCompetitions() }
    /** Stops following [l] and the teams picked inside it. */
    fun unfollowLeague(l: League) {
        val leagueId = l.id
        val picks = store.sportsLeagueTeams.filter { it.startsWith("$leagueId|") }.toSet()
        io.github.novatv.play.sports.Follow.follow(l, false)
        store.sportsLeagueTeams = store.sportsLeagueTeams - picks
        val names = picks.map { it.substringAfterLast('|') }.toSet()
        store.favouriteTeams = store.favouriteTeams.filterNot { f -> f.substringAfterLast('|') in names }.toSet()
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF0F1116))) {
        Column(Modifier.fillMaxSize().padding(start = 36.dp, end = 36.dp, top = 20.dp, bottom = 20.dp)) {
            // ---- Top Header Row ----
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Pill("‹ Sports", onClick = { nav.pop() }, modifier = downToSport)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text("Follow Teams & Leagues", style = T.h1.copy(fontSize = 24.sp, fontWeight = FontWeight.Bold))
                    Text(
                        "Follow a competition to list its matches on My Sports. Pick teams inside it to list only their matches.",
                        style = T.small.copy(color = SportsLook.Dim)
                    )
                }
                Box(Modifier.width(260.dp)) {
                    InputField(
                        value = searchQuery,
                        onChange = { searchQuery = it },
                        hint = "Search teams and leagues",
                        modifier = downToSport.fillMaxWidth().height(42.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Pill(": Arrange", onClick = { toast("Arrange view") }, modifier = downToSport)
                Spacer(Modifier.width(8.dp))
                Pill("✓ Done", onClick = { nav.pop() }, selected = true, modifier = downToSport)
            }

            Spacer(Modifier.height(14.dp))

            // ---- Following Bar ----
            val totalFollows = followedComps.size
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SportsLook.Card)
                        .border(1.dp, SportsLook.Border, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("FOLLOWING · $totalFollows", style = T.tiny.copy(color = SportsLook.Dim, fontWeight = FontWeight.Bold))
                    Spacer(Modifier.width(12.dp))
                    if (totalFollows == 0) {
                        Text("Nothing yet: follow a competition below.", style = T.small.copy(color = SportsLook.Faint))
                    } else {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                            // Competitions only, A to Z; a competition narrowed to some teams says how many.
                            items(followedComps, key = { "l_${it.id}" }) { l ->
                                val n = followedTeams.count { it.startsWith("${l.id}|") }
                                FollowedChip(l.name + if (n > 0) " · $n ${if (n == 1) "team" else "teams"}" else "") {
                                    unfollowLeague(l)
                                    version++
                                }
                            }
                        }
                    }
                }
                if (totalFollows > 0) {
                    Text("OK on one to stop following it", style = T.tiny.copy(color = SportsLook.Faint), modifier = Modifier.padding(start = 14.dp, top = 3.dp))
                }
            }

            Spacer(Modifier.height(14.dp))

            // ---- Main 2-Pane Picker ----
            // Right from a sport goes to its competition's Follow button (on the TV, the remote can't find it otherwise).
            val followFocus = remember { FocusRequester() }
            val canRight = selectedLeague != null
            Row(Modifier.weight(1f).fillMaxWidth()) {
                // Left Sports Column
                LazyColumn(
                    Modifier.width(200.dp).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(Sport.entries.toList(), key = { it.name }) { sp ->
                        val count = followedComps.count { it.sport == sp }
                        SportSidebarItem(
                            sport = sp,
                            selected = sp == selectedSport && searchQuery.isBlank(),
                            count = count,
                            right = if (canRight) followFocus else FocusRequester.Default,
                            modifier = if (sp == selectedSport) Modifier.focusRequester(sportFocus) else Modifier,
                            onClick = {
                                selectedSport = sp
                                selectedLeague = leaguesOf(sp).firstOrNull()
                                searchQuery = ""
                            }
                        )
                    }
                }

                Spacer(Modifier.width(18.dp))

                // Cricket: International or Domestic, by format, then tournaments or leagues, then sides.
                if (selectedSport == Sport.CRICKET && searchQuery.isBlank()) CricketFollowPane(version, followFocus, Modifier.weight(1f).fillMaxHeight()) { version++ }
                // Right Content Area: League tabs + Alphabetical teams grid
                else Column(Modifier.weight(1f).fillMaxHeight()) {
                    // League horizontal chips
                    if (leagues.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            items(leagues, key = { it.id }) { l ->
                                val sel = l.id == selectedLeague?.id
                                val isPinned = remember(version, l.id) { io.github.novatv.play.sports.Follow.isFollowed(l) }
                                Pill(
                                    text = l.name + if (isPinned) " ★" else "",
                                    selected = sel,
                                    onClick = { selectedLeague = l }
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }

                    selectedLeague?.let { league ->
                        val isFollowed = remember(version, league.id) { io.github.novatv.play.sports.Follow.isFollowed(league) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Pill(
                                text = if (isFollowed) "★ Following ${league.name}" else "☆ Follow ${league.name}",
                                selected = isFollowed,
                                modifier = Modifier.focusRequester(followFocus),
                                onClick = {
                                    if (isFollowed) unfollowLeague(league) else io.github.novatv.play.sports.Follow.follow(league, true)
                                    version++
                                }
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                    }

                    // Alphabetical teams grid
                    if (displayTeams.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(if (selectedLeague?.id?.startsWith("cricket:leagues:") == true) "Follow it to list every match of this country's own competitions."
                                else "Loading teams or none found...", style = T.body.copy(color = SportsLook.Dim))
                        }
                    } else {
                        val grouped = remember(displayTeams) {
                            displayTeams.groupBy { team ->
                                (team.location ?: team.name).trim().firstOrNull()?.uppercaseChar()?.takeIf { c -> c.isLetter() } ?: '#'
                            }.entries.sortedBy { it.key }.associate { it.key to it.value }
                        }

                        LazyVerticalGrid(
                            columns = GridCells.Fixed(4),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 30.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            grouped.forEach { (letter, teamsInGroup) ->
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Text(
                                        letter.toString(),
                                        style = T.h2.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold, color = SportsLook.Dim),
                                        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                                    )
                                }
                                items(teamsInGroup, key = { it.key }) { t ->
                                    // A team is picked inside this competition: the competition is followed too, and lists
                                    // only its picked teams' matches. It also stays a favourite (★, reminders, alerts).
                                    val lid = selectedLeague?.id ?: ""
                                    val pickKey = "$lid|${t.id}|${t.name}"
                                    val teamFavKey = "${selectedSport.name}|${t.id}|${t.name}"
                                    val followed = pickKey in followedTeams
                                    TeamPickerCard(
                                        team = t,
                                        followed = followed,
                                        onClick = {
                                            if (lid.isEmpty()) return@TeamPickerCard
                                            if (followed) {
                                                store.sportsLeagueTeams = store.sportsLeagueTeams - pickKey
                                                if (store.sportsLeagueTeams.none { it.substringAfterLast('|') == t.name })
                                                    store.favouriteTeams = store.favouriteTeams.filterNot { it.endsWith("|${t.name}") }.toSet()
                                            } else {
                                                store.sportsLeagueTeams = store.sportsLeagueTeams + pickKey
                                                selectedLeague?.let { io.github.novatv.play.sports.Follow.follow(it, true) }
                                                store.favouriteTeams = store.favouriteTeams + teamFavKey
                                            }
                                            version++
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Cricket on Follow Teams & Leagues: International or Domestic; All formats, Test, ODI, T20 or Others; following all of
 * that; its tournaments (International) or leagues by country (Domestic); then International's sides, main teams apart
 * from A / High Performance, Women, U19 and other sides.
 */
@Composable
private fun CricketFollowPane(version: Int, followFocus: FocusRequester, modifier: Modifier, changed: () -> Unit) {
    val store = App.store
    val P = io.github.novatv.play.sports.CricketPicks
    // Step by step: International or Domestic, then a format (or all), then the list.
    var part by remember { mutableStateOf<Boolean?>(null) }
    var picked by remember { mutableStateOf(false) }
    var fmt by remember { mutableStateOf<String?>(null) }
    val intl = part == true
    val events by produceState<List<io.github.novatv.play.sports.SportEvent>>(emptyList()) { value = App.repo.sportCatalog(Sport.CRICKET).orEmpty() }
    val now = remember(version) { P.effective(store.sportsComps) }
    fun toggle(keys: List<String>) { store.sportsComps = P.toggledAll(store.sportsComps, keys); changed() }
    fun on(keys: List<String>) = keys.isNotEmpty() && keys.all { it in now }

    Column(modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("International", selected = part == true, modifier = Modifier.focusRequester(followFocus),
                onClick = { if (part != true) { part = true; picked = false; fmt = null } })
            Pill("Domestic", selected = part == false, onClick = { if (part != false) { part = false; picked = false; fmt = null } })
        }
        if (part == null) {
            Spacer(Modifier.height(16.dp))
            Text("Pick International or Domestic.", style = T.body.copy(color = SportsLook.Dim))
            return@Column
        }
        Spacer(Modifier.height(10.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            item { Pill("All formats", selected = picked && fmt == null, onClick = { picked = true; fmt = null }) }
            items(P.FORMATS, key = { it }) { f -> Pill(P.label(f), selected = picked && fmt == f, onClick = { picked = true; fmt = f }) }
        }
        if (!picked) {
            Spacer(Modifier.height(16.dp))
            Text("Pick a format.", style = T.body.copy(color = SportsLook.Dim))
            return@Column
        }
        Spacer(Modifier.height(10.dp))
        val allKeys = if (intl) listOf(fmt?.let { P.intlFormatKey(it) } ?: io.github.novatv.play.sports.Cricket.ALL_INTERNATIONAL)
            else listOf(fmt?.let { P.domesticFormatKey(it) } ?: P.ALL_DOMESTIC)
        val what = (fmt?.let { P.label(it) + " " } ?: "") + if (intl) "international cricket" else "domestic cricket"
        // Every card listed below, for Select all / Unselect all.
        val listed = if (intl) P.intlTournaments(fmt).flatMap { it.second } + P.sideGroups(events).flatMap { g -> g.second.map { it.key } }
            else P.domesticComps(events, fmt).flatMap { (_, l) -> l.map { P.compKey(it) } } +
                io.github.novatv.play.sports.Cricket.major.map { io.github.novatv.play.sports.Cricket.leaguesKey(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(if (on(allKeys)) "★ Following all $what" else "☆ Follow all $what", selected = on(allKeys), onClick = { toggle(allKeys) })
            Pill("✓ Select all", onClick = {
                store.sportsComps = P.effective(store.sportsComps) + listed + io.github.novatv.play.sports.Cricket.SIDES_SPLIT; changed()
            })
            Pill("✕ Unselect all", onClick = {
                store.sportsComps = P.effective(store.sportsComps) - listed.toSet() + io.github.novatv.play.sports.Cricket.SIDES_SPLIT; changed()
            })
        }
        Spacer(Modifier.height(12.dp))

        LazyVerticalGrid(columns = GridCells.Fixed(4), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 30.dp), modifier = Modifier.fillMaxSize()) {
            fun header(t: String, note: String? = null) = item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(top = 8.dp, bottom = 2.dp)) {
                    Text(t, style = T.h2.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold))
                    if (note != null) Text(note, style = T.small.copy(color = SportsLook.Dim))
                }
            }
            fun card(label: String, keys: List<String>, abbr: String) = item(key = keys.joinToString()) {
                val team = TeamInfo("", keys.first(), label, label, abbr, null, null, null, null, null)
                TeamPickerCard(team = team, followed = on(keys), onClick = { toggle(keys) })
            }
            if (intl) {
                header((fmt?.let { "$it tournaments" } ?: "Tournaments"), if (fmt == null) "Every format they're played in" else null)
                for ((label, keys) in P.intlTournaments(fmt)) card(label, keys, label.filter { it.isUpperCase() }.take(3).ifEmpty { label.take(3).uppercase() })
                for ((title, picks) in P.sideGroups(events)) {
                    header(title, if (title == "Main teams") "Their matches in every format and tournament" else null)
                    for (p in picks) card(p.label, listOf(p.key), p.label.take(3).uppercase())
                }
            } else {
                val comps = P.domesticComps(events, fmt)
                if (events.isEmpty()) header("Loading leagues…")
                else if (comps.isEmpty()) header("No ${fmt?.let { P.label(it) + " " } ?: ""}leagues in the next two weeks", "Follow all of it above to list them when they start")
                for ((country, list) in comps) {
                    header(country)
                    for (c in list) card(c, listOf(P.compKey(c)), country.take(3).uppercase())
                }
                header("Every league of a country", "Those starting later too")
                for (c in io.github.novatv.play.sports.Cricket.major) card("$c leagues", listOf(io.github.novatv.play.sports.Cricket.leaguesKey(c)), c.take(3).uppercase())
            }
        }
    }
}

@Composable
private fun FollowedChip(title: String, onRemove: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(SportsLook.CardRaised)
            .border(1.dp, if (focused) SportsLook.Gold else SportsLook.Border, RoundedCornerShape(50))
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onRemove)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(title, style = T.small.copy(fontWeight = FontWeight.Bold, color = Color.White))
        Spacer(Modifier.width(6.dp))
        Text("✕", style = T.tiny.copy(color = SportsLook.Dim))
    }
}

@Composable
private fun SportSidebarItem(sport: Sport, selected: Boolean, count: Int, right: FocusRequester = FocusRequester.Default, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(SportsLook.SmallShape)
            .background(if (selected) C.accent.copy(alpha = 0.16f) else Color.Transparent)
            .border(
                1.5.dp,
                if (focused) SportsLook.Gold else if (selected) C.accent else Color.Transparent,
                SportsLook.SmallShape
            )
            .onFocusChanged { focused = it.isFocused }
            .focusProperties { this.right = right }
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp)
    ) {
        Box(
            Modifier.size(28.dp).clip(CircleShape).background(SportsLook.Card)
                .border(1.dp, SportsLook.Border, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(sport.icon, style = T.tiny.copy(fontSize = 13.sp))
        }
        Spacer(Modifier.width(10.dp))
        Text(sport.label, style = T.small.copy(fontWeight = FontWeight.Bold, color = Color.White), modifier = Modifier.weight(1f))
        if (count > 0) {
            Box(
                Modifier.clip(CircleShape).background(C.accent).padding(horizontal = 6.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("$count", style = T.tiny.copy(color = Color.Black, fontWeight = FontWeight.Bold))
            }
        }
    }
}

@Composable
private fun TeamPickerCard(team: TeamInfo, followed: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val baseColor = parseTeamColor(team.color)
    val band = bandColor(baseColor)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .sportsFrame(focused, playing = followed && !focused, accent = SportsLook.Gold, radius = 12.dp)
            .background(
                Brush.horizontalGradient(
                    0f to band.copy(alpha = 0.95f),
                    0.75f to band.copy(alpha = 0.30f),
                    1f to Color(0xFF14171E).copy(alpha = 0.85f)
                )
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!team.logo.isNullOrBlank()) {
                AsyncImage(
                    model = team.logo,
                    contentDescription = team.name,
                    modifier = Modifier.size(36.dp)
                )
            } else {
                Box(Modifier.size(36.dp).clip(CircleShape).background(Color(0xFF222632)), contentAlignment = Alignment.Center) {
                    Text(team.abbr.take(3), style = T.tiny.copy(fontWeight = FontWeight.Bold))
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(team.name, style = T.small.copy(fontWeight = FontWeight.Bold, color = Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = listOfNotNull(team.location, team.record).joinToString(" · ")
                if (sub.isNotBlank()) {
                    Text(sub, style = T.tiny.copy(color = Color.White.copy(alpha = 0.65f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (followed) {
                Box(
                    Modifier.size(20.dp).clip(CircleShape).background(SportsLook.Gold),
                    contentAlignment = Alignment.Center
                ) {
                    Text("★", style = T.tiny.copy(fontSize = 11.sp, color = Color.Black, fontWeight = FontWeight.Bold))
                }
            }
        }

        if (focused) {
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.White).padding(vertical = 1.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (followed) "FOLLOWING · OK TO UNFOLLOW" else "OK TO FOLLOW",
                    style = T.tiny.copy(fontSize = 8.sp, color = Color.Black, fontWeight = FontWeight.Bold)
                )
            }
        }
    }
}
