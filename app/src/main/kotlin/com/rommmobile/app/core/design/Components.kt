package com.rommmobile.app.core.design

import com.rommmobile.app.core.input.remapKey
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.DisposableEffect
import android.view.Window
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.VideogameAsset
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import com.rommmobile.app.core.design.RommIcon as Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.rommmobile.app.R
import kotlinx.coroutines.delay
import com.rommmobile.app.core.input.GamepadBus
import com.rommmobile.app.core.input.LogicalButton
import com.rommmobile.app.core.input.LocalGamepad
import com.rommmobile.app.core.input.ModalScope
import com.rommmobile.app.core.input.rememberHasGamepad
import kotlin.math.roundToInt

/* ----------------------------- top bar ----------------------------- */

@Composable
fun RommTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    @androidx.annotation.DrawableRes district: Int? = null,
    setupStep: Int? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val layout = RommTheme.layout
    val colors = RommTheme.colors
    if (RommTheme.isPopo) {
        PopoTopBar(title, modifier, subtitle, onBack, district, setupStep, actions)
        return
    }
    Surface(color = colors.surface, modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.height(layout.topBarHeight).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack, modifier = Modifier.gamepadFocusIcon()) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.action_back))
                }
            } else {
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null && !layout.isShort) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        }
    }
}

/* ----------------------------- skeleton ----------------------------- */

@Composable
fun Skeleton(modifier: Modifier = Modifier, shape: Shape = MaterialTheme.shapes.medium) {
    val transition = rememberInfiniteTransition(label = "skeleton")
    val opacity = transition.animateFloat(
        initialValue = 0.35f, targetValue = 0.75f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "alpha",
    )
    // Keep the clipped layer used by Modifier.alpha, reading opacity only when the layer updates.
    Box(
        modifier.graphicsLayer {
            alpha = opacity.value
            clip = true
        }.clip(shape).background(RommTheme.colors.toplayer)
    )
}

/* ----------------------------- images ----------------------------- */

/**
 * Network failures retain the two spaced retries. A cached 404 or a decode failure
 * gets one shared repair instead. The initial request always uses the normal caches.
 */
@Composable
private fun rememberRetryingRequest(url: String, crossfadeMs: Int?): Pair<ImageRequest, (Throwable) -> Unit> {
    val context = LocalContext.current
    var attempt by remember(url) { mutableStateOf(CoverAttempt.INITIAL) }
    var pending by remember(url) { mutableStateOf<CoverAttempt?>(null) }
    val request = remember(context, url, attempt, crossfadeMs) {
        ImageRequest.Builder(context).data(url)
            .apply { if (crossfadeMs != null) crossfade(crossfadeMs) }
            .apply {
                if (attempt != CoverAttempt.INITIAL) memoryCacheKey("$url#retry${attempt.ordinal}")
                if (attempt == CoverAttempt.REPAIR) extras[repairCover] = true
            }
            .build()
    }
    pending?.let { next ->
        LaunchedEffect(url, next) {
            delay(if (attempt == CoverAttempt.INITIAL) 1500L else 3000L)
            attempt = next
            pending = null
        }
    }
    return request to { failure: Throwable ->
        if (pending == null) pending = attempt.next(failure)
    }
}

@Composable
fun CoverImage(
    url: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.medium,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val colors = RommTheme.colors
    val placeholder = remember(colors) { ColorPainter(colors.toplayer) }
    val fallback = rememberVectorPainter(Icons.Rounded.VideogameAsset)
    if (url == null) {
        Box(modifier.clip(shape).background(colors.toplayer), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.VideogameAsset, contentDescription = contentDescription, tint = colors.onSurfaceMuted, modifier = Modifier.size(28.dp))
        }
        return
    }
    val (request, retry) = rememberRetryingRequest(url, crossfadeMs = 120)
    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        modifier = modifier.clip(shape).background(colors.toplayer),
        placeholder = placeholder,
        error = fallback,
        fallback = fallback,
        contentScale = contentScale,
        onError = { retry(it.result.throwable) },
    )
}

@Composable
fun PlatformIcon(url: String?, size: Dp, modifier: Modifier = Modifier) {
    val fallback = rememberVectorPainter(Icons.Rounded.VideogameAsset)
    if (url == null) {
        Icon(Icons.Rounded.VideogameAsset, contentDescription = null, modifier = modifier.size(size))
        return
    }
    val (request, retry) = rememberRetryingRequest(url, crossfadeMs = null)
    AsyncImage(
        model = request,
        contentDescription = null,
        modifier = modifier.size(size),
        error = fallback,
        fallback = fallback,
        contentScale = ContentScale.Fit,
        onError = { retry(it.result.throwable) },
    )
}

