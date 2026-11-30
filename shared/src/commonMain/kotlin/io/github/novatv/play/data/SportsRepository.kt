package io.github.novatv.play.data

import io.github.novatv.play.platform.IO
import io.github.novatv.play.platform.SafeMap
import io.github.novatv.play.platform.nowMs
import io.github.novatv.play.sports.Catalog
import io.github.novatv.play.sports.Espn
import io.github.novatv.play.sports.League
import io.github.novatv.play.sports.Sport
import io.github.novatv.play.sports.SportEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The Sports feed: the followed leagues' matches (refreshed on request, at most as often as asked) and, per sport, two
 * weeks of matches for picking competitions and clubs. Feeds, league choice and clock are passed in, so tests can
 * stand in for ESPN.
 */
class SportsRepository(
    private val scope: CoroutineScope,
    private val fetch: (League, Int) -> List<SportEvent> = { l, days -> Espn.fetch(l, days) },
    private val followed: () -> List<League> = { io.github.novatv.play.sports.Follow.leaguesToFetch() },
    private val catalog: () -> List<League> = { Catalog.leagues },
    private val clock: () -> Long = { nowMs() },
    /** The list as last read, kept on the device ([io.github.novatv.play.sports.SavedGames]): shown at once on opening. */
    private val loadSaved: () -> String? = { null },
    private val save: (String) -> Unit = {},
) {
    /** [cached]: the list kept from last time (its scores may be old), until the first fresh read. */
    data class SportsState(val events: List<SportEvent> = emptyList(), val loading: Boolean = false, val updatedAt: Long = 0L,
                           val cached: Boolean = false)

    private val _state = MutableStateFlow(
        runCatching { loadSaved()?.let { io.github.novatv.play.sports.SavedGames.fromJson(it) } }.getOrNull()
            // Games long over are left out (a "live" one from yesterday would mislead until the fresh list).
            ?.filter { it.start > clock() - 8 * 3_600_000L }
            ?.takeIf { it.isNotEmpty() }?.let { SportsState(it, cached = true) } ?: SportsState())
    val state: StateFlow<SportsState> = _state
    private var job: Job? = null

    /** Reloads the followed leagues' matches; skipped while a load runs or when the last one is younger than [minAgeMs]. */
    fun refresh(minAgeMs: Long = 60_000L) {
        if (job?.isActive == true) return
        if (clock() - _state.value.updatedAt < minAgeMs) return
        job = scope.launch {
            _state.update { it.copy(loading = true) }
            // With nothing on screen yet (no list kept from last time), games show league by league as each answers,
            // instead of a spinner until the slowest league has (several seconds on a phone).
            val empty = _state.value.events.isEmpty()
            val all = fetchAll(followed(), 7) { part ->
                if (empty) _state.update { it.copy(events = part.distinctBy { e -> e.id }.sortedBy { e -> e.start }) }
            }
            _state.value = SportsState(all.distinctBy { it.id }.sortedBy { it.start }, false, clock())
            if (_state.value.events.isNotEmpty()) runCatching { save(io.github.novatv.play.sports.SavedGames.toJson(_state.value.events)) }
            // The phone's game notifications follow the newest list.
            runCatching { GameAlerts.update(_state.value.events) }
            // Your NovaPlay server works out these games' channels: it follows the same picks.
            runCatching { NovaServer.sendFollow() }
        }
    }

    private val cache = SafeMap<Sport, Pair<Long, List<SportEvent>>>()

    /** Two weeks of [sport]'s matches (cached for an hour). */
    suspend fun catalog(sport: Sport): List<SportEvent> = withContext(IO) {
        cache[sport]?.let { if (clock() - it.first < 3600_000L) return@withContext it.second }
        val list = fetchAll(catalog().filter { it.sport == sport }, 14)
        cache[sport] = clock() to list
        list
    }

    /** At most six feeds at a time. */
    private suspend fun fetchAll(leagues: List<League>, days: Int, progress: (List<SportEvent>) -> Unit = {}): List<SportEvent> = coroutineScope {
        val gate = Semaphore(6)
        val got = ArrayList<SportEvent>()
        val lock = kotlinx.coroutines.sync.Mutex()
        leagues.map { l -> async { gate.withPermit { fetch(l, days) }.also { r ->
            if (r.isNotEmpty()) lock.withLock { got.addAll(r); progress(got.toList()) }
        } } }.awaitAll().flatten()
    }
}
