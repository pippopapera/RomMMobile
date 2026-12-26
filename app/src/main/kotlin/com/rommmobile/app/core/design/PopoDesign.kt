package com.rommmobile.app.core.design

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rommmobile.app.R

internal val PopoPalette = RommColors(
    isDark = true,
    primary = Color(0xFFFFE143), primaryLighten = Color(0xFF51F5EA), primaryDarken = Color(0xFF173844),
    secondary = Color(0xFF58F6EE), secondaryLighten = Color(0xFFB2FFF8), secondaryDarken = Color(0xFF204254),
    accent = Color(0xFFFF586B), background = Color(0xFF090E1B), surface = Color(0xFF121B2C),
    toplayer = Color(0xFF1C2A42), onBackground = Color(0xFFFFF5E1), onSurface = Color(0xFFFFF5E1),
    onSurfaceMuted = Color(0xFFA8BED3), red = Color(0xFFFF6176), green = Color(0xFF5AF3B4),
    blue = Color(0xFF58D9FF), gold = Color(0xFFFFBA5D), gray = Color(0xFF637B95),
    translucent = Color(0xDF101426)
)
internal val PopoShapes = Shapes(CutCornerShape(2.dp), CutCornerShape(4.dp), CutCornerShape(6.dp),
    CutCornerShape(topStart = 0.dp, topEnd = 8.dp, bottomEnd = 0.dp, bottomStart = 8.dp), CutCornerShape(10.dp))

private val arcadeType = FontFamily(Font(R.font.pixelify_sans))

// Leave server addresses, descriptions and tiny labels in the system font.
internal fun popoType(base: Typography) = base.copy(
    titleLarge = base.titleLarge.copy(fontFamily = arcadeType, fontWeight = FontWeight.Bold),
    titleMedium = base.titleMedium.copy(fontFamily = arcadeType, fontWeight = FontWeight.Bold, fontSize = 18.sp),
    titleSmall = base.titleSmall.copy(fontFamily = arcadeType, fontSize = 16.sp),
    labelLarge = base.labelLarge.copy(fontFamily = arcadeType, fontWeight = FontWeight.Bold, fontSize = 16.sp),
    labelMedium = base.labelMedium.copy(fontFamily = arcadeType, fontSize = 14.sp),
    labelSmall = base.labelSmall.copy(letterSpacing = 0.sp),
    headlineSmall = base.headlineSmall.copy(fontFamily = arcadeType, fontWeight = FontWeight.Bold),
    headlineMedium = base.headlineMedium.copy(fontFamily = arcadeType, fontWeight = FontWeight.Bold),
    displayMedium = base.displayMedium.copy(fontFamily = arcadeType, fontWeight = FontWeight.Bold)
)

@Composable
internal fun RommIcon(
    imageVector: ImageVector, contentDescription: String?, modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
) = Icon(if (RommTheme.isPopo) PopoIcons.themed(imageVector) else imageVector, contentDescription, modifier, tint)

/** A quiet circuit grid behind the content. The skyline shows through sparse pages. */
@Composable
internal fun PopoBackdrop(skyline: ImageBitmap = ImageBitmap.imageResource(R.drawable.popo_skyline)) {
    val c = PopoPalette
    Box(Modifier.fillMaxSize().drawWithCache {
        val step = 24.dp.roundToPx().toFloat()
        val grid = Path()
        var y = 0f
        while (y < size.height) { grid.moveTo(0f, y); grid.lineTo(size.width, y); y += step }
        var x = 0f
        while (x < size.width) { grid.moveTo(x, 0f); grid.lineTo(x, size.height); x += step }
        val brush = Brush.verticalGradient(listOf(Color(0xFF0F182B), c.background, Color(0xFF111328)))
        onDrawBehind {
            drawRect(brush)
            drawPath(grid, Color(0x0C6DBBE4), style = Stroke(1f))
        }
    }) {
        Image(skyline, null, filterQuality = FilterQuality.None,
            modifier = Modifier.fillMaxWidth().fillMaxHeight(.38f).align(Alignment.BottomCenter),
            contentScale = ContentScale.Crop, alignment = Alignment.BottomEnd, alpha = .115f)
    }
}

