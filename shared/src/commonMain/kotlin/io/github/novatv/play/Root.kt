package io.github.novatv.play

import io.github.novatv.play.ui.arrive
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.FiberDvr
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import io.github.novatv.play.ui.Look
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import io.github.novatv.play.data.Http
import io.github.novatv.play.data.Movie
import io.github.novatv.play.data.Series
import io.github.novatv.play.platform.Device
import io.github.novatv.play.platform.cacheDir
import io.github.novatv.play.res.Res
import io.github.novatv.play.res.logo_mark
import io.github.novatv.play.res.launch_logo
import io.github.novatv.play.ui.AddSourceScreen
import io.github.novatv.play.ui.Backdrop
import io.github.novatv.play.ui.BackHandler
import io.github.novatv.play.ui.C
import io.github.novatv.play.ui.DetailScreen
import io.github.novatv.play.ui.GuideScreen
import io.github.novatv.play.ui.HomeScreen
import io.github.novatv.play.ui.Icon
import io.github.novatv.play.ui.LeaguesScreen
import io.github.novatv.play.ui.SportsPickerScreen
import io.github.novatv.play.ui.LiveScreen
import io.github.novatv.play.ui.Pill
import io.github.novatv.play.ui.S
import io.github.novatv.play.ui.enterAt
import io.github.novatv.play.ui.rememberFocus
import io.github.novatv.play.ui.topExit
import io.github.novatv.play.ui.returnFromTop
import io.github.novatv.play.ui.clock
import io.github.novatv.play.ui.now
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.foundation.focusGroup
import io.github.novatv.play.ui.SearchScreen
import io.github.novatv.play.ui.SettingsScreen
import io.github.novatv.play.ui.SportsScreen
import io.github.novatv.play.ui.T
import io.github.novatv.play.ui.Text
import io.github.novatv.play.ui.VodScreen
import io.github.novatv.play.ui.WelcomeScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

enum class Tab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Rounded.Home), LIVE("Live TV", Icons.Rounded.LiveTv), GUIDE("TV guide", Icons.Rounded.CalendarMonth),
    SPORTS("Sports", Icons.Rounded.SportsSoccer), MOVIES("Movies", Icons.Rounded.Movie), SERIES("Series", Icons.Rounded.VideoLibrary),
    RECORDINGS("Recordings", Icons.Rounded.FiberDvr), SEARCH("Search", Icons.Rounded.Search), SETTINGS("Settings", Icons.Rounded.Settings),
}

/** The tabs this device offers: Recordings only where something can record. */
val tabs: List<Tab> get() = Tab.entries.filter { it != Tab.RECORDINGS || App.host.recorder != null }

/** Screens opened over a tab; Back closes them. */
sealed class Route {
    data class MovieDetail(val movie: Movie) : Route()
    data class SeriesDetail(val series: Series) : Route()
    data object AddSource : Route()
    data object Leagues : Route()
    /** Parental controls: what to block, of one [kind] ("live", "movies", "series" or "channels"). */
    data class Blocks(val kind: String) : Route()
    /** A Settings section as its own page (phones; [io.github.novatv.play.ui.Pane] names). */
    data class SettingsPane(val pane: String) : Route()
    /** The recordings list as its own page (Android phones). */
    data object Recordings : Route()
    // iPhone only.
    data class SeeAll(val title: String, val items: List<Any>) : Route()
    data object Menu : Route()
    data object Settings : Route()
    data object SearchSettings : Route()
    data object Appearance : Route()
    data class Match(val event: io.github.novatv.play.sports.SportEvent) : Route()
    /** Phone: a league's full table, from a match page. */
    data class Table(val leagueId: String) : Route()
    /** Phone: a match's full information (scorecards, line-ups, box scores). */
    data class GameInfo(val event: io.github.novatv.play.sports.SportEvent, val side: io.github.novatv.play.sports.Side? = null) : Route()
    data class ChannelGroup(val id: String, val name: String) : Route()
    data object Playlists : Route()
    data class Find(val scope: String) : Route()
    data object EpgSources : Route()
    data object Configurations : Route()
}

/**
 * Navigation shared by the screens. Stable: its state is snapshot state, so screens taking it are skipped when nothing
 * they read changed (otherwise every focus move in the menu rebuilt every kept screen).
 */
