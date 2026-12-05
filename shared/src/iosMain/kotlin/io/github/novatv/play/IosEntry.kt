package io.github.novatv.play

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ComposeUIViewController
import io.github.novatv.play.data.Channel
import io.github.novatv.play.data.Http
import io.github.novatv.play.data.PlayItem
import io.github.novatv.play.data.Programme
import io.github.novatv.play.platform.Device
import io.github.novatv.play.platform.Host
import io.github.novatv.play.platform.IO
import io.github.novatv.play.platform.nowMs
import io.github.novatv.play.ui.T
import io.github.novatv.play.ui.Text
import io.github.novatv.play.ui.clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.UIKit.UIViewController

/** Called once by the iPhone app before it shows anything. */
@OptIn(kotlin.experimental.ExperimentalNativeApi::class)
fun start() {
    // Kotlin errors nothing caught: written down (CrashLog, shown in Settings › About), then iOS closes the app.
    var previous: ReportUnhandledExceptionHook? = null
    previous = setUnhandledExceptionHook { e -> io.github.novatv.play.data.CrashLog.record(e, "iPhone"); previous?.invoke(e) }
    // Problem reports: without a model nothing is sent (the iPhone sent none before 1.9.9).
    val d = platform.UIKit.UIDevice.currentDevice
    io.github.novatv.play.data.Diag.model = "iPhone (${d.model}), iOS ${d.systemVersion}"
    io.github.novatv.play.data.Diag.facts = { io.github.novatv.play.data.Diag.model }
    App.start(IosHost)
}

/** The whole app as one view controller; the Swift side shows it full screen. */
@Suppress("FunctionName", "unused")
fun MainViewController(): UIViewController = ComposeUIViewController {
    // The phone's own layout (tabs along the bottom, upright first), drawn at the phone's own scale.
    Box(Modifier.fillMaxSize()) {
        io.github.novatv.play.ui.phone.PhoneRoot()
        IosHost.message?.let { (msg, at) ->
            LaunchedEffect(at) { delay(2500); if (IosHost.message?.second == at) IosHost.message = null }
            // Above the tab bar.
            Box(Modifier.fillMaxSize().padding(bottom = 120.dp), contentAlignment = Alignment.BottomCenter) {
                Text(msg, style = T.body, modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xE0141A28)).padding(horizontal = 20.dp, vertical = 12.dp))
            }
        }
    }
}

object IosHost : Host {
    override val device = Device.PHONE
    override val alerter: io.github.novatv.play.data.GameAlerter = IosGameAlerter
    var message by mutableStateOf<Pair<String, Long>?>(null)
    /** Set by Swift before start: the Keychain, where playlists outlive reinstalling the app. */
    var keychainSave: ((String) -> Unit)? = null
    var keychainLoad: (() -> String?)? = null
    override fun saveBackup(json: String) { keychainSave?.invoke(json) }
    override fun restoreBackup(): String? = keychainLoad?.invoke()
    override fun play(item: PlayItem) = IosPlayback.open(item)
    override val previewEngine: io.github.novatv.play.data.PreviewEngine = IosPreviewEngine
    // Full screen plays through VLC, which can't take over the preview's AVPlayer.
    override val seamlessHandover = false
    override fun toast(msg: String) { message = msg to nowMs() }
    override fun openUrl(url: String) {
        val u = platform.Foundation.NSURL.URLWithString(url) ?: return
        platform.UIKit.UIApplication.sharedApplication.openURL(u, emptyMap<Any?, Any?>(), null)
    }
}