/* ----------------------------- small bits ----------------------------- */

@Composable
fun StatusPill(text: String, container: Color, content: Color = Color.White, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.background(container, if (RommTheme.isPopo) MaterialTheme.shapes.extraSmall else PillShape).padding(horizontal = 7.dp, vertical = 2.dp),
        style = MaterialTheme.typography.labelSmall,
        color = if (RommTheme.isPopo && container.luminance() > 0.19f) RommTheme.colors.background else content,
        maxLines = 1,
    )
}

@Composable
fun Badge(text: String, modifier: Modifier = Modifier, container: Color = RommTheme.colors.translucent) {
    Text(
        text = text,
        modifier = modifier.background(container, if (RommTheme.isPopo) MaterialTheme.shapes.extraSmall else RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
        style = MaterialTheme.typography.labelSmall,
        color = Color.White,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
    )
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    if (RommTheme.isPopo) {
        PopoSection(text, modifier)
        return
    }
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        modifier = modifier.padding(horizontal = RommTheme.layout.padding, vertical = 6.dp),
    )
}

/* ----------------------------- list states ----------------------------- */

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        if (RommTheme.isPopo) PopoEmptyIcon(icon) else Icon(icon, contentDescription = null, tint = RommTheme.colors.onSurfaceMuted, modifier = Modifier.size(44.dp))
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (subtitle != null) {
            Spacer(Modifier.height(4.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = RommTheme.colors.onSurfaceMuted, textAlign = TextAlign.Center)
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            AutoFocusButton(actionLabel, onAction)
        }
    }
}

@Composable
fun ErrorState(message: String, modifier: Modifier = Modifier, onRetry: (() -> Unit)? = null) {
    Column(modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Rounded.CloudOff, contentDescription = null, tint = RommTheme.colors.red, modifier = Modifier.size(44.dp))
        Spacer(Modifier.height(12.dp))
        Text(message, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        if (onRetry != null) {
            Spacer(Modifier.height(16.dp))
            AutoFocusButton(stringResource(R.string.action_retry), onRetry)
        }
    }
}

/** Button that takes focus when it appears: "Retry" must be one press away on a gamepad. */
@Composable
fun AutoFocusButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val fr = remember { FocusRequester() }
    // Asking once fails silently while the node is still being placed; a few spaced requests
    // cost nothing and re-requesting on an already-focused node is a no-op.
    LaunchedEffect(Unit) { repeat(6) { runCatching { fr.requestFocus() }; delay(40) } }
    Button(onClick = onClick, shape = rommActionShape(), modifier = modifier.focusRequester(fr).gamepadFocusRing(rommActionShape())) { Text(label) }
}

@Composable
fun OfflineBanner(visible: Boolean, modifier: Modifier = Modifier, onRetry: (() -> Unit)? = null) {
    AnimatedVisibility(visible, modifier = modifier, enter = expandVertically(), exit = shrinkVertically()) {
        // Tappable on purpose: the banner used to be the only place that said we were offline and
        // the only place with no way to say otherwise, so it stayed up for the whole session.
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (onRetry != null) Modifier.gamepadFocusRow(RectangleShape).clickable(onClick = onRetry) else Modifier)
                .background(RommTheme.colors.toplayer)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.CloudOff, contentDescription = null, tint = RommTheme.colors.accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.offline_banner), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            if (onRetry != null) {
                Text(stringResource(R.string.action_retry), style = MaterialTheme.typography.labelMedium, color = RommTheme.colors.primaryLighten)
            }
        }
    }
}

/* ----------------------------- settings rows ----------------------------- */

@Composable
fun SettingRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = RommTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .then(if (RommTheme.isPopo) Modifier.popoDivider() else Modifier)
            .gamepadFocusRow(MaterialTheme.shapes.medium)
            .clip(MaterialTheme.shapes.medium)
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .alpha(if (enabled) 1f else 0.5f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceMuted)
        }
        if (trailing != null) { Spacer(Modifier.width(12.dp)); trailing() }
    }
}