@Composable
internal fun PopoTopBar(
    title: String, modifier: Modifier, subtitle: String?, onBack: (() -> Unit)?,
    @DrawableRes artwork: Int?, setupStep: Int?,
    actions: @Composable RowScope.() -> Unit,
) {
    val c = PopoPalette
    val l = RommTheme.layout
    val compact = l.heightDp < 390 || WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    val district = artwork ?: when (setupStep) {
        0, 6 -> R.drawable.popo_skyline
        1 -> R.drawable.popo_terminal
        2 -> R.drawable.popo_roofs
        3 -> R.drawable.popo_metro
        4 -> R.drawable.popo_alley
        5 -> R.drawable.popo_sunset
        else -> R.drawable.popo_roofs
    }
    val hero = !compact && artwork != null
    val stop = when (artwork) {
        R.drawable.popo_alley -> 1
        R.drawable.popo_sunset -> 2
        R.drawable.popo_roofs -> 3
        R.drawable.popo_metro -> 4
        R.drawable.popo_terminal -> 5
        else -> 0
    }
    val actor = when (artwork) {
        R.drawable.popo_skyline -> if (l.twoPane) null else PopoActor.Popo
        R.drawable.popo_sunset -> PopoActor.Popo
        R.drawable.popo_alley -> PopoActor.Bar
        R.drawable.popo_terminal -> PopoActor.Doc
        else -> null
    }
    val height = when {
        compact && actor != null -> 56.dp
        compact -> 44.dp
        actor != null && l.heightDp >= 460 -> when {
            l.heightDp > 600 -> 138.dp
            l.widthDp >= 700 -> 112.dp
            else -> 100.dp
        }
        hero && !l.isShort -> if (l.heightDp > 620) 100.dp else 80.dp
        hero -> 66.dp
        l.isShort -> 48.dp
        else -> 66.dp
    }
    val line2 = subtitle?.takeUnless { compact || l.fontScale > 1.25f }
    Box(modifier.fillMaxWidth().height(height).background(c.background)) {
        // Anchor at the illuminated end. The title occupies the opposite end at any aspect ratio.
        Row(Modifier.fillMaxSize().padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                val barWidth = maxWidth
                val artWidth = height * (if (hero && district != R.drawable.popo_alley) 3.48f else 2.95f)
                if (artwork != null && l.widthDp >= 620 && l.fontScale <= 1.15f) TransitLine(stop, artWidth)
                Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().widthIn(max = artWidth).fillMaxWidth()) {
                    val shared = if (district == R.drawable.popo_skyline) LocalPopoTabAssets.current?.skyline else null
                    Image(shared ?: ImageBitmap.imageResource(district), null, filterQuality = FilterQuality.None,
                        modifier = Modifier.fillMaxSize(), alignment = if (district == R.drawable.popo_alley) Alignment.TopEnd else Alignment.CenterEnd, contentScale = ContentScale.Crop)
                    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
                        0f to c.background, .30f to c.background.copy(alpha=.86f),
                        .64f to c.background.copy(alpha=if (hero && l.widthDp >= 380) .06f else .52f),
                        1f to c.background.copy(alpha=if (hero) .04f else .32f))))
                }
                Row(Modifier.fillMaxSize().padding(start=if(onBack==null) 13.dp else 3.dp, end=6.dp, bottom=2.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    if (onBack != null) {
                        IconButton(onClick=onBack, modifier=Modifier.gamepadFocusIcon()) {
                            RommIcon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.action_back), tint=c.primaryLighten)
                        }
                    }
                    Column(Modifier.weight(1f).padding(end=4.dp)) {
                        if (hero && l.fontScale <= 1.15f && (height >= 74.dp || line2 == null)) {
                            Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                                Icon(PopoIcons.Paw, null, Modifier.size(13.dp), c.primaryLighten)
                                Text(stationNames[stop], fontFamily=FontFamily.Monospace, fontSize=10.sp, lineHeight=12.sp,
                                    fontWeight=FontWeight.Bold, letterSpacing=1.2.sp, color=c.primaryLighten, maxLines=1)
                            }
                        }
                        val fontSize = when { compact -> 18; hero && height>=74.dp -> 28; hero -> 24; else -> 20 }
                        Text(title, style = MaterialTheme.typography.titleLarge.copy(
                            fontSize=fontSize.sp, lineHeight=(fontSize+3).sp,
                            shadow=Shadow(c.background,Offset(2f,3f),2f)), color=c.primary,
                            maxLines=1, overflow=TextOverflow.Ellipsis)
                        if(line2 != null) Text(line2, color = c.onSurface, maxLines=1, overflow=TextOverflow.Ellipsis,
                            style=MaterialTheme.typography.bodySmall.copy(lineHeight=14.sp,
                            shadow=Shadow(c.background,Offset(1f,1f),2f)))
                    }
                    if (actor != null) {
                        val side = minOf(height - 2.dp, (barWidth * .32f).coerceAtLeast(40.dp))
                        val textWidth = (if (onBack == null) 210.dp else 240.dp) * l.fontScale.coerceAtLeast(1f)
                        PopoSprite(actor, Modifier.size(side))
                        Spacer(Modifier.width((barWidth - textWidth - side).coerceIn(0.dp, height * 1.28f)))
                    }
                }
            }
            // Measure actions first so the illustration never sits behind the controls.
            CompositionLocalProvider(LocalContentColor provides c.primaryLighten) {
                Row(Modifier.background(c.background.copy(alpha=.82f),MaterialTheme.shapes.small),
                    verticalAlignment=Alignment.CenterVertically, content=actions)
            }
        }
        if (setupStep == null) Canvas(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp)) {
            val u = 1.dp.toPx()
            drawRect(c.primaryLighten.copy(alpha=.46f), topLeft=Offset(0f,size.height-u), size=Size(size.width,u))
            val cut = size.width*.26f
            drawRect(c.primary, Offset(0f,size.height-2*u), Size(cut,2*u))
            repeat(3) { drawRect(c.primary, Offset(cut+(4+it*6)*u,size.height-2*u),Size(3*u,2*u)) }
            if (hero) repeat(5) { i ->
                repeat(4) { y -> drawRect(c.accent, Offset(size.width-(14+7*i+y)*u,y*u),Size(4*u,u)) }
            }
        }
    }
}

