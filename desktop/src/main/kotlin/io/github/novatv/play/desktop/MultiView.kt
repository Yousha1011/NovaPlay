@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package io.github.novatv.play.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.List
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.novatv.play.App
import io.github.novatv.play.data.MultiView
import io.github.novatv.play.data.PlayItem
import io.github.novatv.play.platform.IO
import io.github.novatv.play.ui.C
import io.github.novatv.play.ui.Logo
import io.github.novatv.play.ui.Pill
import io.github.novatv.play.ui.Spinner
import io.github.novatv.play.ui.T
import io.github.novatv.play.ui.Text
import io.github.novatv.play.ui.Tile
import io.github.novatv.play.ui.arrowKeysMoveFocus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.embedded.EmbeddedMediaPlayer

/** What happens to multi-view's screens, for working out why one stops: %TEMP%\novaplay-multiview.log, when NOVAPLAY_LOG is set. */
internal fun multiLog(msg: String) {
    if (System.getenv("NOVAPLAY_LOG") == null) return
    runCatching { java.io.File(System.getProperty("java.io.tmpdir"), "novaplay-multiview.log").appendText("${java.time.LocalTime.now().withNano(0)} $msg\n") }
}

/** A VLC player drawing into its own frames. */
private class Vlcp(val frames: Frames = Frames(1920)) {
    val player: EmbeddedMediaPlayer = Vlc.factory.mediaPlayers().newEmbeddedMediaPlayer().also {
        it.videoSurface().set(Vlc.factory.videoSurfaces().newVideoSurface(frames.format, frames.render, true))
    }
    @Volatile var dropped = false
    init { AutoTest.vlcCreated.incrementAndGet() }
    /** The mute last asked of VLC (VLC's own read-back isn't reliable on Windows). */
    @Volatile var muted = false
        private set
    fun mute(on: Boolean) { muted = on; player.audio().isMute = on }
    private val stats = uk.co.caprica.vlcj.media.MediaStatistics()

    /**
     * Bytes of the stream played so far (stops growing when the server closes it). The demuxer's count: with HLS the
     * input count only covers the playlist file, so it never grows.
     */
    fun bytesRead(): Int = runCatching { if (player.media().info().statistics(stats)) stats.demuxBytesRead() else -1 }.getOrDefault(-1)

    fun release() { runCatching { player.controls().stop() }; runCatching { player.release() }; AutoTest.vlcReleased.incrementAndGet() }
}

/**
 * One multi-view screen: its VLC player and picture. VLC's events only raise flags (calling the player from its own
 * event thread can deadlock it); the screen's loop acts on them.
 *
 * Servers that allow fewer streams than screens close the extra ones every half minute or so. VLC still plays what it
 * has cached, so as soon as the stream stops arriving a [standby] player opens the channel again, paused, and takes over
 * the screen when the cache runs out: the picture carries on.
 */
private class VlcScreen(var channel: Int) {
    var current by mutableStateOf(Vlcp())
    var standby: Vlcp? = null
    var buffering by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var failures = 0
    /** When it was (re)opened, to give a new stream time before the frozen-picture check. */
    var openedAt = 0L
    /** Playing the HD version of a 4K channel. */
    var hd by mutableStateOf(false)
    /** The game its channel was picked for in Sports (offered first when changing the channel); null from Live TV. */
    var game by mutableStateOf<io.github.novatv.play.sports.SportEvent?>(null)
    /** The Live TV group its channel was picked from (offered again when changing it); null from Sports. */
    var group: String? = null
    /** When the picture started (0 until it has), and when the stream last grew. */
    var playingSince = 0L
    var lastBytes = 0
    var bytesAt = 0L

    val player get() = current.player
    val frames get() = current.frames

    init { listen(current) }

