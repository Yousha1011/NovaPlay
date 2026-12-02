package io.github.novatv.play.data

import io.github.novatv.play.sports.Catalog
import io.github.novatv.play.sports.Espn
import io.github.novatv.play.sports.Matcher
import io.github.novatv.play.sports.SportEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import io.github.novatv.play.platform.Lock
import io.github.novatv.play.platform.dataDir
import io.github.novatv.play.platform.locked
import kotlin.concurrent.Volatile
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import io.github.novatv.play.platform.nowMs
import io.github.novatv.play.platform.IO
import io.github.novatv.play.platform.logW
import io.github.novatv.play.platform.SafeMap

/**
 * What the screens use: the library (owned by [CatalogRepository]), the guide and matching (here), and Sports (owned
 * by [SportsRepository]). Kept as one facade so screens didn't change when the parts moved out.
 */
class Repo(val store: Store, val epg: Epg) {
    data class LibState(
        val source: Source? = null,
        val lib: Library = Library(),
        val loading: Boolean = false,
        val status: String = "",
        val error: String? = null,
        /** Bumped when the guide finishes importing, so screens re-read now/next. */
        val epgVersion: Int = 0,
        /** Sorted and grouped views of [lib], built in the background; null while building. */
        val index: LibIndex? = null,
        val epgStatus: String? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + IO)
    private val _state = MutableStateFlow(LibState())
    /** What the screens see: the library less anything parental controls block (see [Parental]). */
    private val _shown = MutableStateFlow(LibState())
    val state: StateFlow<LibState> = _shown
    /** The whole library, blocked content included: for choosing what to block. */
    val fullState: StateFlow<LibState> = _state

    /** Bumped when parental controls change; [unlocked] shows blocked content again until the app closes. */
    private val parentalVersion = MutableStateFlow(0)
    @Volatile var unlocked = false
        private set
    fun parentalChanged() { matcher = null; parentalVersion.value++ }
    fun unlock() { unlocked = true; parentalChanged() }
    fun lock() { unlocked = false; parentalChanged() }

    private var filterCache: Triple<Library, Pair<Parental.Rules?, Set<String>>, Pair<Library, LibIndex?>>? = null

    /** The library less hidden categories (always) and what parental controls block (unless unlocked). */
    private fun shown(s: LibState): LibState {
        val rules = store.parentalRules().takeIf { !unlocked && it.active }
        val hidden = store.hiddenCategories
        val source = s.source?.id ?: "-"
        if (rules == null && hidden.none { it.startsWith("$source|") }) return s
        val key = rules to hidden
        val c = filterCache
        val (lib, idx) = if (c != null && c.first === s.lib && c.second == key) c.third else {
            var f = Visibility.filter(s.lib, source, hidden)
            if (rules != null) f = Parental.filter(f, source, rules) { channelKey(it) }
            (f to (if (f === s.lib) s.index else LibIndex(f))).also { filterCache = Triple(s.lib, key, it) }
        }
        return s.copy(lib = lib, index = if (s.index == null && lib !== s.lib) null else idx ?: s.index)
    }

    init {
        // Every change to the library or to the controls passes through the filter (cached, so status lines are cheap).
        scope.launch { kotlinx.coroutines.flow.combine(_state, parentalVersion) { st, _ -> st }.collect { _shown.value = shown(it) } }
    }

    /** Playlists and the open one's library (see [CatalogRepository]); the guide is loaded after each open. */
    val catalog = CatalogRepository(scope, _state, store, afterLoad = { force -> loadGuide(force) }, onLibraryChanged = { matcher = null },
        onSynced = { id, at, error -> store.recordSync(id, at, error) },
        // Playlists saved before update times were kept: their saved copy's date stands in.
        onCached = { id, at -> if (store.syncedAt(id) == null) store.recordSync(id, at, null) },
        snapshotRead = { Snapshot.read(it) }, snapshotWrite = { id, lib -> Snapshot.write(id, lib, store) })

    /** The Sports feed lives in its own repository; these keep the screens' calls as they were. */
    val sportsRepo = SportsRepository(scope,
        loadSaved = { runCatching { okio.FileSystem.SYSTEM.read(io.github.novatv.play.platform.dataDir() / "sports.json") { readUtf8() } }.getOrNull() },
        save = { text -> okio.FileSystem.SYSTEM.write(io.github.novatv.play.platform.dataDir() / "sports.json") { writeUtf8(text) } })
    val sports: StateFlow<SportsRepository.SportsState> get() = sportsRepo.state

    val provider: Provider? get() = catalog.provider
    @Volatile private var matcher: Pair<Int, Matcher>? = null

    fun start() {
        wakeServers()
        store.addSportsGuides()
        catalog.initialSource()?.let { open(it, force = false) }
        // The guide's channel index read behind the opening (it held the main thread ~0.6 s on a Fire TV); screens
        // showing programmes refresh once it's in.
        scope.launch { epg.loadIndex(); _state.update { it.copy(epgVersion = it.epgVersion + 1) } }
    }

