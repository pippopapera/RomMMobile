package com.rommmobile.app.feature.downloads

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.rommmobile.app.R
import com.rommmobile.app.core.design.PopoActor
import com.rommmobile.app.core.design.PopoSprite
import com.rommmobile.app.core.design.RommTheme
import com.rommmobile.app.core.util.Format
import com.rommmobile.app.feature.downloads.engine.DownloadProgress

internal val DownloadSections.stationTitle: Int
    get() = when {
        arrived -> R.string.popo_train_arrival
        active.isNotEmpty() -> R.string.popo_train_active
        else -> R.string.popo_train_wait
    }

internal val DownloadSections.stationMessage: Int
    get() = when {
        items.isEmpty() -> R.string.dl_empty
        arrived -> R.string.dl_section_done
        active.isNotEmpty() -> R.string.popo_train_ride
        anyPending -> R.string.state_pending
        anyPaused -> R.string.state_paused
        anyFailed -> R.string.dl_section_failed
        else -> R.string.state_cancelled
    }

/** The queue keeps its own scroll and controls. The station occupies a separate, bounded area. */
@Composable
internal fun PopoDepot(
    sections: DownloadSections,
    progress: State<Map<Long, DownloadProgress>>,
    modifier: Modifier,
    queue: @Composable (Modifier) -> Unit,
) {
    val items = sections.items
    val arrived = sections.arrived
    val title = sections.stationTitle
    val message = sections.stationMessage
    val percent = remember(sections, progress) {
        derivedStateOf { sections.stationPercent(progress.value) }
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val width = maxWidth
        val height = maxHeight
        val font = RommTheme.layout.fontScale.coerceAtLeast(1f)
        val minQueue = 290.dp * font
        val beside = items.isNotEmpty() && width >= minQueue + 164.dp * font &&
            height >= 202.dp * font && height < width * .88f
        val depot: @Composable (Modifier) -> Unit = {
            Station(it, title, message, percent, arrived, items.isEmpty(), beside)
        }
        when {
            items.isEmpty() -> depot(Modifier.fillMaxSize())
            beside -> Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                // A single card can sit opposite the driver. Longer queues keep the full viewport.
                val queueWidth = if (items.size > 1 && width >= 548.dp * font) 384.dp * font else minQueue
                val panel = minOf(width * .39f, width - queueWidth, 372.dp)
                queue(Modifier.weight(1f).then(if (items.size == 1) Modifier else Modifier.fillMaxHeight()))
                depot(Modifier.width(panel).fillMaxHeight())
            }
            else -> Column(Modifier.fillMaxSize()) {
                // Let a short queue use its measured height. Bound a long queue so the station
                // stays visible, with enough space above it to read and operate the first card.
                val desired = when {
                    items.size == 1 -> 74.dp
                    height < 274.dp -> maxOf(height * .42f, height - 140.dp * font)
                    else -> minOf(height * .30f, 182.dp)
                }
                val reserved = minOf(desired, (height - 136.dp * font).coerceAtLeast(36.dp))
                queue(Modifier.fillMaxWidth().heightIn(max = (height - reserved).coerceAtLeast(0.dp)))
                depot(Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

// Use only live transfers. Old completed files must not inflate a new trip's progress.
internal fun DownloadSections.stationPercent(progress: Map<Long, DownloadProgress>): Int? {
    if (arrived) return 100
    var total = 0L
    var downloaded = 0L
    for (item in active) {
        val live = progress[item.id]
        val bytes = live?.total?.takeIf { it > 0 } ?: item.totalBytes
        if (bytes <= 0) return null
        total += bytes
        downloaded += (live?.downloaded ?: item.downloadedBytes).coerceIn(0L, bytes)
    }
    return if (total > 0) Format.percent(downloaded, total) else null
}

@Composable
private fun Station(modifier: Modifier, title: Int, message: Int, percent: State<Int?>, arrived: Boolean, empty: Boolean, beside: Boolean) {
    val colors = RommTheme.colors
    BoxWithConstraints(modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        val stack = beside || maxHeight > maxWidth * 1.05f || (maxWidth < 270.dp && maxHeight >= 155.dp)
        val font = RommTheme.layout.fontScale.coerceAtLeast(1f)
        val textHeight = maxHeight / font
        val large = textHeight >= 118.dp && maxWidth >= 295.dp
        val span = minOf(maxWidth, 820.dp)
        val actorSize = minOf(
            maxHeight * .97f, span * .46f, 342.dp,
            (span - 205.dp * font).coerceAtLeast(minOf(48.dp, span * .25f))
        )
        val wideLabel = span - actorSize - 12.dp >= 195.dp * font
        val align = if (stack) TextAlign.Center else TextAlign.Start
        val body: @Composable (Modifier) -> Unit = { space ->
            Column(
                space,
                horizontalAlignment = if (stack) Alignment.CenterHorizontally else Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(if (large) 6.dp else 2.dp),
            ) {
                Text(
                    stringResource(title), color = colors.primaryLighten, textAlign = align,
                    style = if (large) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                    maxLines = if (textHeight >= 106.dp) 2 else 1, overflow = TextOverflow.Ellipsis,
                )
                if (textHeight >= 64.dp || (wideLabel && textHeight >= 48.dp)) {
                    Text(
                        stringResource(message), color = colors.onSurface, textAlign = align,
                        style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (empty && textHeight >= 142.dp) {
                    Text(
                        stringResource(R.string.dl_empty_hint), style = MaterialTheme.typography.bodySmall,
                        textAlign = align, color = colors.onSurfaceMuted, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    )
                }
                StationProgress(percent, textHeight, wideLabel)
            }
        }
        if (stack) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // Measure labels before the sprite. A wrapped message gets its own height.
                BoxWithConstraints(Modifier.weight(1f, fill = false)) {
                    Driver(arrived, minOf(maxWidth, maxHeight, 352.dp))
                }
                body(Modifier.widthIn(max = 352.dp).fillMaxWidth())
            }
        } else {
            Row(
                Modifier.widthIn(max = 820.dp).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Driver(arrived, actorSize)
                body(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun StationProgress(progress: State<Int?>, textHeight: Dp, wideLabel: Boolean) {
    val percent = progress.value
    if (textHeight >= 108.dp || (percent != null && textHeight >= (if (wideLabel) 72.dp else 92.dp))) {
        TrainLine(percent)
    }
}

@Composable
private fun Driver(arrived: Boolean, size: Dp) {
    if (arrived) {
        Image(
            ImageBitmap.imageResource(R.drawable.popo_actor_arrival), null, Modifier.size(size),
            contentScale = ContentScale.Fit, filterQuality = FilterQuality.None,
        )
    } else {
        PopoSprite(PopoActor.Driver, Modifier.size(size))
    }
}

@Composable
private fun TrainLine(percent: Int?) {
    val colors = RommTheme.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(Modifier.weight(1f).height(20.dp)) {
            val radius = minOf(9.dp.toPx(), size.width / 16f)
            if (radius <= 0f) return@Canvas
            val start = Offset(radius, size.height / 2)
            val end = Offset(size.width - radius, start.y)
            val line = end.x - start.x
            val fraction = (percent ?: 0) / 100f
            val thickness = 2.dp.toPx()
            val active = colors.primaryLighten
            val dim = colors.gray.copy(alpha = .64f)
            drawLine(dim, start, end, thickness)
            drawLine(active, start, Offset(start.x + line * fraction, start.y), thickness)
            val current = ((percent ?: 0) / 20).coerceIn(0, 5)
            for (i in 0..5) {
                val center = Offset(start.x + line * i / 5f, start.y)
                rotate(45f, center) {
                    val half = radius * .44f
                    val origin = Offset(center.x - half, center.y - half)
                    val square = Size(2 * half, 2 * half)
                    drawRect(if (i <= current) active else colors.background, origin, square)
                    if (i > current) drawRect(dim, origin, square, style = Stroke(thickness))
                    if (i == current) drawRect(
                        active, Offset(center.x - radius * .7f, center.y - radius * .7f),
                        Size(radius * 1.4f, radius * 1.4f), style = Stroke(1.dp.toPx()),
                    )
                }
            }
        }
        if (percent != null) Text("$percent%", color = colors.primaryLighten, style = MaterialTheme.typography.labelLarge)
    }
}