@Composable
fun SwitchRow(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, subtitle: String? = null, enabled: Boolean = true) {
    SettingRow(title = title, subtitle = subtitle, onClick = { onCheckedChange(!checked) }, enabled = enabled, modifier = modifier) {
        if (RommTheme.isPopo) PopoSwitch(checked)
        else Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/* ----------------------------- dialogs ----------------------------- */

/**
 * Focus lands on the requested button. B (BACK) dismisses. Global gamepad shortcuts are muted
 * while it is on screen thanks to [ModalScope].
 */
@Composable
fun RommDialog(
    onDismissRequest: () -> Unit,
    title: String,
    confirmText: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    dismissText: String? = stringResource(R.string.action_cancel),
    destructive: Boolean = false,
    focusConfirm: Boolean = !destructive,
    content: @Composable () -> Unit,
) {
    ModalScope()
    val confirmFr = remember { FocusRequester() }
    val dismissFr = remember { FocusRequester() }
    val initial = when {
        focusConfirm -> confirmFr
        dismissText != null -> dismissFr
        else -> null
    }
    var focusInside by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier.onFocusChanged { focusInside = it.hasFocus }.focusGroup(),
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = RommTheme.colors.toplayer,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            DialogPadRemap(onBack = onDismissRequest)
            // Read the dialog's own input mode and window focus. The activity behind it
            // can still be in touch mode when a handheld returns from a system picker.
            if (initial != null) {
                val input = LocalInputModeManager.current
                val windowFocused = LocalWindowInfo.current.isWindowFocused
                val hasPad by rememberHasGamepad()
                val touch = input.inputMode == InputMode.Touch
                var placed by remember(initial) { mutableStateOf(false) }
                LaunchedEffect(initial, windowFocused, hasPad, touch) {
                    if (!windowFocused) return@LaunchedEffect
                    if (touch && hasPad) input.requestInputMode(InputMode.Keyboard)
                    withFrameNanos { }
                    // A nested editor can hand focus to its next field. Leave it there.
                    if (!placed || !focusInside) placed = initial.requestFocus(FocusDirection.Enter)
                }
            }
            content()
        },
        confirmButton = {
            if (destructive) {
                TextButton(onClick = onConfirm, shape = rommActionShape(), modifier = Modifier.focusRequester(confirmFr).gamepadFocusRing(rommActionShape())) {
                    Text(confirmText, color = RommTheme.colors.red)
                }
            } else {
                Button(onClick = onConfirm, shape = rommActionShape(), modifier = Modifier.focusRequester(confirmFr).gamepadFocusRing(rommActionShape())) { Text(confirmText) }
            }
        },
        dismissButton = if (dismissText != null) {
            { TextButton(onClick = onDismissRequest, shape = rommActionShape(), modifier = Modifier.focusRequester(dismissFr).gamepadFocusRing(rommActionShape())) { Text(dismissText) } }
        } else null,
        properties = DialogProperties(usePlatformDefaultWidth = RommTheme.layout.widthDp >= 480),
    )
}

/**
 * A dialog is its own window with its own key dispatch, which the Activity never sees: without
 * this, a remapped pad would keep the raw layout inside every dialog (B confirming, A closing).
 * Wraps the dialog window's callback with the same translation the Activity applies.
 */
@Composable
internal fun DialogPadRemap(onBack: () -> Unit) {
    val bus = LocalGamepad.current
    val view = LocalView.current
    val back by rememberUpdatedState(onBack)
    DisposableEffect(view, bus) {
        val window = (view.parent as? DialogWindowProvider)?.window
        val original = window?.callback
        if (window != null && original != null) {
            window.callback = object : Window.Callback by original {
                override fun dispatchKeyEvent(event: KeyEvent): Boolean =
                    bus.remapKey(event, dispatch = { original.dispatchKeyEvent(it) }, onBack = { back() })
            }
        }
        onDispose { if (window != null && original != null && window.callback !== original) window.callback = original }
    }
}

/* ----------------------------- key hints ----------------------------- */

/**
 * Face and menu buttons carry a pixel-art sprite from the pad pack (16 px cell, idle and pressed
 * faces, recoloured onto the app palette); the shoulder and stick buttons have no sprite and fall
 * back to a drawn disc with the label.
 */
enum class PadButton(val glyph: String, val sprite: Int? = null, val spritePressed: Int? = null) {
    A("A", R.drawable.pad_south, R.drawable.pad_south_p),
    B("B", R.drawable.pad_east, R.drawable.pad_east_p),
    X("X", R.drawable.pad_west, R.drawable.pad_west_p),
    Y("Y", R.drawable.pad_north, R.drawable.pad_north_p),
    L1("L1"), R1("R1"), L2("L2"), R2("R2"), L3("L3"), R3("R3"),
    START("≡", R.drawable.pad_start, R.drawable.pad_start_p),
    SELECT("⧉", R.drawable.pad_select, R.drawable.pad_select_p);

    companion object {
        /** The drawn face of a printed button; the d-pad has none. */
        fun of(button: LogicalButton): PadButton? = when (button) {
            LogicalButton.A -> A
            LogicalButton.B -> B
            LogicalButton.X -> X
            LogicalButton.Y -> Y
            LogicalButton.L1 -> L1
            LogicalButton.R1 -> R1
            LogicalButton.L2 -> L2
            LogicalButton.R2 -> R2
            LogicalButton.START -> START
            LogicalButton.SELECT -> SELECT
            LogicalButton.UP, LogicalButton.DOWN, LogicalButton.LEFT, LogicalButton.RIGHT -> null
        }
    }
}