/** What the Swift player is asked to play. */
class PlayRequest(
    val title: String,
    /** Now and next for live TV, the series for an episode. */
    val subtitle: String,
    val url: String,
    val live: Boolean,
    /** Where to resume a film or episode, in milliseconds. */
    val startMs: Long,
    val userAgent: String,
    val logo: String?,
    val bufferMs: Int,
    /** Live TV: the channel's name without its number, what is on now and next, and its category. */
    val channelName: String,
    val nowTitle: String,
    val nextTitle: String,
    /** Progress through the programme on now, 0 to 1 (-1 when unknown), and its times ("14:00 – 15:30"). */
    val nowProgress: Float,
    val nowTimes: String,
    val categoryId: String,
    val categoryName: String,
    val favourite: Boolean,
    /** The Referer the stream needs (an addon's stream), or "" for none. */
    val referer: String = "",
)

/** One programme in a channel's guide, for the Swift player's list. */
class GuideRow(val title: String, val times: String, val desc: String, val live: Boolean)

/** A channel card in "More from..." and the More Channels drawer. */
class ChannelCard(val id: String, val name: String, val logo: String?, val now: String, val playing: Boolean)

class CategoryTab(val id: String, val name: String)

/** A game in multi-view's Sports picker. */
class GameRow(val id: String, val title: String, val detail: String)

/** One Live TV group in multi-view's picker. */
class GroupRow(val id: String, val name: String, val count: Int)

/** One competition's games in multi-view's Sports picker. */
class GameGroup(val name: String, val games: List<GameRow>)

/**
 * The bridge to the Swift player: Kotlin resolves streams (Stalker portals hand out links on request), keeps watch
 * progress and zaps through channels; Swift shows the picture and the controls. Blocking calls (guide, lists) are
 * meant for a background queue.
 */
