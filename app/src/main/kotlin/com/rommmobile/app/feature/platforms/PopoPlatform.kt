package com.rommmobile.app.feature.platforms

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rommmobile.app.R
import com.rommmobile.app.core.design.*
import com.rommmobile.app.core.util.Format
import com.rommmobile.app.data.repo.Platform

/** [filterQuality] stays off at normal sizes to keep the pixels sharp. */
@Composable
internal fun PopoMachine(slug: String, fsSlug: String, modifier: Modifier = Modifier, filterQuality: FilterQuality = FilterQuality.None) {
    val id = popoConsole(slug) ?: popoConsole(fsSlug) ?: R.drawable.popo_console_generic
    Image(ImageBitmap.imageResource(id), null, modifier, filterQuality = filterQuality)
}

@Composable
internal fun PopoPlatform(p: Platform, onClick: () -> Unit, modifier: Modifier, compact: Boolean, imageSide: androidx.compose.ui.unit.Dp? = null) {
    val c = RommTheme.colors
    val l = RommTheme.layout
    val shape = MaterialTheme.shapes.large
    var focus by remember { mutableStateOf(false) }
    val edge = if (focus) c.primary else Color(0xFF354D6A)
    val color = if (focus) c.primary else c.primaryLighten
    val artSize = imageSide ?: when { compact -> 54.dp; l.isShort || l.widthDp < 520 -> 64.dp; else -> 80.dp }
    Column(modifier.gamepadFocus(shape, scale=PLATFORM_FOCUS_SCALE, onFocused = { focus=it }).clip(shape)
        .background(if(focus) Color(0xFF2C2830) else c.surface)
        .border(if(focus) 2.dp else 1.dp, edge, shape).clickable(onClick=onClick)
        .padding(2.dp),horizontalAlignment=Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(artSize+22.dp).drawWithCache {
            val light = Brush.radialGradient(listOf(color.copy(alpha=.13f),Color.Transparent),
                center=Offset(size.width/2,size.height*.68f),radius=size.width*.66f)
            val u = 1.dp.toPx()
            // The original squares start at (step, step). drawPoints takes their
            // centres. Record one array in the display list instead of one op per dot.
            val step = 7.dp.roundToPx().coerceAtLeast(1)
            val columns = ((size.width.toInt() - 1) / step).coerceAtLeast(0)
            val rows = ((kotlin.math.ceil(size.height - 2 * u).toInt() - 1) / step).coerceAtLeast(0)
            val points = FloatArray(columns * rows * 2)
            var i = 0
            for (row in 1..rows) for (column in 1..columns) {
                points[i++] = column * step + u / 2
                points[i++] = row * step + u / 2
            }
            val dots = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color.copy(alpha = .12f).toArgb()
                style = android.graphics.Paint.Style.STROKE
                strokeCap = android.graphics.Paint.Cap.SQUARE
                strokeWidth = u
            }
            onDrawBehind {
                drawRect(light)
                if (points.isNotEmpty()) drawContext.canvas.nativeCanvas.drawPoints(points, dots)
                drawRect(edge,Offset(0f,size.height-u),Size(size.width,u))
                repeat(3){ drawRect(color, Offset(u*(6+it*5),size.height-2*u),Size(3*u,2*u)) }
            }
        }) {
            Row(Modifier.fillMaxWidth().padding(horizontal=6.dp,vertical=4.dp),
                horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(3.dp)) {
                    val badge = LocalPopoTabAssets.current?.badge ?: rememberVectorPainter(PopoIcons.Collections)
                    Icon(badge, null, Modifier.size(12.dp), color)
                    Text(p.romCount.toString(),style=MaterialTheme.typography.labelSmall,color=color,maxLines=1)
                }
                if (!compact && p.sizeBytes>0) Text(Format.bytes(p.sizeBytes),style=MaterialTheme.typography.labelSmall,color=c.onSurfaceMuted,maxLines=1)
            }
            PopoMachine(p.slug,p.fsSlug,Modifier.align(Alignment.BottomCenter).padding(bottom=4.dp).size(artSize))
        }
        Box(Modifier.fillMaxWidth().heightIn(min=if(compact) 32.dp else 42.dp)
            .background(if(focus) c.primary else Color.Transparent).padding(horizontal=4.dp,vertical=3.dp),
            contentAlignment=Alignment.Center) {
            Text(p.name,style=MaterialTheme.typography.titleSmall.copy(lineHeight=17.sp),
                textAlign=TextAlign.Center,maxLines=2,overflow=TextOverflow.Ellipsis,color=if(focus) c.background else c.onSurface)
        }
    }
}