@Stable
class Nav {
    var tab by mutableStateOf(Tab.HOME)
    val stack = mutableStateListOf<Route>()
    val railFocus = FocusRequester()
    /** Up from a page's top control went to the rail; Down there comes back (TV only). */
    val topExit = io.github.novatv.play.ui.TopExit()
    /** Each tab's page: Right from the menu goes to its first option, top left. */
    val pageFocus = HashMap<Tab, FocusRequester>()
    fun page(t: Tab) = pageFocus.getOrPut(t) { FocusRequester() }
    /** The menu (rail) has focus and is open over the page. */
    var menuOpen by mutableStateOf(false)
    /** The app's window is covered: the full-screen player, another app, or the screen off (set by the platform). */
    var covered by mutableStateOf(false)

    /** How much of [t]'s page the user can see; only a [PageVisibility.VISIBLE] page may run a preview. */
    fun visibility(t: Tab): PageVisibility = when {
        covered -> PageVisibility.BEHIND_PLAYER
        t != tab -> PageVisibility.HIDDEN
        stack.isNotEmpty() -> PageVisibility.COVERED
        menuOpen -> PageVisibility.MENU_OPEN
        else -> PageVisibility.VISIBLE
    }

    fun push(r: Route) { stack.add(r) }
    fun pop(): Boolean = if (stack.isEmpty()) false else { stack.removeAt(stack.lastIndex); true }

    /**
     * What Back does: closes the open screen; from a page, goes to the rail; from the rail on another tab, goes to
     * Home; from the rail on Home, leaves the app.
     */
    fun back(railFocused: Boolean): Back = when {
        stack.isNotEmpty() -> Back.POP
        !railFocused -> Back.TO_RAIL
        tab != Tab.HOME -> Back.TO_HOME
        else -> Back.EXIT
    }
}

enum class Back { POP, TO_RAIL, TO_HOME, EXIT }

/**
 * Where a tab's page stands: on screen and in use, kept built but hidden (another tab is open), under a screen opened
 * over it, under the open menu, or behind the full-screen player (or the app is in the background).
 */
enum class PageVisibility { VISIBLE, HIDDEN, COVERED, MENU_OPEN, BEHIND_PLAYER }

/**
 * The addons' matches and streams, read in the background and kept on the device (like the guide), so a match's page
 * lists them at once. Every 15 minutes while the app is open, behind the screen. On every device's root.
 */
@Composable
fun AddonUpdates() {
    androidx.compose.runtime.LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(20_000L)   // after start-up's own loading
        while (true) {
            kotlinx.coroutines.withContext(io.github.novatv.play.platform.IO) {
                runCatching { io.github.novatv.play.platform.lowPriority { io.github.novatv.play.data.Addons.refresh() } }
            }
            kotlinx.coroutines.delay(io.github.novatv.play.data.Addons.REFRESH_MS)
        }
    }
}

/** The whole app: the menu, the tabs and the screens opened over them. */
@Composable
fun Root() {
    ImageLoaderSetup()
    AddonUpdates()
    // The TV's or PC's own theme (Settings > Personalization): classic, or one of the phone themes.
    androidx.compose.runtime.LaunchedEffect(Unit) { Look.applyBigScreen() }
    Box(Modifier.fillMaxSize()) {
        RootBody()
        LaunchOverlay()
        io.github.novatv.play.ui.UpdatePrompt()
    }
    io.github.novatv.play.ui.UpdateCheck()
}

/** Lets go of the pictures held in memory (they come back from the disk cache when shown again). */
fun clearImageMemory(ctx: coil3.PlatformContext) { runCatching { coil3.SingletonImageLoader.get(ctx).memoryCache?.clear() } }

/** Logos and posters: a memory cache sized for a TV and a 250 MB disk cache. */
@Composable
fun ImageLoaderSetup() {
    setSingletonImageLoaderFactory { ctx ->
        // Logos and posters: a memory cache sized for a TV and a 250 MB disk cache.
        ImageLoader.Builder(ctx)
            .components { add(KtorNetworkFetcherFactory(httpClient = { Http.imageClient })) }
            // A share of the app's memory, or the host's own size (Windows: a share of its heap would be hundreds of MB).
            .memoryCache {
                val b = MemoryCache.Builder()
                App.host.imageCacheBytes?.let { b.maxSizeBytes(it) } ?: b.maxSizePercent(ctx, if (App.host.lowMemory) 0.10 else 0.20)
                b.build()
            }
            .diskCache { DiskCache.Builder().directory(cacheDir() / "images").maxSizeBytes(if (App.host.lowMemory) 100L * 1024 * 1024 else 250L * 1024 * 1024).build() }
            .build()
    }
}

