package io.github.novatv.play.desktop

import io.github.novatv.play.App
import io.github.novatv.play.data.GameAlert
import io.github.novatv.play.data.GameAlerter
import io.github.novatv.play.data.GameAlerts
import io.github.novatv.play.sports.SportEvent
import io.github.novatv.play.sports.State
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Game notifications on Windows while NovaPlay is open: Windows notifications from an icon in the taskbar's corner.
 * The planned ones ("Starts in 30 minutes", "Starting now") wait on timers; score changes and final results come
 * from watching Sports' list of games.
 */
object DesktopAlerts : GameAlerter {
    private val timer = java.util.Timer("game-alerts", true)
    private val pending = mutableListOf<java.util.TimerTask>()
    private var tray: java.awt.TrayIcon? = null

    /** The taskbar icon notifications come from, added on first use. Null where Windows has no notification area. */
    @Synchronized private fun icon(): java.awt.TrayIcon? {
        tray?.let { return it }
        if (!java.awt.SystemTray.isSupported()) return null
        return runCatching {
            val img = DesktopAlerts::class.java.classLoader.getResource("icon.png")?.let { java.awt.Toolkit.getDefaultToolkit().getImage(it) }
                ?: java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB)
            java.awt.TrayIcon(img, "NovaPlay").apply {
                isImageAutoSize = true
                // A click on the notification (or the icon) brings NovaPlay's window to the front.
                addActionListener { wake++ }
                java.awt.SystemTray.getSystemTray().add(this)
            }
        }.getOrNull()?.also { tray = it }
    }

    fun show(title: String, body: String) {
        runCatching { icon()?.displayMessage(title, body, java.awt.TrayIcon.MessageType.NONE) }
    }

    @Synchronized override fun replace(alerts: List<GameAlert>) {
        pending.forEach { it.cancel() }
        pending.clear()
        timer.purge()
        val now = System.currentTimeMillis()
        for (a in alerts) {
            if (a.at <= now) continue
            val task = object : java.util.TimerTask() { override fun run() { show(a.title, a.body) } }
            pending += task
            timer.schedule(task, java.util.Date(a.at))
        }
    }

    private fun score(e: SportEvent): String? {
        val h = e.home?.score ?: return null
        val a = e.away?.score ?: return null
        return "$h-$a"
    }

    private fun line(e: SportEvent): String {
        val h = e.home; val a = e.away
        return if (h != null && a != null && h.score != null && a.score != null) "${h.short} ${h.score} – ${a.score} ${a.short}" else e.title
    }

    /** Watches the followed games for a new score and the final whistle, and keeps live scores fresh while any is on. */
    fun start() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch {
            // What each followed game looked like last time: its state and score.
            val last = HashMap<String, Pair<State, String?>>()
            var first = true
            App.repo.sports.collect { st ->
                runCatching {
                    val mine = GameAlerts.followed(st.events)
                    for (e in mine) {
                        val was = last[e.id]
                        val sc = score(e)
                        if (!first && was != null) {
                            val (wasState, wasScore) = was
                            if (e.state == State.POST && wasState != State.POST) {
                                if (App.store.alertsEnd) show(e.title, "Full time · ${line(e)}")
                            } else if (e.state == State.LIVE && sc != null && wasScore != null && sc != wasScore) {
                                if (App.store.alertsScore) show(e.title, line(e))
                            }
                        }
                        last[e.id] = e.state to sc
                    }
                    if (mine.isNotEmpty() || st.events.isNotEmpty()) first = false
                }
            }
        }
        // While a followed game is on (or about to start), Sports is read again every minute so its score is current.
        scope.launch {
            while (true) {
                delay(60_000)
                runCatching {
                    val s = App.store
                    if (!s.alertsScore && !s.alertsEnd) return@runCatching
                    val now = System.currentTimeMillis()
                    val on = GameAlerts.followed(App.repo.sports.value.events)
                        .any { it.state == State.LIVE || (it.state == State.PRE && it.start <= now) }
                    if (on) App.repo.refreshSports(50_000L)
                }
            }
        }
    }
}
