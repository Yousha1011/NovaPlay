package io.github.novatv.play.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.background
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
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import io.github.novatv.play.App
import io.github.novatv.play.Nav
import io.github.novatv.play.data.Channel
import io.github.novatv.play.data.Library
import io.github.novatv.play.data.LibIndex
import io.github.novatv.play.toast
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.unit.sp

/** The categories the Live and Guide screens offer: everything, favourites, recent, then the source's own. */
data class Group(val id: String, val name: String, val channels: List<Channel>)

fun liveGroups(lib: Library): List<Group> {
    val store = App.store; val repo = App.repo
    val idx = repo.state.value.index?.takeIf { it.lib === lib } ?: LibIndex(lib)
    val prefix = repo.channelKeyPrefix()
    val byCat = idx.channelsByCat
    return buildList {
        add(Group("all", "All channels", lib.channels))
        add(Group("fav", "Favourites", idx.channelsFor(store.favourites.filter { it.startsWith(prefix) }).sortedBy { it.number }))
        add(Group("recent", "Recently watched", idx.channelsFor(store.recentChannels.filter { it.startsWith(prefix) })))
        lib.liveCategories.forEach { c -> byCat[c.id]?.let { add(Group(c.id, c.name, it)) } }
        // Channels whose category the source never listed.
        val other = idx.otherChannels
        if (other.isNotEmpty() && other.size != lib.channels.size) add(Group("other", "Other", other))
    }
}

/**
 * Live TV: categories on the left, a dense channel list with what's on now, and (on wide screens) a panel with the
 * focused channel's programme, its progress and what's next. OK plays; hold OK adds to favourites.
 */