/** Which drawn button a physical key lights up, through the user's map; the sticks are raw. */
fun GamepadBus.padButtonFor(code: Int): PadButton? = when (val logical = logicalFor(code)) {
    null -> when (code) {
        KeyEvent.KEYCODE_BUTTON_THUMBL -> PadButton.L3
        KeyEvent.KEYCODE_BUTTON_THUMBR -> PadButton.R3
        else -> null
    }
    else -> PadButton.of(logical)
}

/** True while the physical key behind [button] is held down. */
@Composable
private fun isHeld(button: PadButton): Boolean {
    val bus = LocalGamepad.current
    val held by bus.held.collectAsState()
    return held.any { bus.padButtonFor(it) == button }
}

/**
 * The sprite, drawn pixel-exact: a whole multiple of the 16 px cell nearest to [size], sampled
 * nearest-neighbour, so the art never smears into a blurry disc at 2.6x density.
 */
@Composable
private fun PadSprite(button: PadButton, pressed: Boolean, size: Dp, modifier: Modifier = Modifier) {
    val id = (if (pressed) button.spritePressed else button.sprite) ?: return
    val bitmap = ImageBitmap.imageResource(id)
    // Every sprite is sized off the SAME 48-or-so pixel target, chosen once from the 16 px face
    // cell, and then each file takes the whole multiple of its own cell nearest that target. The
    // face buttons fill their 16 px cell while the Start/Select arrows are 12 px discs (cropped
    // files), and rounding each from the requested dp independently split them: at the Retroid
    // density of 2.0, 20 dp is 40 px, which is 3x16 = 48 for a letter but 3x12 = 36 for an arrow.
    // Anchoring on the face size gives 48 / 12 = 4x, and the arrows land on the same 48 px.
    val density = LocalDensity.current
    val exact = with(density) {
        val faceScale = (size.toPx() / 16f).roundToInt().coerceAtLeast(1)
        val target = 16 * faceScale
        val scale = (target.toFloat() / bitmap.width).roundToInt().coerceAtLeast(1)
        (bitmap.width * scale).toDp()
    }
    // The bitmap overload: it is the one that accepts a filter quality, and None is the whole
    // point - the painter overload would resample the art with a smoothing filter.
    Image(
        bitmap = bitmap,
        contentDescription = null,
        modifier = modifier.size(exact),
        filterQuality = FilterQuality.None,
    )
}

/**
 * The bare button glyph, for placing inside a control ("Next (A)"). Consoles put the glyph on
 * the action itself so the mapping is readable without a separate legend.
 */
@Composable
fun PadGlyph(button: PadButton, modifier: Modifier = Modifier, size: Dp = 18.dp) {
    if (button.sprite != null) {
        PadSprite(button, pressed = isHeld(button), size = size, modifier = modifier)
        return
    }
    val colors = RommTheme.colors
    val bg = when (button) {
        PadButton.A -> colors.green
        PadButton.B -> colors.red
        PadButton.X -> colors.blue
        PadButton.Y -> colors.gold
        else -> colors.gray
    }
    Box(modifier.size(size).background(bg, CircleShape), contentAlignment = Alignment.Center) {
        Text(
            button.glyph,
            fontSize = (size.value * 0.6f).sp,
            lineHeight = (size.value * 0.6f).sp,
            fontWeight = FontWeight.Bold,
            color = if (button == PadButton.Y) Color.Black else Color.White,
            maxLines = 1,
        )
    }
}

@Composable
fun KeyHint(button: PadButton, label: String, modifier: Modifier = Modifier) {
    val colors = RommTheme.colors
    if (button.sprite != null) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            PadSprite(button, pressed = isHeld(button), size = 20.dp)
            Spacer(Modifier.width(5.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceMuted, maxLines = 1)
        }
        return
    }
    val bg = when (button) {
        PadButton.A -> colors.green
        PadButton.B -> colors.red
        PadButton.X -> colors.blue
        PadButton.Y -> colors.gold
        else -> colors.gray
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(if (button.glyph.length > 1) 22.dp else 18.dp).background(bg, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(button.glyph, fontSize = if (button.glyph.length > 1) 9.sp else 11.sp, fontWeight = FontWeight.Bold, color = if (button == PadButton.Y) Color.Black else Color.White, maxLines = 1)
        }
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceMuted, maxLines = 1)
    }
}

@Composable
fun KeyHintBar(hints: List<Pair<PadButton, String>>, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().background(RommTheme.colors.background).padding(horizontal = 10.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        hints.forEach { (b, l) -> KeyHint(b, l) }
    }
}