@Composable
internal fun rommActionShape() = if (RommTheme.isPopo) MaterialTheme.shapes.medium else ButtonDefaults.shape

@Composable
internal fun PopoSection(text: String, modifier: Modifier) {
    val c = PopoPalette
    Row(modifier.fillMaxWidth().padding(horizontal=RommTheme.layout.padding, vertical=8.dp),
        horizontalArrangement=Arrangement.spacedBy(8.dp), verticalAlignment=Alignment.CenterVertically) {
        Icon(PopoIcons.Bolt, null, Modifier.size(16.dp), c.primary)
        Text(text, style=MaterialTheme.typography.titleMedium, color=c.primary)
        Box(Modifier.weight(1f).height(1.dp).background(c.primary.copy(alpha=.38f)))
    }
}

internal fun Modifier.popoDivider() = drawBehind {
    drawLine(Color(0x2F7192B3), Offset(14.dp.toPx(),size.height-1), Offset(size.width-14.dp.toPx(),size.height-1))
}

@Composable
internal fun PopoEmptyIcon(icon: ImageVector) {
    val c = PopoPalette
    Box(Modifier.size(58.dp,46.dp).background(c.primaryDarken, PopoShapes.medium), contentAlignment=Alignment.Center) {
        RommIcon(icon,null,Modifier.size(32.dp),c.primaryLighten)
        Icon(PopoIcons.Paw,null,Modifier.align(Alignment.BottomEnd).size(16.dp).background(c.background,PopoShapes.extraSmall),c.primary)
    }
}

private val stationNames = listOf(
    "POPO // 2077", "POPO // AFTERLIFE", "POPO // STASH",
    "POPO // NETRUNNER", "POPO // N-CAT", "POPO // RIPPERDOC"
)

/** The six stops follow the order of the sections in the navigation rail. */
@Composable
private fun TransitLine(stop: Int, artWidth: Dp) {
    val c = PopoPalette
    Canvas(Modifier.fillMaxSize()) {
        val u = 1.dp.toPx()
        val left = 282.dp.toPx()
        val right = size.width - artWidth.toPx() - 24.dp.toPx()
        if (right - left < u * 140) return@Canvas
        val pitch = (right - left) / 5f
        val y = size.height * .55f
        val h = minOf(pitch * .32f, size.height * .18f)
        val route = Color(0xFF375976)
        val path = Path().apply {
            moveTo(left - 20*u,y)
            lineTo(left + pitch,y)
            lineTo(left + pitch + h,y - h)
            lineTo(left + pitch*3,y - h)
            lineTo(left + pitch*3 + h,y)
            lineTo(right + 22*u,y)
        }
        drawPath(path, route, style = Stroke(width = u*1.5f))
        repeat(6) { i ->
            val x = left + pitch*i
            val v = if (i == 2 || i == 3) y-h else y
            val ink = if (i == stop) c.primaryLighten else route
            drawRect(c.background,Offset(x-5*u,v-5*u),Size(10*u,10*u))
            drawRect(ink,Offset(x-3*u,v-3*u),Size(6*u,6*u))
            if (i == stop) {
                drawRect(ink,Offset(x-6*u,v-6*u),Size(12*u,12*u),style=Stroke(u))
                drawRect(c.accent,Offset(x-2*u,v+10*u),Size(4*u,2*u))
            }
        }
    }
}

@Composable
internal fun PopoSwitch(checked: Boolean) {
    val ink = if (checked) PopoPalette.primaryLighten else PopoPalette.onSurfaceMuted
    Box(
        Modifier.semantics {
            role = Role.Switch
            toggleableState = ToggleableState(checked)
        }.size(38.dp, 20.dp).background(ink.copy(alpha = .14f), PopoShapes.extraSmall)
            .border(1.dp, ink, PopoShapes.extraSmall).padding(4.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(Modifier.size(12.dp).background(ink))
    }
}