@Composable
fun LiveScreen(nav: Nav) {
    val st by App.repo.state.collectAsState()
    var favVersion by remember { mutableIntStateOf(0) }
    val groups by androidx.compose.runtime.produceState(emptyList<Group>(), st.lib, favVersion) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { liveGroups(st.lib) }
    }
    if (groups.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (st.status.isNotBlank() || st.index == null) Spinner() else Message("No channels", "This playlist has no live channels.")
        }
        return
    }
    var sel by remember { mutableStateOf("all") }
    val group = groups.firstOrNull { it.id == sel } ?: groups.first()
    var focusedChannel by remember { mutableStateOf<Channel?>(null) }
    // TV: the channel OK was pressed on (moving through the list previews nothing). Windows previews the highlight.
    var picked by remember { mutableStateOf<Channel?>(null) }
    var pickSeq by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val first = remember { FocusRequester() }
    // The preview follows the highlighted row, and stops when Live TV is hidden (other tabs stay built), the playlist
    // changes, or the screen goes away.
    val follower = remember { io.github.novatv.play.data.PagePreview(App.preview, TV_PREVIEW) }
    val visible = nav.visibility(io.github.novatv.play.Tab.LIVE) == io.github.novatv.play.PageVisibility.VISIBLE
    val previewed = if (onDesktop) focusedChannel else picked
    androidx.compose.runtime.LaunchedEffect(previewed, pickSeq, visible) { follower.update(previewed, previewed, visible) }
    androidx.compose.runtime.LaunchedEffect(nav.tab) { if (nav.tab == io.github.novatv.play.Tab.LIVE) App.preview.surface = "live" }
    androidx.compose.runtime.LaunchedEffect(st.source?.id) { focusedChannel = null; picked = null }
    // Back from full screen on another channel: the list and highlight follow the channel now playing.
    val sync = rememberReturnSync()
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    sync.Follow(visible, groups, group, focusedChannel?.id, listState, select = { sel = it }, highlight = { focusedChannel = it; picked = it })

    Column(Modifier.fillMaxSize().padding(start = S.gutter, top = 30.dp, end = S.gutter)) {
        Header("Live TV", "${group.name} · ${group.channels.size} channels")
        SourceStatus()
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val narrow = maxWidth < NARROW
        val catWidth = if (narrow) 160.dp else 220.dp
        // The info panel needs room: shown only when the list keeps at least ~520 units.
        val panel = maxWidth - catWidth >= 900.dp
        // Groups and channels together: a return that switched group moves focus off the old group's tile too.
        Row(sync.list(Modifier.fillMaxSize())) {
            LazyColumn(Modifier.width(catWidth).fillMaxHeight().rememberFocusInList(), contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                itemsIndexed(groups, key = { _, g -> g.id }) { i, g ->
                    val active = g.id == group.id
                    // Moving onto a category shows its channels straight away, like a TV's channel list.
                    Tile({ sel = g.id }, sync.group(Modifier, g.id).fillMaxWidth().height(40.dp).onFocusChanged { if (it.isFocused) sel = g.id }
                        .let { if (i == 0) it.focusRequester(first) else it },
                        shape = RoundedCornerShape(8.dp), scale = 1.0f, color = if (active) C.accent.copy(alpha = 0.14f) else Color.Transparent) {
                        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (active) { Box(Modifier.width(3.dp).height(18.dp).background(C.accent, RoundedCornerShape(2.dp))); Spacer(Modifier.width(9.dp)) }
                            Text(g.name, style = T.small.copy(color = if (active) C.text else C.dim), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text("${g.channels.size}", style = T.tiny)
                        }
                    }
                }
            }
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f).fillMaxHeight()) {
                val opening = App.repo.state.collectAsState().value.let { it.lib.channels.isEmpty() && (it.status.isNotBlank() || it.loading) }
                if (group.channels.isEmpty() && opening) {
                    Placeholders(rows = 9)
                } else if (group.channels.isEmpty()) {
                    Message(if (group.id == "fav") "No favourites yet" else "Nothing here",
                        if (group.id == "fav") "Hold OK on any channel to add it." else null)
                } else {
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 6.dp)) {
                        Text("CHANNEL", style = T.tiny.copy(letterSpacing = 1.4.sp), modifier = Modifier.weight(1f))
                        Text("ON NOW · ${clock(now())}", style = T.tiny.copy(letterSpacing = 1.4.sp))
                    }
                    LazyColumn(Modifier.fillMaxSize().rememberFocusInList(), state = listState, contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        itemsIndexed(group.channels, key = { _, c -> c.id }) { i, c ->
                            ChannelLine(c, onClick = { playChannel(group.channels, i) }, onLongClick = {
                                val on = App.store.toggleFavourite(App.repo.channelKey(c))
                                favVersion++
                                toast(if (on) "Added to favourites" else "Removed from favourites")
                            }, onFocus = { focusedChannel = c }, modifier = sync.row(Modifier, c.id), onPick = { picked = c; pickSeq++ })
                        }
                    }
                }
            }
            if (panel) {
                Spacer(Modifier.width(20.dp))
                ChannelPanel(focusedChannel ?: group.channels.firstOrNull(), Modifier.width(360.dp), group.channels)
            }
        }
        }
    }
}