    fun listen(v: Vlcp) {
        v.player.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            // VLC reports "playing" (and a full cache) before a reopened stream has its first frame, while the screen
            // still shows the old one: the status stays until the screen's loop sees a new frame.
            override fun buffering(mediaPlayer: MediaPlayer, newCache: Float) {
                if (v === current) { if (newCache < 100f) buffering = true else if (playingSince > 0) buffering = false }
            }
            override fun error(mediaPlayer: MediaPlayer) { multiLog("channel $channel: stream error"); v.dropped = true }
            override fun finished(mediaPlayer: MediaPlayer) { multiLog("channel $channel: stream ended"); v.dropped = true }
        })
    }

    fun release() { current.release(); standby?.release(); standby = null }
}

/**
 * Two to four live channels at once, in a grid. A click picks the screen with sound; double-click watches it full
 * screen. Every screen reconnects on its own when its stream drops or its picture freezes. [onExit] gets the channel
 * to carry on with full screen.
 */
@Composable
fun MultiScreen(live: PlayItem.Live, first: Int, onExit: (io.github.novatv.play.data.Channel) -> Unit) {
    // The channels screens play: the list being zapped, plus any picked from Sports.
    val chans = remember { mutableStateListOf<io.github.novatv.play.data.Channel>().apply { addAll(live.channels) } }
    /** A Sports channel joins the list (once) so a screen can hold it by position. */
    fun indexOf(ch: io.github.novatv.play.data.Channel): Int = chans.indexOfFirst { it.id == ch.id }.takeIf { it >= 0 } ?: run { chans.add(ch); chans.lastIndex }
    /** In multi-view a 4K channel plays its HD version, when the playlist has one. Blocking. */
    fun streamFor(ch: io.github.novatv.play.data.Channel) = io.github.novatv.play.data.HdTwin.of(ch, App.repo.state.value.lib.channels) ?: ch
    // The channel playing goes on the first screen, remembering its group; the second stays empty until one is picked.
    val screens = remember { mutableStateListOf(VlcScreen(first).also { it.group = live.channels.getOrNull(first)?.categoryId }) }
    var active by remember { mutableIntStateOf(0) }
    /** The channel list is open for screen [picking], or for a new screen when it's -1; null when closed. */
    // Multi-view opens with the picker up for the second screen.
    var picking by remember { mutableStateOf<Int?>(-1) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }

    // A few seconds of cache at least, so a closed stream plays on while the next one opens.
    val opts = arrayOf(":http-user-agent=${io.github.novatv.play.data.Http.UA}", ":network-caching=${App.store.bufferMs.coerceIn(5000, 15000)}", ":adaptive-maxheight=1080")
    fun open(s: VlcScreen, quiet: Boolean = false) {
        s.current.dropped = false; s.openedAt = System.currentTimeMillis(); s.playingSince = 0L; s.lastBytes = 0; s.bytesAt = s.openedAt
        if (!quiet) { s.error = null; s.buffering = true }
        s.frames.lastFrameAt = 0L
        scope.launch {
            val stream = withContext(IO) { streamFor(chans[s.channel]) }
            s.hd = stream.id != chans[s.channel].id
            val url = withContext(IO) { try { App.repo.provider?.liveUrl(stream)?.let(AutoTest::stream) } catch (e: Exception) { null } }
            if (s !in screens) return@launch
            if (url == null) { s.current.dropped = true; return@launch }
            val v = s.current
            Vlc.later { v.player.media().play(url, *opts, *vlcHeaders(url)) }
        }
    }
    /** Opens [s]'s channel again in a paused standby player, ready to take over. */
    fun openStandby(s: VlcScreen) {
        if (s.standby != null) return
        val sb = Vlcp()
        s.listen(sb)
        s.standby = sb
        scope.launch {
            val url = withContext(IO) { try { App.repo.provider?.liveUrl(streamFor(chans[s.channel]))?.let(AutoTest::stream) } catch (e: Exception) { null } }
            if (url == null || s.standby !== sb) return@launch
            Vlc.later { sb.player.media().play(url, *opts, *vlcHeaders(url), ":start-paused") }
        }
    }
    /** The standby takes over [s]: its picture carries on from the old one's last frame. */
    fun handOver(s: VlcScreen, now: Long) {
        val sb = s.standby ?: return
        val old = s.current
        s.standby = null
        s.current = sb
        sb.mute(screens.indexOf(s) != active)
        sb.player.controls().play()
        s.openedAt = now; s.playingSince = now; s.lastBytes = 0; s.bytesAt = now
        s.buffering = false; s.error = null
        multiLog("channel ${s.channel}: handed over")
        Vlc.later { old.release() }
    }
    fun sound(a: Int) {
        active = a.coerceIn(0, screens.lastIndex)
        screens.forEachIndexed { i, s -> s.current.mute(i != active) }
    }
    var limitWarned by remember { mutableStateOf(false) }
    /** A screen keeps failing: when the playlist's stream limit may be why, say so (once). */
    fun warnLimit() {
        if (limitWarned) return
        limitWarned = true
        val n = screens.size
        scope.launch { withContext(IO) { MultiView.limitWarning(n) }?.let { Desktop.toast(it) } }
    }
    fun add(channel: Int, game: io.github.novatv.play.sports.SportEvent? = null, group: String? = null) {
        if (screens.size >= MultiView.MAX) return
        val s = VlcScreen(channel.mod(chans.size)).also { it.game = game; it.group = group }
        screens.add(s); open(s); sound(screens.lastIndex)
    }
    fun change(i: Int, channel: Int, game: io.github.novatv.play.sports.SportEvent? = screens.getOrNull(i)?.game, group: String? = screens.getOrNull(i)?.group) {
        val s = screens.getOrNull(i) ?: return
        s.channel = channel.mod(chans.size); s.failures = 0; s.game = game; s.group = group
        open(s)
    }
    fun remove(i: Int) {
        if (screens.size <= 1) { onExit(chans[screens[0].channel]); return }
        if (screens.size <= 2) { onExit(chans[screens[if (i == 0) 1 else 0].channel]); return }
        screens.removeAt(i).let { s -> Vlc.later { s.release() } }
        sound(minOf(active, screens.lastIndex))
    }

    DisposableEffect(Unit) {
        screens.forEach { open(it) }
        sound(0)
        // Development only: what the test driver reads (see AutoTest); read only.
        if (AutoTest.scenario != null) AutoTest.multiDo = AutoTest.MultiActions(
            add = { add((screens[active].channel + screens.size).mod(chans.size)) },
            changeNext = { i -> change(i, screens[i].channel + 1) },
            remove = { i -> remove(i) },
        )
        if (AutoTest.scenario != null) AutoTest.multi = {
            AutoTest.MultiState(active, picking, screens.map { s ->
                AutoTest.ScreenState(chans.getOrNull(s.channel)?.name ?: "?", s.current.muted,
                    s.buffering, s.error, s.playingSince > 0, s.hd,
                    System.currentTimeMillis().let { t -> "frameAge=${if (s.frames.lastFrameAt == 0L) "none" else "${(t - s.frames.lastFrameAt) / 1000}s"} " +
                        "still=${if (s.frames.changedAt == 0L) "none" else "${(t - s.frames.changedAt) / 1000}s"} " +
                        "time=${runCatching { s.player.status().time() }.getOrNull()} shown=${s.frames.displayed} lum=${s.frames.brightness} " +
                        "src=${runCatching { s.player.media().info().mrl()?.let { m -> if (m.startsWith("http://127.0.0.1")) "relay" else "direct" } }.getOrNull()} " +
                        "video=${runCatching { s.player.media().info().videoTracks().joinToString { v -> "${v.codecName()} ${v.width()}x${v.height()}" } }.getOrNull()} audio=${runCatching { s.player.media().info().audioTracks().size }.getOrNull()} " +
                        "err=${s.error} buf=${s.buffering} since=${if (s.playingSince > 0) (t - s.playingSince) / 1000 else -1} " +
                        "vlc=${runCatching { s.player.status().state() }.getOrNull()} bytes=${s.current.bytesRead()} " +
                        "standby=${s.standby?.let { sb -> "${runCatching { sb.player.status().state() }.getOrNull()}/frame=${sb.frames.lastFrameAt > 0}/bytes=${sb.bytesRead()}" } ?: "-"}" })
            })
        }
        onDispose { AutoTest.multi = null; AutoTest.multiDo = null; screens.toList().forEach { s -> Vlc.later { s.release() } }; screens.clear() }
    }
    // The watchdog: a dropped stream reconnects after a short wait (longer after each failure in a row); a picture that
    // stops changing for too long, or never starts, is opened again.
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            val now = System.currentTimeMillis()
            for (s in screens.toList()) {
                val last = maxOf(s.frames.lastFrameAt, s.openedAt)
                if (s.playingSince == 0L && s.frames.lastFrameAt > s.openedAt) { s.playingSince = now; s.buffering = false; s.error = null }
                // The stream stopped arriving after playing a while: the server closed it. Open the next one now.
                val bytes = s.current.bytesRead()
                if (bytes > s.lastBytes) { s.lastBytes = bytes; s.bytesAt = now }
                else if (s.standby == null && s.playingSince > 0 && now - s.playingSince > MultiView.SEAMLESS_AFTER_MS && now - s.bytesAt > 1500) {
                    multiLog("channel ${s.channel}: cut off, opening the next stream")
                    openStandby(s)
                }
                s.standby?.let { sb -> if (sb.dropped) { s.standby = null; Vlc.later { sb.release() } } }
                // Only a standby that has its picture can take over; one still opening would leave the screen on a
                // player that never starts. It's let go, and the screen reconnects with its status showing.
                val ready = s.standby?.let { it.frames.lastFrameAt > 0 } == true
                if ((s.current.dropped || now - last > MultiView.STALL_MS) && s.standby != null && !ready) {
                    s.standby?.let { sb -> s.standby = null; Vlc.later { sb.release() } }
                }
                val wasPlaying = s.playingSince > 0 && now - s.playingSince > MultiView.SEAMLESS_AFTER_MS
                when {
                    (s.current.dropped || now - last > MultiView.STALL_MS) && ready -> handOver(s, now)
                    s.current.dropped && wasPlaying -> { s.failures = 0; open(s, quiet = true); s.buffering = true }
                    s.current.dropped -> {
                        s.failures++
                        if (s.failures == MultiView.WARN_AFTER) warnLimit()
                        s.error = "Reconnecting…"
                        s.current.dropped = false
                        val wait = MultiView.retryDelay(s.failures)
                        s.openedAt = now + wait
                        launch { delay(wait); if (s in screens) open(s) }
                    }
                    now - last > MultiView.STALL_MS -> { multiLog("channel ${s.channel}: picture frozen, reopening"); s.error = "Reconnecting…"; open(s) }
                    s.frames.lastFrameAt > s.openedAt -> s.failures = 0
                }
            }
        }
    }
    LaunchedEffect(picking) { if (picking == null) repeat(5) { try { focus.requestFocus(); return@LaunchedEffect } catch (e: Exception) { delay(60) } } }

    val n = screens.size
    // While a screen is being added, an empty panel holds its place.
    val adding = picking == -1 && n < MultiView.MAX
    val (cols, rows) = MultiView.grid(maxOf(2, n + if (adding) 1 else 0))
    Box(Modifier.fillMaxSize().background(Color.Black).focusRequester(focus).focusable()
        .onKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown || picking != null) return@onKeyEvent false
            when (e.key) {
                Key.Escape, Key.Backspace -> { onExit(chans[screens[active].channel]); true }
                Key.DirectionLeft -> { sound((active - 1).mod(n)); true }
                Key.DirectionRight -> { sound((active + 1).mod(n)); true }
                Key.DirectionUp -> { if (active - cols >= 0) sound(active - cols); true }
                Key.DirectionDown -> { if (active + cols < n) sound(active + cols); true }
                Key.PageUp -> { change(active, screens[active].channel - 1); true }
                Key.PageDown -> { change(active, screens[active].channel + 1); true }
                else -> false
            }
        }) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Each screen is 16:9 and as big as fits; a third one sits in the middle of the second row.
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                val gap = 10.dp
                val tileW = minOf((maxWidth - gap * (cols - 1)) / cols, (maxHeight - gap * (rows - 1)) / rows * (16f / 9f))
                val tileH = tileW * (9f / 16f)
                Column(verticalArrangement = Arrangement.spacedBy(gap), horizontalAlignment = Alignment.CenterHorizontally) {
                for (r in 0 until rows) Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    for (col in 0 until cols) {
                        val i = r * cols + col
                        val s = screens.getOrNull(i)
                        if (s == null) {
                            if (adding && i == n) Box(Modifier.size(tileW, tileH).clip(RoundedCornerShape(10.dp)).background(Color(0xFF0B0E13))
                                .border(3.dp, C.accent, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                                Text("Pick a channel for this screen", style = T.small.copy(color = C.dim))
                            }
                            continue
                        }
                        key(System.identityHashCode(s)) {
                            val c = chans.getOrNull(s.channel)
                            Box(Modifier.size(tileW, tileH).clip(RoundedCornerShape(10.dp)).background(Color(0xFF0B0E13))
                                .border(if (active == i) 3.dp else 1.dp, if (active == i) C.accent else C.line, RoundedCornerShape(10.dp))
                                .pointerInput(i) { detectTapGestures(onTap = { sound(i) }, onDoubleTap = { onExit(chans[s.channel]) }) }) {
                                VideoCanvas(s.current.frames, Modifier.fillMaxSize().padding(3.dp))
                                if (s.error != null) Text(s.error!!, style = T.small.copy(color = C.text), modifier = Modifier.align(Alignment.Center))
                                else if (s.buffering) Spinner(Modifier.align(Alignment.Center), size = 36.dp)
                                if (c != null) Row(Modifier.align(Alignment.BottomStart).fillMaxWidth()
                                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))).padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    if (c.number > 0) { Text("${c.number}", style = T.body); Spacer(Modifier.width(8.dp)) }
                                    Text(c.name, style = T.small.copy(color = C.text), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)); io.github.novatv.play.ui.LangTag(c)
                                    if (s.hd) { Spacer(Modifier.width(8.dp)); Text("HD", style = T.tiny.copy(color = C.accent)) }
                                    if (active == i) Text("♪", style = T.h2.copy(color = C.accent))
                                }
                            }
                        }
                    }
                }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill("Back", onClick = { onExit(chans[screens[active].channel]) }, icon = Icons.AutoMirrored.Rounded.ArrowBack)
                if (n < MultiView.MAX) Pill("Add a screen", onClick = { picking = -1 }, icon = Icons.Rounded.Add, primary = true)
                Pill("Change channel", onClick = { picking = active }, icon = Icons.Rounded.List)
                Pill("Remove this screen", onClick = { remove(active) }, icon = Icons.Rounded.Close)
                Pill("Full screen", onClick = { onExit(chans[screens[active].channel]) }, icon = Icons.Rounded.Fullscreen)
                Spacer(Modifier.weight(1f))
                Text("Click: sound · Double-click: full screen · ←→↑↓ choose · PgUp/PgDn zap · Esc back", style = T.tiny)
            }
        }
        picking?.let { target ->
            val s = if (target >= 0) screens.getOrNull(target) else null
            ScreenPicker(if (target < 0) "Add a screen" else "Change this screen",
                screenGame = s?.game, screenGroup = s?.group, current = s?.let { chans.getOrNull(it.channel)?.id },
                onPick = { ch, g, grp -> picking = null; val at = indexOf(ch); if (target < 0) add(at, g, grp) else change(target, at, g, grp) },
                // Leaving the very first pick (no second screen yet) goes back to full screen.
                onCancel = { picking = null; if (screens.size < 2) onExit(chans[screens[0].channel]) })
        }
    }
}