object IosPlayback {
    /** Set by Swift: shows (or switches) the player. */
    var presenter: ((PlayRequest) -> Unit)? = null
    /** Set by Swift: a stream could not be opened. */
    var failed: ((String) -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var item: PlayItem? = null
    private var index = 0

    fun open(it: PlayItem) {
        item = it
        index = (it as? PlayItem.Live)?.channelIndex ?: 0
        resolve()
    }

    /** Next (+1) or previous (-1) channel. */
    fun zap(delta: Int) {
        val l = item as? PlayItem.Live ?: return
        index = (index + delta).mod(l.channels.size)
        resolve()
    }

    fun isLive(): Boolean = item is PlayItem.Live

    private fun channel() = (item as? PlayItem.Live)?.let { it.channels.getOrNull(index) }

    /** Today's and tomorrow's programmes on the channel playing. */
    fun guide(): List<GuideRow> {
        val c = channel() ?: return emptyList()
        val key = App.repo.epg.key(c) ?: return emptyList()
        val now = nowMs()
        return App.repo.epg.programmes(key, now - 3600_000L, now + 24 * 3600_000L).filter { it.stop > now - 60_000L }.map { p ->
            GuideRow(p.title, "${clock(p.start)} – ${clock(p.stop)}", p.desc.orEmpty(), now in p.start until p.stop)
        }
    }

    /** The live categories, in the playlist's order. */
    fun categories(): List<CategoryTab> = App.repo.state.value.lib.liveCategories.map { CategoryTab(it.id, it.name) }

    /** Channels of [categoryId], with what is on now (the first [withGuide] look up the guide). */
    fun channelsIn(categoryId: String, withGuide: Int = 40): List<ChannelCard> {
        val list = App.repo.state.value.index?.channelsByCat?.get(categoryId).orEmpty()
        val playing = channel()?.id
        return list.mapIndexed { i, c ->
            val now = if (i < withGuide) try { App.repo.nowNext(c).firstOrNull()?.title.orEmpty() } catch (e: Exception) { "" } else ""
            ChannelCard(c.id, c.name, c.logo, now, c.id == playing)
        }
    }

    /** Plays channel [channelId] of [categoryId]; zapping then moves through that category. */
    fun playIn(categoryId: String, channelId: String) {
        val list = App.repo.state.value.index?.channelsByCat?.get(categoryId) ?: return
        val i = list.indexOfFirst { it.id == channelId }
        if (i < 0) return
        item = PlayItem.Live(list, i)
        index = i
        resolve()
    }

    // Multi-view: up to MultiView.MAX channels of the list playing, each with its own VLC player on the Swift side.

    /** The channels of the list playing (the category zapped through), for picking multi-view screens. */
    fun multiChannels(): List<ChannelCard> {
        val l = item as? PlayItem.Live ?: return emptyList()
        return l.channels.mapIndexed { i, c -> ChannelCard(c.id, "${if (c.number > 0) "${c.number}  " else ""}${c.name}", c.logo, "", i == index) }
    }

    fun currentIndex(): Int = index

    /**
     * The stream address of channel [position] of that list: the HD version of a 4K channel when the playlist has one
     * (a small screen loses nothing, and it needs a quarter of the memory and bandwidth). Blocking: call off the main queue.
     */
    fun multiUrl(position: Int): String? {
        val l = item as? PlayItem.Live ?: return null
        val c = l.channels.getOrNull(position) ?: return null
        val stream = io.github.novatv.play.data.HdTwin.of(c, App.repo.state.value.lib.channels) ?: c
        return try { App.repo.provider?.liveUrl(stream) } catch (e: Exception) { null }
    }

    /** Whether channel [position] plays its HD version in multi-view. Blocking. */
    fun multiIsHd(position: Int): Boolean {
        val c = (item as? PlayItem.Live)?.channels?.getOrNull(position) ?: return false
        return io.github.novatv.play.data.HdTwin.of(c, App.repo.state.value.lib.channels) != null
    }

    /** Games on now and in the next 12 hours, live ones first, for adding a screen from Sports. */
    fun multiGames(): List<GameRow> {
        App.repo.sportsRepo.refresh()
        val now = nowMs()
        return App.repo.sports.value.events
            .filter { it.state == io.github.novatv.play.sports.State.LIVE || (it.state == io.github.novatv.play.sports.State.PRE && it.start - now < 12 * 3600_000L) }
            .sortedWith(compareBy({ it.state != io.github.novatv.play.sports.State.LIVE }, { it.start }))
            .map { GameRow(it.id, it.title, (if (it.state == io.github.novatv.play.sports.State.LIVE) "LIVE · ${it.detail}" else clock(it.start)) + " · ${it.league.name}") }
    }

    /** The same games by competition, as the Sports tab groups them ("Football · Premier League"). */
    fun multiGameGroups(): List<GameGroup> {
        App.repo.sportsRepo.refresh()
        val now = nowMs()
        val live = io.github.novatv.play.sports.State.LIVE
        val events = App.repo.sports.value.events
            .filter { it.state == live || (it.state == io.github.novatv.play.sports.State.PRE && it.start - now < 12 * 3600_000L) }
        return io.github.novatv.play.sports.MySports.grouped(events).flatMap { sg ->
            sg.comps.map { c ->
                GameGroup("${sg.sport.label} · ${c.name}", c.games.map {
                    GameRow(it.id, it.title, if (it.state == live) "LIVE · ${it.detail}" else clock(it.start))
                })
            }
        }
    }

    /** A game's title by its id ("" when it is gone), for naming a screen's game. */
    fun gameTitle(gameId: String): String = App.repo.sports.value.events.firstOrNull { it.id == gameId }?.title.orEmpty()

    private var gameChannels: List<Channel> = emptyList()

    /** The user's channels showing game [gameId]. Blocking: call off the main queue. */
    fun multiGameChannels(gameId: String): List<ChannelCard> {
        val e = App.repo.sports.value.events.firstOrNull { it.id == gameId } ?: return emptyList()
        val m = App.repo.matcher()
        val mine = (m.airings(e, limit = 150) + m.airings(e, io.github.novatv.play.sports.Broadcasters.forEvent(e), limit = 150))
            .map { it.channel }
        // The addons' streams of this game too, after your channels: those whose check passes within 20 seconds.
        val addons = runCatching {
            kotlinx.coroutines.runBlocking(IO) {
                var last = emptyList<io.github.novatv.play.sports.Airing>()
                kotlinx.coroutines.withTimeoutOrNull(20_000L) { io.github.novatv.play.data.Addons.airingsFlow(e).collect { last = it } }
                last.map { it.channel }
            }
        }.getOrDefault(emptyList())
        gameChannels = (mine + addons).distinctBy { it.id }
        return gameChannels.map { ChannelCard(it.id, it.name, it.logo, "", false) }
    }

    private var groupCache: List<io.github.novatv.play.ui.Group> = emptyList()

    /** Live TV's groups, as its tab lists them. Blocking: call off the main queue. */
    fun multiGroups(): List<GroupRow> {
        groupCache = io.github.novatv.play.ui.liveGroups(App.repo.state.value.lib).filter { it.channels.isNotEmpty() }
        return groupCache.map { GroupRow(it.id, it.name, it.channels.size) }
    }

    /** Group [groupId]'s channels (empty when it's gone). */
    fun multiGroupChannels(groupId: String): List<ChannelCard> {
        if (groupCache.isEmpty()) multiGroups()
        return groupCache.firstOrNull { it.id == groupId }?.channels.orEmpty()
            .map { ChannelCard(it.id, "${if (it.number > 0) "${it.number}  " else ""}${it.name}", it.logo, "", false) }
    }

    /** The group channel [position] of the list playing belongs to (its category). */
    fun multiChannelGroup(position: Int): String = (item as? PlayItem.Live)?.channels?.getOrNull(position)?.categoryId.orEmpty()

    /** The id of channel [position] of the list playing. */
    fun multiChannelId(position: Int): String = (item as? PlayItem.Live)?.channels?.getOrNull(position)?.id.orEmpty()

    /** Channel [channelId] from a game's or a group's list joins the list playing (once); returns its position there. */
    fun multiAddGameChannel(channelId: String): Int {
        val l = item as? PlayItem.Live ?: return -1
        l.channels.indexOfFirst { it.id == channelId }.takeIf { it >= 0 }?.let { return it }
        val c = gameChannels.firstOrNull { it.id == channelId }
            ?: groupCache.firstNotNullOfOrNull { g -> g.channels.firstOrNull { it.id == channelId } } ?: return -1
        item = PlayItem.Live(l.channels + c, index)
        return l.channels.size
    }

    /** A warning when the playlist allows fewer streams than [screens]. Blocking. */
    fun multiLimitWarning(screens: Int): String? = io.github.novatv.play.data.MultiView.limitWarning(screens)

    fun maxScreens(): Int = io.github.novatv.play.data.MultiView.MAX
    fun warnAfter(): Int = io.github.novatv.play.data.MultiView.WARN_AFTER
    fun stallMs(): Long = io.github.novatv.play.data.MultiView.STALL_MS
    fun retryDelayMs(failures: Int): Long = io.github.novatv.play.data.MultiView.retryDelay(failures)
    fun userAgent(): String = Http.UA
    fun bufferMs(): Int = App.store.bufferMs

    // Player settings (Settings › Player, Movies & Series), read by the Swift player each time it opens a stream.
    fun subtitleSize(): String = App.store.subtitleSize
    fun subtitleBackground(): String = App.store.subtitleBackground
    fun subtitlePosition(): String = App.store.subtitlePosition
    fun defaultAspect(): String = App.store.defaultAspect
    fun playerClock(): Boolean = App.store.playerClock
    /** The time now, in the app's clock format. */
    fun clockNow(): String = clock(nowMs())

    /** Back from multi-view: the full player carries on with channel [position] of the list. */
    fun playIndex(position: Int) {
        val l = item as? PlayItem.Live ?: return
        index = position.mod(l.channels.size)
        resolve()
    }

    /** Adds or removes the channel playing from favourites; returns whether it is one now. */
    fun toggleFavourite(): Boolean {
        val c = channel() ?: return false
        return App.store.toggleFavourite(App.repo.channelKey(c))
    }

    fun saveProgress(posMs: Long, durMs: Long) {
        val v = item as? PlayItem.Vod ?: return
        if (durMs <= 0) return
        App.store.saveProgress(v.key, v.title, v.movie?.poster ?: v.series?.poster, posMs, durMs)
    }

    /** A film or episode reached its end: the next episode starts, if there is one. Returns false when nothing follows. */
    fun ended(durMs: Long): Boolean {
        val v = item as? PlayItem.Vod ?: return false
        saveProgress(durMs, durMs)
        if (!App.store.autoNextEpisode) return false
        val next = v.nextEpisodes.firstOrNull() ?: return false
        val s = v.series ?: return false
        open(PlayItem.Vod(App.repo.episodeKey(s, next), "${s.name} · S${next.season} E${next.number}", episode = next, series = s,
            nextEpisodes = v.nextEpisodes.drop(1)))
        return true
    }

    private fun resolve() {
        val it = item ?: return
        val i = index
        scope.launch {
            val url = withContext(IO) {
                try {
                    val p = App.repo.provider ?: return@withContext null
                    when (it) {
                        is PlayItem.Live -> p.liveUrl(it.channels[i])
                        is PlayItem.Vod -> it.movie?.let { m -> p.movieUrl(m) } ?: p.episodeUrl(it.series!!, it.episode!!)
                    }
                } catch (e: Exception) { null }
            }
            if (url == null) { failed?.invoke("This stream could not be opened"); return@launch }
            val req = when (it) {
                is PlayItem.Live -> {
                    val c = it.channels[i]
                    App.store.addRecentChannel(App.repo.channelKey(c)); App.store.lastChannel = App.repo.channelKey(c)
                    val nn: List<Programme> = withContext(IO) { try { App.repo.nowNext(c) } catch (e: Exception) { emptyList() } }
                    val p = nn.firstOrNull(); val n = nn.getOrNull(1)
                    val now = nowMs()
                    val cat = App.repo.state.value.lib.liveCategories.firstOrNull { k -> k.id == c.categoryId }?.name.orEmpty()
                    PlayRequest("${c.number}  ${c.name}", p?.let { q -> "${clock(q.start)} – ${clock(q.stop)}  ${q.title}" } ?: "No information",
                        url, true, 0L, streamUa(url), c.logo, App.store.bufferMs,
                        c.name, p?.title ?: "No information", n?.let { q -> "Next  ${clock(q.start)}  ${q.title}" } ?: "No information",
                        p?.let { q -> ((now - q.start).toFloat() / (q.stop - q.start).coerceAtLeast(1)).coerceIn(0f, 1f) } ?: -1f,
                        p?.let { q -> "${clock(q.start)} – ${clock(q.stop)}" }.orEmpty(),
                        c.categoryId, cat, App.store.isFavourite(App.repo.channelKey(c)), streamReferer(url))
                }
                is PlayItem.Vod -> PlayRequest(it.title, it.series?.name ?: "", url, false, App.store.progress(it.key)?.first ?: 0L,
                    Http.UA, it.movie?.poster ?: it.series?.poster, App.store.bufferMs,
                    it.title, it.series?.name ?: "", "", -1f, "", "", "", false)
            }
            presenter?.invoke(req)
        }
    }
}


/** The User-Agent a stream is opened with: an addon stream's own if it names one, else the app's. */
internal fun streamUa(url: String): String =
    io.github.novatv.play.data.StreamHeaders.forUrl(url)?.entries?.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: Http.UA

/** The Referer an addon stream needs, or "". */
internal fun streamReferer(url: String): String =
    io.github.novatv.play.data.StreamHeaders.forUrl(url)?.entries?.firstOrNull { it.key.equals("Referer", true) || it.key.equals("Referrer", true) }?.value.orEmpty()