/** The focused channel's programme: title, times, minutes left, progress, description and what's next. */
@Composable
private fun ChannelPanel(c: Channel?, modifier: Modifier, list: List<Channel> = emptyList()) {
    Column(modifier.padding(top = 22.dp)) {
        if (c == null) return@Column
        val nn = nowNext(c)
        val p = nn.firstOrNull()
        val t = now()
        val shown = sharedChannel() ?: c
        PreviewBox(shown, Modifier.fillMaxWidth().aspectRatio(16f / 9f), onFullScreen = { playFromPreview(shown, list) })
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.panel)) {
            Box(Modifier.width(3.dp).height(if (p != null) 190.dp else 70.dp).background(C.accent))
            Column(Modifier.padding(16.dp)) {
                Text("ON NOW · ${if (c.number > 0) "${c.number} " else ""}${c.name}".uppercase(), style = T.eyebrow, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                if (p == null) { Text("No guide information for this channel.", style = T.small); return@Column }
                Text(p.title, style = T.h2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                val left = ((p.stop - t) / 60_000).coerceAtLeast(0)
                Text("${clock(p.start)} – ${clock(p.stop)}   ·   $left min left", style = T.small)
                Spacer(Modifier.height(10.dp))
                Bar(((t - p.start).toFloat() / (p.stop - p.start)).coerceIn(0f, 1f), Modifier.fillMaxWidth())
                p.desc?.takeIf { it.isNotBlank() }?.let { Spacer(Modifier.height(10.dp)); Text(it, style = T.small, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                nn.getOrNull(1)?.let { n -> Spacer(Modifier.height(10.dp)); Text("Next  ${clock(n.start)}  ${n.title}", style = T.tiny.copy(color = C.dim), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        Spacer(Modifier.height(14.dp))
        if (App.store.showHints) Text(when {
            onDesktop -> "Click  Preview      Double-click or Enter  Watch"
            App.preview.available -> "OK  Play here      OK again  Full screen      ⏯  Pause      Hold OK  Favourite"
            else -> "OK  Play      Hold OK  Favourite"
        }, style = T.tiny)
    }
}

/**
 * The panel's picture: the muted preview of [c] while it plays, otherwise its logo with what is happening
 * (waiting, loading, couldn't play, or "Press OK to watch" where there is no preview).
 */
@Composable
internal fun PreviewBox(c: Channel, modifier: Modifier, owner: String = "live", unavailable: String? = null, logoSize: androidx.compose.ui.unit.DpSize = androidx.compose.ui.unit.DpSize(240.dp, 140.dp),
    onFullScreen: (() -> Unit)? = null) {
    val ps by App.preview.state.collectAsState()
    // Only the page in front shows the picture ([owner] is the page): the player's one video view can't be in two places.
    val mine = unavailable == null && App.preview.surface == owner && when (val s = ps) {
        is io.github.novatv.play.data.PreviewController.State.Waiting -> s.channel.id == c.id
        is io.github.novatv.play.data.PreviewController.State.Loading -> s.channel.id == c.id
        is io.github.novatv.play.data.PreviewController.State.Playing -> s.channel.id == c.id
        is io.github.novatv.play.data.PreviewController.State.Failed -> s.channel.id == c.id
        else -> false
    }
    // Windows: the window itself goes full screen on a double click, or with its Full screen button.
    val open = onFullScreen ?: { playFromPreview(c, emptyList()) }
    // TV: the window itself takes focus from every page that shows it; OK opens it full screen, and Back from the
    // player comes back to it (the page remembers where focus was), so OK again goes full screen again.
    var winFocused by remember { mutableStateOf(false) }
    val tvWindow = !onDesktop && unavailable == null
    Box(modifier
        .let { if (tvWindow && winFocused) it.border(3.dp, Color.White, RoundedCornerShape(14.dp)).padding(3.dp) else it }
        .clip(RoundedCornerShape(12.dp)).background(Color(0xFF07090C))
        .let { if (onDesktop && mine) it.pointerInput(c.id) { detectTapGestures(onDoubleTap = { open() }) } else it }
        .let { if (!tvWindow) it else it.onFocusChanged { f -> winFocused = f.isFocused }
            .onPreviewKeyEvent { e ->
                val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                if (ok && e.type == KeyEventType.KeyUp) open()
                ok
            }
            .focusable() }
        .testBounds("preview"),
        contentAlignment = Alignment.Center) {
        val playing = mine && ps is io.github.novatv.play.data.PreviewController.State.Playing
        // The video surface stays in place while this channel loads, so the first picture appears without a jump.
        if (mine && (playing || ps is io.github.novatv.play.data.PreviewController.State.Loading)) App.preview.Video(Modifier.fillMaxSize())
        if (!playing) Logo(c.logo, c.name, Modifier.size(logoSize).arrive(c.id, shift = 12.dp))
        val note = when {
            unavailable != null -> unavailable
            playing && App.preview.paused -> if (onDesktop) "Paused" else "Paused · ⏯ to play on"
            playing -> if (onDesktop) "Muted preview" else "Muted preview · OK again for full screen"
            // Nothing playing: the logo alone, without a label over it.
            !mine -> null
            ps is io.github.novatv.play.data.PreviewController.State.Failed -> (ps as io.github.novatv.play.data.PreviewController.State.Failed).message
            else -> null
        }
        if (mine && !playing && ps !is io.github.novatv.play.data.PreviewController.State.Failed) Spinner(Modifier.align(Alignment.TopEnd).padding(10.dp), 20.dp)
        if (onDesktop && playing) Pill("Full screen", onClick = { open() }, Modifier.align(Alignment.TopEnd).padding(8.dp).testBounds("preview-full"), icon = androidx.compose.material.icons.Icons.Rounded.Fullscreen)
        if (note != null) Box(Modifier.align(Alignment.BottomStart).padding(8.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xB3000000))
            .padding(horizontal = 8.dp, vertical = 3.dp)) { Text(note, style = T.tiny.copy(color = C.dim), maxLines = 1) }
    }
}

/** The preview owner shared by Live TV, the TV guide and Sports, so a channel keeps playing as you move between them. */
const val TV_PREVIEW = "tv"

/** One dense channel row: number, logo, name, the programme on now and its progress. */
@Composable
fun ChannelLine(c: Channel, onClick: () -> Unit, onLongClick: () -> Unit, onFocus: () -> Unit = {}, modifier: Modifier = Modifier, onPick: (() -> Unit)? = null) {
    val nn = nowNext(c)
    val p = nn.firstOrNull()
    val t = now()
    val fav = App.store.isFavourite(App.repo.channelKey(c))
    val pick = if (onPick != null) rememberPick(c, onClick, { onPick() }) else rememberPick(onClick)
    Tile(pick.onClick, modifier.fillMaxWidth().height(52.dp).testBounds("row:${c.id}").then(pick.modifier).onFocusChanged { if (it.isFocused) onFocus() },
        onLongClick = onLongClick, scale = 1.0f,
        shape = RoundedCornerShape(8.dp), color = Color.Transparent, onDoubleClick = pick.onDoubleClick) {
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            // Numbers and logos can be turned off in Settings.
            if (App.store.showChannelNumbers) Text(if (c.number > 0) "${c.number}" else "", style = T.small.copy(color = C.faint), modifier = Modifier.width(52.dp), maxLines = 1)
            if (App.store.showChannelLogos) { Logo(c.logo, c.name, Modifier.size(60.dp, 40.dp)); Spacer(Modifier.width(12.dp)) }
            // Shares, rather than fixed widths, so the row also fits a phone.
            Row(Modifier.weight(0.42f), verticalAlignment = Alignment.CenterVertically) {
                Text(c.name, style = T.body.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)); io.github.novatv.play.ui.LangTag(c)
                if (fav) { Spacer(Modifier.width(6.dp)); Text("★", style = T.small.copy(color = C.gold)) }
                if (c.catchup) { Spacer(Modifier.width(6.dp)); Badge("CATCH-UP", C.panelHi) }
            }
            Spacer(Modifier.width(14.dp))
            Row(Modifier.weight(0.58f), verticalAlignment = Alignment.CenterVertically) {
                if (p != null) {
                    Text(p.title, style = T.small, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(12.dp))
                    Bar(((t - p.start).toFloat() / (p.stop - p.start)).coerceIn(0f, 1f), Modifier.width(90.dp))
                } else Text("No guide information", style = T.small.copy(color = C.faint))
            }
        }
    }
}

/** The channel in the shared TV window, observed so the caller redraws when it changes. */
@Composable
internal fun sharedChannel(): Channel? {
    App.preview.state.collectAsState().value
    return App.preview.channel
}

/** Windows: a mouse and keyboard, so a click picks and a double click (or Enter) watches. */
internal val onDesktop: Boolean get() = App.device == io.github.novatv.play.platform.Device.DESKTOP

/**
 * Full screen from the preview window: [c] in [list] (the list it was picked from, so Up and Down change channel
 * through it), or in the whole channel list. The same channel as the preview, so it goes over in the same player.
 */
internal fun playFromPreview(c: Channel, list: List<Channel>) {
    val l = list.takeIf { l -> l.any { it.id == c.id } } ?: App.repo.state.value.lib.channels.takeIf { l -> l.any { it.id == c.id } } ?: listOf(c)
    playChannel(l, l.indexOfFirst { it.id == c.id }.coerceAtLeast(0))
}

/** Reports where this is to the Windows test driver (see App.testBounds); nothing otherwise. */
internal fun Modifier.testBounds(name: String): Modifier {
    val f = App.testBounds ?: return this
    return onGloballyPositioned { val b = it.boundsInWindow(); f(name, b.left, b.top, b.right, b.bottom) }
}

/** How a channel (or programme) answers: see [rememberPick]. */
internal class Pick(val onClick: () -> Unit, val modifier: Modifier, val onDoubleClick: (() -> Unit)?)

/**
 * Windows: a click picks it (it takes the highlight, so its preview starts in the window), a double click or Enter
 * runs [watch] (full screen). Elsewhere a click or OK runs [watch], as always. Apply [Pick.modifier] to the tile.
 */
@Composable
internal fun rememberPick(watch: () -> Unit): Pick = rememberPick(null, watch)

/**
 * As above, and on the TV for channel [c]: the first OK previews it ([pick]), OK again (it is in the window) watches it
 * full screen; see [io.github.novatv.play.data.okAction]. Without a channel, OK watches as always.
 */
@Composable
internal fun rememberPick(c: Channel?, watch: () -> Unit, pick: (Channel) -> Unit = {}): Pick {
    if (!onDesktop) {
        // TV remote: one OK plays the channel in the window at once; OK on the one already there watches it full
        // screen (Back returns it to the window, still playing). The remote's play/pause pauses it. See okAction.
        return Pick({
            if (c == null) watch()
            else when (io.github.novatv.play.data.okAction(c, App.preview.state.value, App.preview.available)) {
                io.github.novatv.play.data.OkAction.WATCH -> watch()
                io.github.novatv.play.data.OkAction.PREVIEW -> pick(c)
            }
        }, Modifier, null)
    }
    val fr = remember { FocusRequester() }
    return Pick({ runCatching { fr.requestFocus() } }, Modifier.focusRequester(fr).onPreviewKeyEvent { e ->
        if (e.key != Key.Enter && e.key != Key.NumPadEnter) false
        else { if (e.type == KeyEventType.KeyDown) watch(); true }
    }, watch)
}

/**
 * The TV window in a page's top right corner (Movies, Series, Recordings, Search): the channel last playing in it
 * carries on, muted. Nothing when no channel is playing there. Full screen from its button (Windows) or a double click.
 */
@Composable
internal fun CornerWindow(modifier: Modifier, owner: String = "corner") {
    val ps by App.preview.state.collectAsState()
    // Each tab its own owner: tabs kept built in the background never show the one video at the same time.
    androidx.compose.runtime.LaunchedEffect(Unit) { App.preview.surface = owner }
    val c = App.preview.channel
    val idle = c == null || ps is io.github.novatv.play.data.PreviewController.State.Idle || ps is io.github.novatv.play.data.PreviewController.State.Unsupported
    if (idle) {
        // Nothing playing: the window's place stays, so the page never moves when a channel starts.
        Box(modifier.width(320.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF07090C)), contentAlignment = Alignment.Center) {
            Text(if (App.preview.available) "Pick a channel in Live TV to keep it playing here" else "No preview on this device",
                style = T.tiny.copy(color = C.dim), modifier = Modifier.padding(16.dp))
        }
        return
    }
    PreviewBox(c!!, modifier.width(320.dp).aspectRatio(16f / 9f), owner = owner,
        logoSize = androidx.compose.ui.unit.DpSize(150.dp, 90.dp), onFullScreen = { playFromPreview(c, emptyList()) })
}

/**
 * The top of Movies, Series, Recordings and Search: the page's heading (and what goes with it: counts, buttons, the
 * search box) on the left, the TV window on the right, fixed above the page's list so the window never covers it.
 */
@Composable
internal fun WindowBand(modifier: Modifier = Modifier, owner: String = "corner", heading: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f), content = heading)
        Spacer(Modifier.width(24.dp))
        CornerWindow(Modifier, owner)
    }
}
