package io.github.novatv.play.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import coil3.compose.AsyncImage
import io.github.novatv.play.platform.Time
import io.github.novatv.play.platform.pad2

@Composable
fun Icon(v: ImageVector, size: Dp = 22.dp, tint: Color = C.text, modifier: Modifier = Modifier) {
    Image(v, null, modifier.size(size), colorFilter = ColorFilter.tint(tint))
}

/** A channel's logo on a soft plate, or its initials when there is none. */
@Composable
fun Logo(url: String?, name: String, modifier: Modifier = Modifier) {
    BareLogo(url, name, modifier, T.h2.copy(color = C.dim))
}

/** A poster (2:3) with title underneath and an optional watch-progress bar. */
@Composable
fun PosterCard(title: String, image: String?, sub: String?, onClick: () -> Unit, modifier: Modifier = Modifier,
               progress: Float? = null, onLongClick: (() -> Unit)? = null) {
    Column(modifier) {
        Tile(onClick, Modifier.fillMaxWidth().aspectRatio(2f / 3f), onLongClick = onLongClick, shape = RoundedCornerShape(10.dp)) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(C.panelHi, C.panel))), contentAlignment = Alignment.Center) {
                Text(initials(title), style = T.hero.copy(color = C.faint))
            }
            if (!image.isNullOrBlank()) AsyncImage(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (progress != null) Bar(progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(8.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(title, style = T.body.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!sub.isNullOrBlank()) Text(sub, style = T.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Bar(fraction: Float, modifier: Modifier = Modifier, color: Color = C.accent) {
    Box(modifier.height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x33FFFFFF))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(4.dp).background(color))
    }
}

@Composable
fun Badge(text: String, color: Color = C.live) {
    Box(Modifier.clip(RoundedCornerShape(5.dp)).background(color).padding(horizontal = 7.dp, vertical = 2.dp)) {
        Text(text, style = T.tiny.copy(color = Color.White))
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: String? = null) {
    Row(modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(text, style = T.h2)
        if (trailing != null) Text(trailing.uppercase(), style = T.tiny.copy(letterSpacing = 1.4.sp), modifier = Modifier.padding(bottom = 3.dp))
    }
}

/**
 * False inside a tab kept built but hidden: its endless animations (spinners, pulsing placeholders) then stand still,
 * since one running there redrew the app on every frame for nothing, slowing everything on a Fire TV.
 */
val LocalPageShown = androidx.compose.runtime.staticCompositionLocalOf { true }

@Composable
fun Spinner(modifier: Modifier = Modifier, size: Dp = 36.dp) {
    if (!LocalPageShown.current) { Canvas(modifier.size(size)) {}; return }
    val t = rememberInfiniteTransition(label = "spin")
    val a = t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "a")
    // Turned while drawing, so the spinner doesn't recompose on every frame.
    Canvas(modifier.size(size).graphicsLayer { rotationZ = a.value }) {
        drawArc(Brush.sweepGradient(listOf(Color.Transparent, C.accent)), 0f, 300f, false, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
fun Message(title: String, body: String? = null, modifier: Modifier = Modifier, content: @Composable () -> Unit = {}) {
    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = T.h1)
        if (body != null) { Spacer(Modifier.height(8.dp)); Text(body, style = T.body.copy(color = C.dim)) }
        Spacer(Modifier.height(20.dp))
        content()
    }
}

fun initials(name: String): String = name.split(' ', '-', '|', ':').filter { it.isNotBlank() && it[0].isLetterOrDigit() }.take(2)
    .joinToString("") { it.take(1).uppercase() }.ifEmpty { "•" }

fun clock(t: Long): String = Time.hm(t)
fun dayLabel(t: Long): String {
    val d0 = Time.dayStart()
    return when ((t - d0).floorDiv(86_400_000L)) {
        0L -> "Today"; 1L -> "Tomorrow"; -1L -> "Yesterday"
        else -> Time.dayMonth(t)
    }
}

fun duration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "${s / 3600}:${pad2(s / 60 % 60)}:${pad2(s % 60)}" else "${s / 60}:${pad2(s % 60)}"
}

/** A glow behind the screen content: the app's soft blue-violet backdrop. */
@Composable
fun Backdrop(modifier: Modifier = Modifier) {
    // Drawn into its own layer once and reused: two full-screen gradients redrawn every frame were costly on a Fire TV.
    Canvas(modifier.fillMaxSize().graphicsLayer()) {
        if (Look.modern) { drawRect(Brush.verticalGradient(listOf(C.bg2, C.bg))); return@Canvas }
        // Flat graphite with a faint lift at the top: artwork and the cyan accent carry the colour.
        drawRect(C.bg)
        drawRect(Brush.verticalGradient(listOf(C.bg2, C.bg), endY = size.height * 0.5f), size = size.copy(height = size.height * 0.5f))
    }
}

@Composable
fun Dot(color: Color, size: Dp = 8.dp) = Box(Modifier.size(size).clip(CircleShape).background(color))

/**
 * Grey outlines of rows (a logo and two lines each), gently pulsing, where content is about to appear: the screen
 * looks ready at once instead of saying "Loading". [poster] draws poster cards in a row instead (films, series).
 */
@Composable
fun Placeholders(rows: Int = 6, poster: Boolean = false, modifier: Modifier = Modifier) {
    // The pulse is applied while drawing (the rows don't recompose on every frame), and only on the tab on screen.
    val pulse = if (LocalPageShown.current) rememberInfiniteTransition(label = "placeholders").animateFloat(0.45f / 0.85f, 1f,
        infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse), label = "pulse") else null
    val shade = C.panelHi.copy(alpha = C.panelHi.alpha * 0.85f)
    val layer = modifier.graphicsLayer { alpha = pulse?.value ?: 0.75f }
    if (poster) Row(layer.padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        repeat(rows) { Box(Modifier.width(150.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp)).background(shade)) }
    } else Column(layer.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(rows) { i ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(78.dp, 52.dp).clip(RoundedCornerShape(8.dp)).background(shade))
                Spacer(Modifier.width(14.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.width((220 + (i * 37) % 120).dp).height(16.dp).clip(RoundedCornerShape(4.dp)).background(shade))
                    Box(Modifier.width((140 + (i * 53) % 90).dp).height(12.dp).clip(RoundedCornerShape(4.dp)).background(shade))
                }
            }
        }
    }
}

/** The channel's language ("Hindi", "Arabic") as a small tag, when its name or group tells; none for addon streams. */
@Composable
fun LangTag(c: io.github.novatv.play.data.Channel) {
    if (c.categoryId == io.github.novatv.play.data.Addons.CATEGORY || c.id.startsWith("addon:")) return
    val lang = androidx.compose.runtime.remember(c.id, c.name) { io.github.novatv.play.data.ChannelLanguage.of(c) } ?: return
    Spacer(Modifier.width(6.dp))
    Box(Modifier.clip(RoundedCornerShape(5.dp)).background(Color(0x33FFFFFF)).padding(horizontal = 6.dp, vertical = 1.dp)) {
        Text(lang, style = T.tiny.copy(color = Color(0xFFDDE3EE)), maxLines = 1)
    }
}
