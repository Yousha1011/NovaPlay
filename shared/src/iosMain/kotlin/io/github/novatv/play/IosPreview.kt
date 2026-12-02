package io.github.novatv.play

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import io.github.novatv.play.data.PreviewEngine
import io.github.novatv.play.data.PreviewEvent
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.AVFoundation.AVLayerVideoGravityResizeAspect
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVPlayerLayer
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.muted
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.preferredForwardBufferDuration
import platform.AVFoundation.preferredMaximumResolution
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSURL
import platform.QuartzCore.CATransaction
import platform.UIKit.UIColor
import platform.UIKit.UIView

/** The view the preview draws in: its player layer always fills it. */
@OptIn(ExperimentalForeignApi::class)
private class PreviewView : UIView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0)) {
    val playerLayer = AVPlayerLayer()

    init {
        backgroundColor = UIColor.blackColor
        userInteractionEnabled = false
        playerLayer.videoGravity = AVLayerVideoGravityResizeAspect
        layer.addSublayer(playerLayer)
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        playerLayer.frame = bounds
        CATransaction.commit()
    }
}

/**
 * The iPhone's Live TV preview: a muted AVPlayer with a short buffer, capped at 720p to keep memory low. AVPlayer plays
 * HLS only, so a channel's .ts address is first tried as .m3u8 (the address the server gives HLS on), then as it is.
 * Readiness and failures are checked a few times a second rather than observed. The player and its item go as soon
 * as the preview stops. Full screen opens its own player (no hand over).
 */
@OptIn(ExperimentalForeignApi::class)
object IosPreviewEngine : PreviewEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val view: PreviewView by lazy { PreviewView() }
    private var player: AVPlayer? = null
    private var watch: Job? = null
    private var generation = 0

    override fun play(url: String, onEvent: (PreviewEvent) -> Unit) {
        release()
        val gen = generation
        val tries = hlsTwin(url)?.let { listOf(it, url) } ?: listOf(url)
        watch = scope.launch {
            for ((i, u) in tries.withIndex()) {
                if (gen != generation) return@launch
                val item = makeItem(u) ?: continue
                val p = player ?: AVPlayer().also { it.muted = true; player = it; view.playerLayer.player = it }
                p.replaceCurrentItemWithPlayerItem(item)
                p.play()
                var waited = 0L
                while (gen == generation) {
                    if (item.status == AVPlayerItemStatusFailed) break
                    if (view.playerLayer.readyForDisplay) {
                        onEvent(PreviewEvent.Ready)
                        // Playing: a stream that fails later shows the error.
                        while (gen == generation) {
                            if (item.status == AVPlayerItemStatusFailed) { onEvent(PreviewEvent.Error("The channel stopped")); return@launch }
                            delay(1000)
                        }
                        return@launch
                    }
                    if (waited > 15_000) break
                    delay(250); waited += 250
                }
                if (gen != generation) return@launch
                p.pause()
                p.replaceCurrentItemWithPlayerItem(null)
                if (i == tries.lastIndex) { onEvent(PreviewEvent.Error("This channel can't be previewed")); return@launch }
            }
            if (gen == generation) onEvent(PreviewEvent.Error("This stream address is not valid"))
        }
    }

    private fun makeItem(url: String): AVPlayerItem? {
        val u = NSURL.URLWithString(url) ?: return null
        val headers = mutableMapOf<Any?, Any?>("User-Agent" to streamUa(url))
        streamReferer(url).takeIf { it.isNotEmpty() }?.let { headers["Referer"] = it }
        val asset = AVURLAsset(uRL = u, options = mapOf<Any?, Any?>("AVURLAssetHTTPHeaderFieldsKey" to headers))
        return AVPlayerItem(asset = asset).apply {
            preferredForwardBufferDuration = 2.0
            preferredMaximumResolution = CGSizeMake(1280.0, 720.0)
        }
    }

    /** "…/123.ts" (optionally with a query) as "…/123.m3u8", or null when the address isn't a .ts one. */
    private fun hlsTwin(url: String): String? {
        val q = url.indexOf('?').let { if (it < 0) url.length else it }
        val path = url.substring(0, q)
        if (!path.endsWith(".ts")) return null
        return path.dropLast(3) + ".m3u8" + url.substring(q)
    }

    override fun release() {
        generation++
        watch?.cancel(); watch = null
        val p = player ?: return
        player = null
        p.pause()
        p.replaceCurrentItemWithPlayerItem(null)
        view.playerLayer.player = null
    }

    @Composable
    override fun Video(modifier: Modifier) {
        UIKitView(factory = { view }, modifier = modifier)
    }
}
