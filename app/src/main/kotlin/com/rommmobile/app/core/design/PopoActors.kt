package com.rommmobile.app.core.design

import android.content.Context
import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.util.SparseArray
import androidx.annotation.DrawableRes
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.rommmobile.app.R
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

// Only retain the listed sheets used by tabs and the library, and only after their first draw.
// No cover, network data or Activity goes in this store.
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
internal class PopoTabAssets(
    val skyline: ImageBitmap,
    val badge: Painter,
    val shared: Boolean,
) : ComponentCallbacks2 {
    val images = SparseArray<ImageBitmap>(if (shared) 7 else 1)
    var started = false
    override fun onConfigurationChanged(newConfig: Configuration) = Unit
    override fun onLowMemory() = images.clear()
    override fun onTrimMemory(level: Int) = images.clear()
}

internal val LocalPopoTabAssets = staticCompositionLocalOf<PopoTabAssets?> { null }

@Composable
internal fun rememberTabAssets(): PopoTabAssets {
    // The collection badges have one fixed size per grid. Keep just one
    // vector renderer for the badges and share the already visible backdrop.
    val skyline = ImageBitmap.imageResource(R.drawable.popo_skyline)
    val badge = rememberVectorPainter(PopoIcons.Collections)
    val app = LocalContext.current.applicationContext
    val cache = remember(app, LocalConfiguration.current, skyline, badge) {
        val am = app.getSystemService(ActivityManager::class.java)
        // The two library guests add at most 9.0625 MiB to the five tab sheets.
        PopoTabAssets(skyline, badge, am != null && !am.isLowRamDevice && am.memoryClass >= 192)
    }
    LifecycleStartEffect(cache, app) {
        cache.started = true
        app.registerComponentCallbacks(cache)
        onStopOrDispose {
            cache.started = false
            app.unregisterComponentCallbacks(cache)
            cache.images.clear()
        }
    }
    return cache
}

@Composable
internal fun tabSheet(@DrawableRes id: Int): ImageBitmap {
    val cache = LocalPopoTabAssets.current
    val keep = id == R.drawable.popo_actor_popo || (cache?.shared == true && when (id) {
        R.drawable.popo_actor_bar, R.drawable.popo_actor_driver,
        R.drawable.popo_actor_doc, R.drawable.popo_netrunner,
        R.drawable.popo_actor_engram, R.drawable.popo_actor_johnny -> true
        else -> false
    })
    if (cache == null || !keep) return ImageBitmap.imageResource(id)
    val image = cache.images[id] ?: ImageBitmap.imageResource(id)
    // Effects run on Main. Never recycle any bitmap, including after trimming.
    SideEffect { if (cache.started) cache.images.put(id, image) }
    return image
}

/** One sheet per visible actor. Only the Canvas reads the frame, never the list or toolbar. */
@Composable
internal fun PopoSprite(actor: PopoActor, modifier: Modifier = Modifier) {
    val sheet = tabSheet(actor.sheet)
    val owner = LocalLifecycleOwner.current
    val cell = remember(actor) { mutableIntStateOf(actor.timeline.first()) }
    LaunchedEffect(owner, actor) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val start = SystemClock.uptimeMillis()
            while (isActive) {
                val elapsed = SystemClock.uptimeMillis() - start
                val tick = elapsed * 12 / 1000
                cell.intValue = actor.timeline[(tick % actor.timeline.size).toInt()]
                delay(((tick + 1) * 1000 + 11) / 12 - elapsed)
            }
        }
    }
    // Give the animated area its own display list. Leave the parent artwork untouched.
    Canvas(modifier.graphicsLayer()) {
        val n = cell.intValue
        val side = size.minDimension.roundToInt()
        if (side > 0) drawImage(
            image = sheet,
            srcOffset = IntOffset(n % actor.columns * 128, n / actor.columns * 128),
            srcSize = IntSize(128, 128),
            dstOffset = IntOffset(((size.width - side) / 2).roundToInt(), ((size.height - side) / 2).roundToInt()),
            dstSize = IntSize(side, side),
            filterQuality = FilterQuality.None,
        )
    }
}

@Composable
internal fun PopoBoot() {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        PopoSprite(PopoActor.Popo, Modifier.size(if (RommTheme.layout.isShort) 100.dp else 156.dp))
        Text("POPO 2077", style = MaterialTheme.typography.titleLarge, color = PopoPalette.primary)
    }
}

internal val LocalPopoVisits = staticCompositionLocalOf<PopoVisits> { error("No visit rotation provided") }

@Composable
internal fun rememberPopoVisits(): PopoVisits {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        val prefs = context.getSharedPreferences("popo_dialogue", Context.MODE_PRIVATE)
        PopoVisits(saved = prefs.getString("order_v1", null)) { state ->
            prefs.edit().putString("order_v1", state).apply()
        }
    }
}

@Composable
internal fun rememberPopoEncounter(slug: String, visible: Boolean): Int? {
    val rotation = LocalPopoVisits.current
    // Keep the line through typing, sorting and view changes. Deliberately do not
    // restore it from the back stack when a game detail or another tab closes.
    var shown by remember(rotation, slug) { mutableStateOf<Int?>(null) }
    if (!visible) return null
    shown?.let { return it }
    val line = rotation.peek()
    SideEffect {
        shown = line
        rotation.advance()
    }
    return line
}