/** The opening fade has played (once per start of the app, not again when a screen is rebuilt). */
private var introPlayed = false

/** The opening's two steps: the loading bar filling, then Home fading in over the logo. */
private object Intro {
    val bar = androidx.compose.animation.core.Animatable(0f)
    val fade = androidx.compose.animation.core.Animatable(0f)
}

/** Launch colour: the logo picture's own edge, so logo and screen meet without a seam (app/res/values/colors.xml). */
private val LaunchBg = Color(0xFF01010E)

/**
 * The start-up screen drawn again by the app, exactly over the system's (logo 160dp in the middle, the bar's track
 * 120dp below its centre): its bar fills, then it fades as Home comes in. Gone once the opening has played. TV and
 * Windows only (the phone app has its own screens).
 */
@Composable
private fun LaunchOverlay() {
    if (Look.modern) return
    val fade = Intro.fade.value
    if (fade >= 1f) return
    // In the system's units (the TV app draws at its own scale): the same size and place as the system's picture.
    val d = androidx.compose.ui.platform.LocalDensity.current.density
    val sys = App.host.systemDensity
    fun u(v: Int) = if (sys > 0f) (v * sys / d).dp else v.dp
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - fade }.background(LaunchBg), contentAlignment = Alignment.Center) {
        Image(painterResource(Res.drawable.launch_logo), "NovaPlay", Modifier.size(u(160)))
        Box(Modifier.offset(y = u(120)).size(u(220), u(4)).clip(RoundedCornerShape(u(2))).background(Color(0x26FFFFFF))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(Intro.bar.value).background(Brush.horizontalGradient(listOf(Color(0xFF3B8BFF), Color(0xFFB04DFF), Color(0xFFFF8A3D)))))
        }
    }
}