/**
 * Adding or changing a screen: Live TV (a group, then its channels) or Sports (a game, then the channels and addons
 * showing it). A screen picked from Sports opens Sports on its game, and one picked from Live TV opens Live TV on its
 * group; Back from there goes up a level, to pick another game or group.
 */
@Composable
private fun ScreenPicker(title: String, screenGame: io.github.novatv.play.sports.SportEvent?, screenGroup: String?, current: String?,
                         onPick: (io.github.novatv.play.data.Channel, io.github.novatv.play.sports.SportEvent?, String?) -> Unit, onCancel: () -> Unit) {
    var source by remember { mutableStateOf<String?>(null) }
    var game by remember { mutableStateOf<io.github.novatv.play.sports.SportEvent?>(null) }
    var group by remember { mutableStateOf<String?>(null) }
    val back = {
        when {
            game != null -> game = null
            group != null -> group = null
            source != null -> source = null
            else -> onCancel()
        }
    }
    when (source) {
        null -> Box(Modifier.fillMaxSize().background(Color(0x99000000)).pointerInput(Unit) { detectTapGestures(onTap = { onCancel() }) }
            .pickerKeys(onCancel),
            contentAlignment = Alignment.Center) {
            Column(Modifier.clip(RoundedCornerShape(18.dp)).background(Color(0xF00A0E17)).pointerInput(Unit) { detectTapGestures { } }.padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, style = T.h1)
                Spacer(Modifier.height(6.dp))
                Text("Pick a channel, or a game and the channel showing it", style = T.small)
                Spacer(Modifier.height(22.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Pill("Live TV", onClick = { source = "live"; group = screenGroup }, modifier = Modifier.takesFocus(), icon = Icons.Rounded.LiveTv, primary = true)
                    Pill("Sports", onClick = { source = "sports"; game = screenGame }, icon = Icons.Rounded.SportsSoccer)
                    Pill("Cancel", onClick = onCancel)
                }
            }
        }
        "live" -> GroupPicker(group, current, { group = it }, { ch -> onPick(ch, null, group) }, back)
        else -> GamePicker(game, { game = it }, { ch -> onPick(ch, game, null) }, back)
    }
}