    /** Opens [src]: the cached library at once, then a refresh when the cache is older than [maxAgeMs] or [force]. */
    fun open(src: Source, force: Boolean, maxAgeMs: Long = Refresh.maxAgeMs(store.playlistRefreshHours)) { catalog.open(src, force, maxAgeMs) }

    private fun loadGuide(force: Boolean) {
        // The playlist's own guide, then any extra guides from Settings.
        // The playlist's own guide, unless only the universal guide (Settings) is wanted, then the universal guide.
        val own = if (store.universalGuideOnly && store.extraEpg.isNotEmpty()) emptyList() else listOfNotNull(_state.value.lib.epgUrl)
        val urls = (own + store.extraEpg).distinct()
        if (urls.isNotEmpty()) {
            if (!force && epg.fresh(urls, Refresh.maxAgeMs(store.guideRefreshHours))) epg.loadIndex()
            else {
                _state.update { it.copy(epgStatus = "Loading TV guide") }
                val t0 = io.github.novatv.play.platform.nowMs()
                Diag.note("Loading ${urls.size} guides")
                try {
                    // Behind the screen: a guide import takes minutes, and at normal priority it made the TV lag.
                    io.github.novatv.play.platform.lowPriority { epg.import(urls) { msg -> _state.update { it.copy(epgStatus = msg) } } }
                    Diag.slow("Guide import (${urls.size} guides)", io.github.novatv.play.platform.nowMs() - t0, 180_000)
                    // Done: the progress line goes away.
                    _state.update { it.copy(epgStatus = null) }
                } catch (e: Throwable) {
                    logW("guide import failed", e)
                    Diag.failed("Guide import (${urls.size} guides)", e)
                    _state.update { it.copy(epgStatus = "The TV guide could not be loaded (${e.message ?: e::class.simpleName.orEmpty()})") }
                }
            }
        }
        // Event channels list their own match in their names: made into listings after every import.
        try { epg.addEvents(_state.value.lib.channels) } catch (e: Exception) { logW("event listings failed", e) }
        matcher = null
        _state.update { it.copy(epgVersion = it.epgVersion + 1) }
    }

    private fun bumpEpg(status: String?) = _state.update { it.copy(epgVersion = it.epgVersion + 1, epgStatus = status) }

    fun refresh() = catalog.refresh()

    /**
     * Settings [keys] arrived from another device (AccountSync): a new or changed playlist opens, new guides load, and
     * screens showing favourites or recents redraw.
     */
    fun afterSync(keys: Set<String>) {
        var opened = false
        if ("sources" in keys) {
            // Only when this device's own playlist changed (its address or login, or it was removed): another device
            // refreshing its list must not reload this one, or switch it.
            val cur = _state.value.source
            val src = store.sources.firstOrNull { it.id == store.activeSourceId } ?: store.sources.firstOrNull()
            if (src != null && src != cur) { open(src, force = false); opened = true }
        }
        // Opening a playlist loads the guide after it (with the new guide list): a second, forced import on top would
        // read every guide twice, which a Fire TV Stick or iPhone just logged in can't afford.
        if ("extraEpg" in keys && !opened) reloadGuide()
        // Personalization and notifications chosen on another device.
        if ("clockFormat" in keys) io.github.novatv.play.platform.Time.use24h = store.clock24
        if (keys.any { it.startsWith("alert") }) GameAlerts.update()
        _state.update { it.copy(epgVersion = it.epgVersion + 1) }
    }

    @Volatile private var wokeAt = 0L

    /**
     * Wakes playlist servers on hosts that sleep when idle (a proxy on Render's free plan takes up to 50 s to start):
     * one small request each when the app opens or comes back, at most every 5 minutes, so they're up by the time a
     * channel is picked. Not a stream: the playlist's one-connection limit isn't touched.
     */
    fun wakeServers() {
        val now = nowMs()
        if (now - wokeAt < 5 * 60_000L) return
        wokeAt = now
        val sleepers = listOf("onrender.com", "glitch.me", "herokuapp.com", "fly.dev", "railway.app", "koyeb.app", "repl.co")
        for (s in store.sources) {
            val host = s.url.substringAfter("://").substringBefore('/').substringBefore(':').lowercase()
            if (sleepers.none { host == it || host.endsWith(".$it") }) continue
            val base = s.url.substringBefore('?').trimEnd('/')
            scope.launch(IO) { try { Http.get(base) } catch (e: Exception) { } }
        }
    }

    /** Reimports the TV guide now. */
    fun reloadGuide() { scope.launch { loadGuide(force = true) } }

    /** When the guide was last imported; null if never. */
    fun guideUpdatedAt(): Long? = try { epg.meta("at")?.toLongOrNull() } catch (e: Exception) { null }