@Composable
private fun RootBody() {
    val nav = remember { Nav() }
    val state by App.repo.state.collectAsState()
    val railFocused = nav.menuOpen
    androidx.compose.runtime.LaunchedEffect(App.away) { nav.covered = App.away }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val scope = rememberCoroutineScope()
    // A player drawn over the app closed (Windows): back to the open page, on the item last used, so keys work again.
    androidx.compose.runtime.SideEffect { App.openTab = nav.tab.name; App.menuFocused = nav.menuOpen }
    androidx.compose.runtime.LaunchedEffect(App.playerClosed) {
        if (App.playerClosed == 0) return@LaunchedEffect
        delay(30)
        try { nav.page(nav.tab).requestFocus() } catch (e: Exception) { try { nav.railFocus.requestFocus() } catch (e: Exception) { } }
    }
    // TV: Back on the side menu asks whether to exit NovaPlay (Yes closes it completely).
    val tv = App.device == io.github.novatv.play.platform.Device.TV
    var askExit by remember { mutableStateOf(false) }
    BackHandler(enabled = (tv || nav.back(railFocused) != Back.EXIT) && !askExit && io.github.novatv.play.ui.Pin.request == null &&
        io.github.novatv.play.data.Updates.offer == null) {
        when (val b = nav.back(railFocused)) {
            Back.POP -> nav.pop()
            Back.TO_RAIL -> try { nav.railFocus.requestFocus() } catch (e: Exception) { }
            Back.TO_HOME, Back.EXIT -> if (tv) askExit = true
                // The rail's focus follows the open tab once Home is laid out.
                else if (b == Back.TO_HOME) { nav.tab = Tab.HOME; scope.launch { delay(30); try { nav.railFocus.requestFocus() } catch (e: Exception) { } } }
        }
    }
    if (askExit) ExitPrompt(onYes = { App.host.exitApp() }, onNo = {
        askExit = false
        scope.launch { delay(30); try { nav.railFocus.requestFocus() } catch (e: Exception) { } }
    })
    val account by io.github.novatv.play.data.AccountSync.user.collectAsState()
    // Opening: the logo screen the system showed while starting the app, drawn again here with its loading bar, which
    // fills; then Home fades in over it with a slight zoom. Once per start of the app.
    val intro = Intro.fade
    val bar = Intro.bar
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (!introPlayed) {
            introPlayed = true
            // After Home's first frames are on screen: the first one takes about half a second on a Fire TV, and an
            // animation started before it finished unseen.
            repeat(3) { androidx.compose.runtime.withFrameNanos { } }
            bar.animateTo(1f, androidx.compose.animation.core.tween(650, easing = androidx.compose.animation.core.FastOutSlowInEasing))
            intro.animateTo(1f, androidx.compose.animation.core.tween(450, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        }
    }
    Box(Modifier.fillMaxSize().graphicsLayer {
        val v = intro.value
        alpha = v; scaleX = 0.96f + 0.04f * v; scaleY = 0.96f + 0.04f * v
    }) {
        Backdrop()
        // Logging in comes first (when this build knows where accounts are kept).
        if (account == null && io.github.novatv.play.data.AccountSync.available) {
            io.github.novatv.play.ui.LoginScreen()
            return@Box
        }
        if (state.source == null && nav.stack.isEmpty()) {
            WelcomeScreen(nav)
            return@Box
        }
        val top = nav.stack.lastOrNull()
        // The rail floats over the screen: it widens over the content instead of pushing it, so opening it
        // doesn't lay the whole screen out again on every frame.
        Box((if (top != null) Modifier.layout { m, c -> m.measure(c); layout(0, 0) {} } else Modifier.fillMaxSize())
            .onPreviewKeyEvent { lastInputMs = io.github.novatv.play.platform.nowMs(); false }) {
            // The last few tabs stay built, hidden, so going back to one is instant. Hidden ones stay measured (so they
            // show without laying out their rows again, which took ~90 ms) but are not placed: not drawn, not focusable;
            // only [KEEP_TABS] are kept, to stay well inside the Fire TV's memory.
            val visited = remember { mutableStateListOf<Tab>() }
            // Fewer on a device with little memory; only the open one when the device runs short.
            val keep = if (App.host.lowMemory) KEEP_TABS_LOW else KEEP_TABS
            val pressure by App.memoryPressure.collectAsState()
            androidx.compose.runtime.LaunchedEffect(pressure) { if (pressure > 0) visited.retainAll(listOf(nav.tab)) }
            if (visited.lastOrNull() != nav.tab) {
                visited.remove(nav.tab); visited.add(nav.tab)
                while (visited.size > keep) visited.removeAt(0)
            }
            // Live TV, Sports and the TV guide built ahead, hidden, one at a time once the playlist is in: their first
            // visit took 300-650 ms on a Fire TV (built from scratch), now they are ready when opened. Kept behind the
            // open tab (first to go when others are opened), and not while memory runs short.
            val ready = state.lib.channels.isNotEmpty() && !state.loading && state.status.isBlank()
            // Building one still takes the main thread for 0.4-0.8 s, so each waits for a pause: 3 s with no key pressed
            // (it froze the remote right when people started using the app otherwise).
            androidx.compose.runtime.LaunchedEffect(ready) {
                if (!ready) return@LaunchedEffect
                delay(4000)
                for (t in listOf(Tab.LIVE, Tab.SPORTS, Tab.GUIDE)) {
                    while (io.github.novatv.play.platform.nowMs() - lastInputMs < 3000) delay(500)
                    if (pressure > 0 || t in visited || visited.size >= keep) continue
                    visited.add(0, t)
                    delay(2500)
                }
            }
            builtTabs = visited
            // Separate drawing layers for the page and the menu: the menu's focus animation then repaints only the menu.
            Box(Modifier.fillMaxSize().padding(start = S.rail).graphicsLayer()) {
                for (t in visited) key(t) {
                    // Each page is a focus group that remembers where focus was: Right from the rail, or Back from a
                    // detail page, lands on the item last used instead of the page's first one. Hidden pages keep the
                    // same group (only their placement changes), so they remember it while another tab is open too.
                    // No slide between tabs: the animation itself stuttered on a Fire TV, so a tab now just appears.
                    Box(Modifier.topExit(App.device == Device.TV, focusManager, nav.page(t), nav.topExit).rememberFocus(nav.page(t))
                        .then(if (t == nav.tab) Modifier.fillMaxSize() else Modifier.layout { m, c -> m.measure(c); layout(0, 0) {} })) {
                        // The TV window plays on across Live TV, the TV guide and Sports, and in the corner of Movies,
                        // Series, Recordings and Search; Home and Settings let it go.
                        androidx.compose.runtime.LaunchedEffect(nav.tab) {
                            if (nav.tab !in WINDOW_TABS) App.preview.stop()
                        }
                        androidx.compose.runtime.CompositionLocalProvider(io.github.novatv.play.ui.LocalPageShown provides (t == nav.tab)) {
                        when (t) {
                            Tab.HOME -> HomeScreen(nav)
                            Tab.LIVE -> if (App.store.liveViewMode == "LIST") io.github.novatv.play.ui.LiveScreen(nav) else io.github.novatv.play.ui.LiveGuideScreen(nav)
                            Tab.GUIDE -> GuideScreen(nav)
                            Tab.SPORTS -> SportsScreen(nav)
                            Tab.MOVIES -> VodScreen(nav, series = false)
                            Tab.SERIES -> VodScreen(nav, series = true)
                            Tab.SEARCH -> SearchScreen(nav)
                            Tab.SETTINGS -> SettingsScreen(nav)
                            Tab.RECORDINGS -> io.github.novatv.play.ui.RecordingsScreen(nav)
                        }
                        }
                    }
                }
            }
            Rail(nav) { nav.menuOpen = it }
        }
        if (top != null) Box(Modifier.fillMaxSize().arrive(top, shift = 28.dp)) {
            when (top) {
                is Route.MovieDetail -> DetailScreen(nav, movie = top.movie)
                is Route.SeriesDetail -> DetailScreen(nav, series = top.series)
                Route.AddSource -> AddSourceScreen(nav)
                Route.Leagues -> SportsPickerScreen(nav)
                is Route.Blocks -> io.github.novatv.play.ui.BlocksScreen(nav, top.kind)
                else -> {} // iPhone-only screens never open on a TV or PC
            }
            // A remote has Back; with a mouse or a finger the screen needs a button.
            if (App.device != Device.TV) Pill("Back", onClick = { nav.pop() }, icon = Icons.AutoMirrored.Rounded.ArrowBack,
                modifier = Modifier.align(Alignment.BottomStart).padding(24.dp))
        }
        // Parental controls' PIN, over everything while it's asked for.
        io.github.novatv.play.ui.PinPad()
    }
}

/**
 * The left rail: a narrow column of icons with a cyan bar beside the open tab. While it has focus (or the mouse is over
 * it) it widens over the page to show labels. Focusing an item opens its tab.
 */
@Composable
private fun Rail(nav: Nav, onFocus: (Boolean) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    var pendingTab by remember { mutableStateOf<Tab?>(null) }
    val scope = rememberCoroutineScope()
    // On a TV the rail opens while it has focus; with a mouse, while the pointer is over it, so it closes as soon as
    // the mouse moves away even if a menu item was clicked.
    val hover = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val open = if (App.device == Device.TV) focused else hovered
    Row(Modifier.fillMaxHeight()) {
        Column(
            Modifier.graphicsLayer().width(if (open) S.railOpen else S.rail).fillMaxHeight().hoverable(hover)
                .background(if (open) C.rail.copy(alpha = 0.97f) else C.rail)
                .onFocusChanged { if (focused != it.hasFocus) { focused = it.hasFocus; onFocus(it.hasFocus) } }
                // Right goes back into the page (where focus last was), not to whatever sits beside the menu item.
                .onPreviewKeyEvent { k ->
                    if (k.type != KeyEventType.KeyDown || k.key != Key.DirectionRight) false
                    else try { nav.page(nav.tab).requestFocus(); true } catch (e: Exception) { false }
                }
                // Focus coming in (Left or Back from a page) lands on the open tab's icon.
                .returnFromTop(nav.topExit, nav.page(nav.tab))
                .enterAt(nav.railFocus)
                .padding(vertical = 22.dp, horizontal = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // NovaPlay's mark, with the name beside it while the rail is open.
            Row(Modifier.padding(start = 4.dp, bottom = 26.dp).height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(Res.drawable.logo_mark), "NovaPlay", Modifier.size(40.dp))
                if (open) { Spacer(Modifier.width(10.dp)); Text("NovaPlay", style = T.h2, maxLines = 1) }
            }
            for (t in tabs) {
                val selected = nav.tab == t
                // A plain focusable row with instant colour swaps: animated focus effects cost 70-80 ms frames on a Fire TV.
                var itemFocused by remember { mutableStateOf(false) }
                val fg = when { itemFocused -> C.onAccent; selected -> C.accent; else -> C.dim }
                Row(
                    Modifier.fillMaxWidth().height(46.dp)
                        .let { if (selected) it.focusRequester(nav.railFocus) else it }
                        .onFocusChanged {
                            itemFocused = it.isFocused
                            // Opens the tab once focus rests on it, so moving through the menu doesn't build every screen on the way.
                            // A tab already built opens at once (nothing to build on the way); others after a short rest.
                            if (it.isFocused) {
                                pendingTab = t
                                if (t in builtTabs) { if (nav.tab != t) nav.tab = t }
                                else scope.launch { delay(150); if (pendingTab == t && nav.tab != t) nav.tab = t }
                            }
                        }
                        // A click wins over the focus landing first on the open tab's item (focus entering the menu is sent
                        // there), whose delayed switch would otherwise take the page straight back: the second-click bug.
                        .clickable { pendingTab = t; nav.tab = t }
                        .background(if (itemFocused) C.accent else Color.Transparent, RoundedCornerShape(10.dp)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // The open tab's marker: a short cyan bar on the rail's left edge.
                    Box(Modifier.width(3.dp).height(22.dp).background(if (selected && !itemFocused) C.accent else Color.Transparent, RoundedCornerShape(2.dp)))
                    Spacer(Modifier.width(11.dp))
                    Icon(t.icon, size = 22.dp, tint = fg)
                    if (open) {
                        Spacer(Modifier.width(14.dp))
                        Text(t.label, style = T.body.copy(color = if (itemFocused) fg else if (selected) C.text else C.dim,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal), maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            // The time, at the foot of the rail.
            Text(clock(now()), style = T.tiny.copy(color = C.dim), maxLines = 1, modifier = Modifier.padding(start = if (open) 14.dp else 4.dp))
        }
        // A hairline between the rail and the page.
        Box(Modifier.width(1.dp).fillMaxHeight().background(C.line))
    }
}

/** The tabs built right now (on screen or hidden), for the menu: those open without waiting. */
private var builtTabs: List<Tab> = emptyList()

/** When a key was last pressed: tabs are built ahead only while the remote rests. */
@kotlin.concurrent.Volatile private var lastInputMs = 0L

/** How many tabs stay built in memory (the one on screen included). */
private const val KEEP_TABS = 6
/** On a device with under 2 GB (a Fire TV Stick): NovaPlay now uses about 280 MB there, so 4 fit. */
private const val KEEP_TABS_LOW = 4

/** Tabs the TV window keeps playing on (see [CORNER_TABS] for those that show it in a corner). */
internal val WINDOW_TABS = setOf(Tab.LIVE, Tab.GUIDE, Tab.SPORTS, Tab.MOVIES, Tab.SERIES, Tab.RECORDINGS, Tab.SEARCH)
/** Tabs with no window of their own: the TV window's channel plays on in their top right corner. */
internal val CORNER_TABS = setOf(Tab.MOVIES, Tab.SERIES, Tab.RECORDINGS, Tab.SEARCH)

/** "Exit NovaPlay?" with Yes and No (focus on No, so a second Back or OK by accident doesn't close the app). */
@Composable
private fun ExitPrompt(onYes: () -> Unit, onNo: () -> Unit) {
    val no = remember { androidx.compose.ui.focus.FocusRequester() }
    androidx.compose.ui.window.Dialog(onDismissRequest = onNo) {
        androidx.compose.runtime.LaunchedEffect(Unit) { repeat(10) { try { no.requestFocus(); return@LaunchedEffect } catch (e: Exception) { delay(80) } } }
        androidx.compose.foundation.layout.Column(Modifier.exitBox(), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
            io.github.novatv.play.ui.Text("Exit NovaPlay?", style = io.github.novatv.play.ui.T.h2.copy(color = androidx.compose.ui.graphics.Color.White))
            androidx.compose.foundation.layout.Spacer(Modifier.exitGap())
            androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp)) {
                io.github.novatv.play.ui.Pill("Yes", onClick = onYes)
                io.github.novatv.play.ui.Pill("No", onClick = onNo, primary = true, modifier = Modifier.focusRequester(no))
            }
        }
    }
}

private fun Modifier.exitBox() = this.clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
    .background(io.github.novatv.play.ui.C.panel).padding(horizontal = 40.dp, vertical = 28.dp)
private fun Modifier.exitGap() = this.height(20.dp)