@Composable
internal fun PopoEncounter(visit: Int) {
    val c = PopoPalette
    val actor: PopoActor
    val label: String
    val ink: Color
    val quote: String
    when {
        visit >= PopoVisits.GHOST -> {
            actor = PopoActor.Engram
            label = stringResource(R.string.popo_guest_ghost)
            ink = c.primaryLighten
            quote = stringArrayResource(R.array.popo_ghost)[visit - PopoVisits.GHOST]
        }
        visit >= PopoVisits.POPO -> {
            actor = PopoActor.Popo
            label = "Popo"
            ink = c.primary
            quote = stringArrayResource(R.array.popo_gamer)[visit - PopoVisits.POPO]
        }
        else -> {
            actor = PopoActor.Johnny
            label = "Johnny Silverpaw"
            ink = Color(0xFFFF806D)
            quote = stringArrayResource(R.array.popo_johnny)[visit - PopoVisits.JOHNNY]
        }
    }
    val l = RommTheme.layout
    val short = l.heightDp < 390
    val tiny = l.heightDp < 300
    val side = when {
        tiny -> 48.dp
        short -> 68.dp
        l.heightDp < 450 -> 88.dp
        l.widthDp < 560 -> (l.heightDp * .215f).dp.coerceIn(96.dp, 120.dp)
        l.heightDp < 540 -> 112.dp
        else -> (l.heightDp * .225f).dp.coerceIn(116.dp, 152.dp)
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Image(LocalPopoTabAssets.current?.skyline ?: ImageBitmap.imageResource(R.drawable.popo_skyline), null, filterQuality = FilterQuality.None,
            modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            listOf(c.background.copy(alpha = .44f), c.background.copy(alpha = .78f), c.background.copy(alpha = .60f)))))
        Row(Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(start = 4.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            PopoSprite(actor, Modifier.size(side))
            Box(Modifier.weight(1f).padding(vertical = if (short) 2.dp else 5.dp)) {
                Box(Modifier.padding(top = if (l.fontScale > 1.15f) 14.dp else 9.dp)
                    .fillMaxWidth().heightIn(min = side * .56f)
                    .drawWithCache {
                        val u = 2.dp.toPx().roundToInt().coerceAtLeast(1).toFloat()
                        val outside = bubblePath(size, u, 0f)
                        val inside = bubblePath(size, u, u)
                        onDrawBehind {
                            drawPath(outside, ink)
                            drawPath(inside, c.background.copy(alpha = .97f))
                        }
                    }.padding(start = 22.dp, end = 10.dp, top = 12.dp, bottom = if (short) 5.dp else 9.dp),
                    contentAlignment = Alignment.CenterStart) {
                    Text(quote, color = c.onSurface, style = MaterialTheme.typography.bodyMedium,
                        fontSize = (if (short) 13 else 15).sp, lineHeight = (if (short) 15 else 18).sp)
                }
                Row(Modifier.padding(start = 22.dp).background(ink, MaterialTheme.shapes.extraSmall)
                    .padding(horizontal = 7.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(PopoIcons.Paw, null, Modifier.size(12.dp), c.background)
                    Text(label.uppercase(), color = c.background, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
            }
        }
    }
}

internal fun bubblePath(size: Size, u: Float, inset: Float): Path {
    val left = 5 * u + inset
    val right = size.width - inset
    val bottom = size.height - inset
    val mid = (size.height / (2 * u)).roundToInt() * u
    return Path().apply {
        moveTo(left + 3 * u, inset)
        lineTo(right - 3 * u, inset)
        lineTo(right - 3 * u, inset + u)
        lineTo(right - u, inset + u)
        lineTo(right - u, inset + 3 * u)
        lineTo(right, inset + 3 * u)
        lineTo(right, bottom - 3 * u)
        lineTo(right - u, bottom - 3 * u)
        lineTo(right - u, bottom - u)
        lineTo(right - 3 * u, bottom - u)
        lineTo(right - 3 * u, bottom)
        lineTo(left + 3 * u, bottom)
        lineTo(left + 3 * u, bottom - u)
        lineTo(left + u, bottom - u)
        lineTo(left + u, bottom - 3 * u)
        lineTo(left, bottom - 3 * u)
        lineTo(left, mid + 3 * u - inset)
        lineTo(left - 2 * u, mid + 3 * u - inset)
        lineTo(left - 2 * u, mid + 2 * u - inset)
        lineTo(left - 4 * u, mid + 2 * u - inset)
        lineTo(left - 4 * u, mid + u - inset)
        lineTo(2 * inset, mid + u - inset)
        lineTo(2 * inset, mid - 2 * u + inset)
        lineTo(left, mid - 2 * u + inset)
        lineTo(left, inset + 3 * u)
        lineTo(left + u, inset + 3 * u)
        lineTo(left + u, inset + u)
        lineTo(left + 3 * u, inset + u)
        close()
    }
}