    /** A sync running now ("Updating My TV"), for the Status rows; null when none is. */
    private val _syncing = MutableStateFlow<String?>(null)
    val syncing: StateFlow<String?> = _syncing

    /** Reads one playlist from its server again (see [CatalogRepository.sync]). */
    fun syncPlaylist(src: Source) {
        scope.launch { _syncing.value = "Updating ${src.name}"; try { catalog.sync(src) } finally { _syncing.value = null } }
    }

    /**
     * Every playlist read again, one at a time, then the guide. Returns a line for the Status rows, like
     * "2 playlists and the guide updated" or which ones failed.
     */
    suspend fun syncAll(record: (String) -> Unit = {}): String {
        val failed = mutableListOf<String>()
        val all = store.sources
        for (s in all) {
            _syncing.value = "Updating ${s.name}"
            catalog.sync(s)?.let { failed += s.name }
        }
        try {
            _syncing.value = "Updating the TV guide"
            loadGuide(force = true)
            val ok = all.size - failed.size
            val result = when {
                all.isEmpty() -> "No playlists to update"
                failed.isEmpty() -> "${plural(ok, "playlist")} and the guide updated"
                else -> "${failed.joinToString()} could not be updated" + if (ok > 0) "; ${plural(ok, "other playlist")} and the guide updated" else ""
            }
            // Saved before the "updating" line clears, so the Status rows show it as they redraw.
            record(result)
            return result
        } finally { _syncing.value = null }
    }

    fun syncAllNow() { scope.launch { syncAll() } }

    /** Coming back to the app: reads the open playlist and the guide again if their interval has passed. */
    fun refreshIfDue() {
        wakeServers()
        val src = _state.value.source ?: return
        val now = nowMs()
        // Not while opening: the open itself reads a playlist that is due.
        if (_syncing.value != null || _state.value.loading || catalog.busy) return
        if (store.playlistRefreshHours > 0 && Refresh.due(store.syncedAt(src.id), store.playlistRefreshHours, now)) syncPlaylist(src)
        // The guide's age is read from its database, which a guide job can hold for seconds: never on the main thread
        // (it is called from the app's onStart, and froze the TV coming back from full screen).
        if (store.guideRefreshHours > 0) scope.launch { if (Refresh.due(guideUpdatedAt(), store.guideRefreshHours, now)) loadGuide(force = false) }
    }

    private fun plural(n: Int, what: String) = if (n == 1) "1 $what" else "$n ${what}s"

    fun addSource(name: String, type: SourceType, url: String, user: String, pass: String, mac: String, epgUrl: String): Source =
        catalog.addSource(name, type, url, user, pass, mac, epgUrl)

    fun removeSource(id: String) = catalog.removeSource(id)

    // ---------- keys for favourites, progress and recents ----------

    private val sid get() = _state.value.source?.id ?: "-"
    fun channelKey(c: Channel) = "ch:$sid:${c.id}"
    fun channelKeyPrefix() = "ch:$sid:"
    fun movieKey(m: Movie) = "mv:$sid:${m.id}"
    fun seriesKey(s: Series) = "se:$sid:${s.id}"
    fun episodeKey(s: Series, e: Episode) = "ep:$sid:${s.id}:${e.id}"

    /** Guide now/next for a channel: the imported guide, or the source's own short guide. */
    fun nowNext(c: Channel): List<Programme> {
        epg.key(c)?.let { k -> epg.nowNext(k).let { if (it.isNotEmpty()) return it } }
        return provider?.shortEpg(c).orEmpty().filter { it.stop > nowMs() }.take(2)
    }

    /** Built once per playlist and guide; screens asking at the same time wait for the one build. */
    private val matcherLock = Lock()
    /** Sports finds channels again (after a Fix Match pick). */
    fun forgetMatches() { matcher = null; _state.update { it.copy(epgVersion = it.epgVersion + 1) } }

    fun matcher(): Matcher = matcherLock.locked {
        val st = _state.value
        val v = st.epgVersion * 31 + st.lib.channels.size
        matcher?.let { (version, m) ->
            if (version == v) return@locked m
            // While the guide loads (in parts, each bumping its version) the index built so far is kept: rebuilding it
            // over every channel after each part kept Sports' channel lookups waiting for tens of seconds on a TV. It is
            // built again once the guide has loaded, or at once if the playlist's channels change.
            if (st.epgStatus != null && m.channelCount == st.lib.channels.size) return@locked m
        }
        Matcher(epg, st.lib.channels).also { matcher = v to it }
    }

    // ---------- Sports ----------

    /** Reloads the followed leagues' matches; skipped when the last load is younger than [minAgeMs]. */
    fun refreshSports(minAgeMs: Long = 60_000L) = sportsRepo.refresh(minAgeMs)

    /** Two weeks of [sport]'s matches, for picking its competitions and clubs (cached for an hour). */
    suspend fun sportCatalog(sport: io.github.novatv.play.sports.Sport): List<SportEvent> = sportsRepo.catalog(sport)
}