/** Games on now and in the next 12 hours (live first); with one chosen, the user's channels showing it. */
@Composable
private fun GamePicker(game: io.github.novatv.play.sports.SportEvent?, choose: (io.github.novatv.play.sports.SportEvent) -> Unit,
                       onPick: (io.github.novatv.play.data.Channel) -> Unit, onBack: () -> Unit) {
    val sports by App.repo.sports.collectAsState()
    LaunchedEffect(Unit) { App.repo.sportsRepo.refresh() }
    Box(Modifier.fillMaxSize().background(Color(0x99000000)).pointerInput(Unit) { detectTapGestures(onTap = { onBack() }) }
        .pickerKeys(onBack)) {
        Column(Modifier.width(560.dp).fillMaxHeight().background(Color(0xF00A0E17)).pointerInput(Unit) { detectTapGestures { } }) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(game?.title ?: "Pick a game", style = T.h2, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Pill("Back", onClick = onBack, modifier = Modifier.takesFocus(), icon = Icons.AutoMirrored.Rounded.ArrowBack)
            }
            if (game == null) {
                val now = System.currentTimeMillis()
                val games = remember(sports.events) {
                    sports.events.filter { it.state == io.github.novatv.play.sports.State.LIVE ||
                        (it.state == io.github.novatv.play.sports.State.PRE && it.start - now < 12 * 3600_000L) }
                        .sortedWith(compareBy({ it.state != io.github.novatv.play.sports.State.LIVE }, { it.start }))
                }
                if (games.isEmpty()) Text(if (sports.loading) "Loading games…" else "No games on now or in the next 12 hours", style = T.small, modifier = Modifier.padding(16.dp))
                // In competitions, as in the Sports tab; a competition's header folds it away.
                val groups = remember(games) { io.github.novatv.play.sports.MySports.grouped(games) }
                var folded by remember { mutableStateOf(setOf<String>()) }
                LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                  for (sg in groups) {
                    if (groups.size > 1) item(key = "sport:${sg.sport.name}") {
                        Text(sg.sport.label.uppercase(), style = T.small.copy(color = C.dim),
                            modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))
                    }
                    for (cg in sg.comps) {
                    val fold = "${sg.sport.name}:${cg.name}"
                    val open = fold !in folded
                    item(key = "comp:$fold") {
                        // A competition's header: a filled bar with an accent edge, so it reads apart from its games.
                        Tile({ folded = if (open) folded + fold else folded - fold }, Modifier.fillMaxWidth().padding(top = 8.dp).height(44.dp),
                            shape = RoundedCornerShape(8.dp), scale = 1.01f, color = C.accent.copy(alpha = 0.16f)) {
                            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.width(4.dp).fillMaxHeight().background(C.accent))
                                Spacer(Modifier.width(12.dp))
                                Text(if (open) "▾" else "▸", style = T.body.copy(color = C.accent))
                                Spacer(Modifier.width(10.dp))
                                Text(cg.name, style = T.body.copy(color = C.accent, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text(if (cg.games.size == 1) "1 game" else "${cg.games.size} games", style = T.small)
                                Spacer(Modifier.width(12.dp))
                            }
                        }
                    }
                    if (open) itemsIndexed(cg.games, key = { _, g -> "game:$fold:${g.id}" }) { _, g ->
                        val live = g.state == io.github.novatv.play.sports.State.LIVE
                        // Games sit indented under their competition.
                        Tile({ choose(g) }, Modifier.padding(start = 20.dp).fillMaxWidth().height(60.dp), shape = RoundedCornerShape(10.dp), scale = 1.02f, color = Color.Transparent) {
                            Column(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalArrangement = Arrangement.Center) {
                                Text(g.title, style = T.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (live) "LIVE · ${g.detail}" else io.github.novatv.play.ui.clock(g.start),
                                    style = T.tiny.copy(color = if (live) C.live else C.dim), maxLines = 1)
                            }
                        }
                    }
                    }
                  }
                }
            } else {
                val epg = App.repo.state.collectAsState().value.epgVersion
                val airings by produceState<List<io.github.novatv.play.sports.Airing>?>(null, game.id, epg) {
                    value = withContext(IO) { App.repo.matcher().airings(game, limit = 150) }
                    val more = withContext(IO) { App.repo.matcher().airings(game, io.github.novatv.play.sports.Broadcasters.forEvent(game), limit = 150) }
                    val mine = (value.orEmpty() + more).distinctBy { it.channel.id }
                    value = mine
                    // The addons' streams of this game too, after your channels, as each one's check passes.
                    try {
                        kotlinx.coroutines.withTimeoutOrNull(60_000L) {
                            io.github.novatv.play.data.Addons.airingsFlow(game).collect { l -> value = (mine + l).distinctBy { it.channel.id } }
                        }
                    } catch (x: Exception) { }
                }
                val list = airings
                when {
                    list == null -> Text("Looking through your channels…", style = T.small, modifier = Modifier.padding(16.dp))
                    list.isEmpty() -> Text("None of your channels show this game.", style = T.small, modifier = Modifier.padding(16.dp))
                }
                LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(list.orEmpty(), key = { _, a -> a.channel.id }) { _, a ->
                        Tile({ onPick(a.channel) }, Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(10.dp), scale = 1.02f, color = Color.Transparent) {
                            Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Logo(a.channel.logo, a.channel.name, Modifier.width(56.dp).height(38.dp))
                                Spacer(Modifier.width(12.dp))
                                Text(a.channel.name, style = T.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Live TV for multi-view: the groups, as the Live TV tab lists them; with one chosen, its channels. */
@Composable
private fun GroupPicker(group: String?, current: String?, choose: (String) -> Unit,
                        onPick: (io.github.novatv.play.data.Channel) -> Unit, onBack: () -> Unit) {
    val lib = App.repo.state.collectAsState().value.lib
    val groups by produceState(emptyList<io.github.novatv.play.ui.Group>(), lib) {
        value = withContext(kotlinx.coroutines.Dispatchers.Default) { io.github.novatv.play.ui.liveGroups(lib).filter { it.channels.isNotEmpty() } }
    }
    val g = group?.let { id -> groups.firstOrNull { it.id == id } }
    Box(Modifier.fillMaxSize().background(Color(0x99000000)).pointerInput(Unit) { detectTapGestures(onTap = { onBack() }) }
        .pickerKeys(onBack)) {
        Column(Modifier.width(460.dp).fillMaxHeight().background(Color(0xF00A0E17)).pointerInput(Unit) { detectTapGestures { } }) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(g?.name ?: "Pick a group", style = T.h2, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Pill("Back", onClick = onBack, icon = Icons.AutoMirrored.Rounded.ArrowBack)
            }
            if (group != null && g == null) {
                // Still loading, or the group is gone: then the groups.
                if (groups.isNotEmpty()) LaunchedEffect(Unit) { onBack() }
                Text("Loading…", style = T.small, modifier = Modifier.padding(16.dp))
            } else if (g == null) {
                if (groups.isEmpty()) Text("Loading groups…", style = T.small, modifier = Modifier.padding(16.dp))
                LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(groups, key = { _, x -> x.id }) { i, x ->
                        Tile({ choose(x.id) }, Modifier.fillMaxWidth().height(52.dp).let { if (i == 0) it.takesFocus() else it },
                            shape = RoundedCornerShape(10.dp), scale = 1.02f, color = Color.Transparent) {
                            Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(x.name, style = T.body, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text("${x.channels.size}", style = T.small)
                            }
                        }
                    }
                }
            } else {
                val at = g.channels.indexOfFirst { it.id == current }
                val state = rememberLazyListState(initialFirstVisibleItemIndex = (at - 4).coerceAtLeast(0))
                LazyColumn(state = state, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(g.channels, key = { _, c -> c.id }) { i, c ->
                        val here = i == at
                        Tile({ onPick(c) }, Modifier.fillMaxWidth().height(56.dp).let { if (here || (at < 0 && i == 0)) it.takesFocus() else it }, shape = RoundedCornerShape(10.dp), scale = 1.02f,
                            color = if (here) C.accent.copy(alpha = 0.25f) else Color.Transparent) {
                            Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("${c.number}", style = T.small, modifier = Modifier.width(52.dp))
                                Logo(c.logo, c.name, Modifier.width(56.dp).height(38.dp))
                                Spacer(Modifier.width(12.dp))
                                Text(c.name, style = T.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Keyboard in multi-view's pickers: Esc goes back, and the arrows move between their buttons and channels (the app's
 * own arrow keys are off while the player is open, since the player and the screen grid use them).
 */
@Composable
private fun Modifier.pickerKeys(onBack: () -> Unit): Modifier {
    val fm = androidx.compose.ui.platform.LocalFocusManager.current
    return onKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { onBack(); true } else false }
        .arrowKeysMoveFocus(fm)
}

/** Takes keyboard focus when it appears, so a picker opened from the keyboard can be used without a click. */
@Composable
private fun Modifier.takesFocus(): Modifier {
    val f = remember { FocusRequester() }
    LaunchedEffect(Unit) { repeat(5) { try { f.requestFocus(); return@LaunchedEffect } catch (e: Exception) { delay(60) } } }
    return focusRequester(f)
}
