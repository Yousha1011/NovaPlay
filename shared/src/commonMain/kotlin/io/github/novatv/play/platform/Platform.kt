package io.github.novatv.play.platform

import io.github.novatv.play.data.PlayItem
import kotlinx.coroutines.CoroutineDispatcher
import okio.Path

/** What each platform (Fire TV, Windows, iPhone) provides on its own. */
expect fun nowMs(): Long

/** The dispatcher for blocking work: network, files, the guide database. */
expect val IO: CoroutineDispatcher

expect fun logW(msg: String, t: Throwable? = null)

/** Lower case without accents: "Çorum" -> "corum". */
expect fun foldAccents(s: String): String

/** Unpacks a gzip file. */
expect fun gunzip(src: Path, dst: Path)

/** Where the app keeps its files (library cache, guide database) and its image cache. */
expect fun dataDir(): Path
expect fun cacheDir(): Path

/** Small values the app remembers between runs. */
expect class Prefs() {
    fun getString(k: String, def: String?): String?
    fun putString(k: String, v: String?)
    fun getBoolean(k: String, def: Boolean): Boolean
    fun putBoolean(k: String, v: Boolean)
    fun getInt(k: String, def: Int): Int
    fun putInt(k: String, v: Int)
}

/** What differs in how the app is used: a TV remote, a mouse and keyboard, or a touch screen. */
enum class Device { TV, DESKTOP, PHONE }

/** Set by each platform at start. */
interface Host {
    val device: Device
    /** Opens the player full screen. */
    fun play(item: PlayItem)
    fun toast(msg: String)
    /** Opens a web page outside the app; platforms without a browser to hand ignore it. */
    fun openUrl(url: String) {}
    /** Closes the app completely (the TV's Exit NovaPlay): its screens, then the process, so nothing runs behind. */
    fun exitApp() {}
    /**
     * Opens the first of [packages] installed (an Android app), else [web]. False when neither could be opened (a TV
     * with no browser): the caller then names the app to install.
     */
    fun openApp(packages: List<String>, web: String, name: String = ""): Boolean { openUrl(web); return true }
    /** Keeps a snapshot of the settings where it survives reinstalling the app (the iPhone's Keychain). */
    fun saveBackup(json: String) {}
    fun restoreBackup(): String? = null
    /** The screen's own density (Android's dp scale), where the app draws at another scale: 0 where it doesn't. */
    val systemDensity: Float get() = 0f
    /** This device's address for push messages (the Android phone app, once Firebase gives one); null: none. */
    val pushToken: String? get() = null
    /** Shows game notifications at set times (the phone apps); null hides the notification settings. */
    val alerter: io.github.novatv.play.data.GameAlerter? get() = null
    /** Score changes and final results shown by the device itself while the app is open (the PC), not pushed. */
    val liveAlerts: Boolean get() = false
    /** Records live TV, where the platform can (Android); null hides recording. */
    val recorder: io.github.novatv.play.data.Recorder? get() = null
    /** A small muted player for Live TV previews, where the device can afford one (Android TV); null shows a still panel. */
    val previewEngine: io.github.novatv.play.data.PreviewEngine? get() = null
    /** Whether the preview's player can carry on full screen (Seamless Fullscreen Playback); false hides the setting. */
    val seamlessHandover: Boolean get() = previewEngine != null
    /** Whether playlists and the guide can update while the app is closed (Android); false hides the overnight options. */
    val backgroundSync: Boolean get() = false
    /** Arms (or, with [enabled] false, cancels) the nightly update at [hour] o'clock. */
    fun scheduleOvernight(enabled: Boolean, hour: Int) {}
    /** Runs the nightly update now, the way it runs at night; its result lands in Store.overnightLast. */
    fun runOvernightNow() {}
    /** This device's file in a release ("NovaPlay-1.2.apk"); null opens the release page instead of installing. */
    val updateAsset: Regex? get() = null
    /** Installs a downloaded update (Android's installer, the Windows setup). */
    fun installUpdate(file: String) {}
    /** Under 2 GB of memory (a Fire TV Stick): caches are kept smaller. */
    val lowMemory: Boolean get() = false
    /** A fixed size for decoded logos and posters, or null for a share of the app's memory. */
    val imageCacheBytes: Long? get() = null
}

/** Percent-encodes [s] as UTF-8, as URLEncoder does for query values. */
fun urlEncode(s: String): String = buildString {
    for (b in s.encodeToByteArray()) {
        val c = b.toInt() and 0xff
        when {
            c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c in '0'.code..'9'.code || c == '-'.code || c == '_'.code ||
                c == '.'.code || c == '*'.code -> append(c.toChar())
            c == ' '.code -> append('+')
            else -> { append('%'); append("0123456789ABCDEF"[c shr 4]); append("0123456789ABCDEF"[c and 15]) }
        }
    }
}

/** 12345 -> "12,345". */
fun grouped(n: Number): String {
    val s = n.toLong().toString()
    val neg = s.startsWith("-")
    val d = s.removePrefix("-")
    val out = StringBuilder()
    for ((i, ch) in d.withIndex()) {
        if (i > 0 && (d.length - i) % 3 == 0) out.append(',')
        out.append(ch)
    }
    return (if (neg) "-" else "") + out
}

fun pad2(n: Number): String = n.toLong().toString().padStart(2, '0')

/** Runs [block] on the calling thread at background priority, so the screen keeps the CPU (a Fire TV has little). */
expect fun <T> lowPriority(block: () -> T): T
