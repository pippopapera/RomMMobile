package com.rommmobile.app.feature.onboarding

import com.rommmobile.app.feature.controls.MappingRow
import com.rommmobile.app.feature.controls.CaptureSession
import com.rommmobile.app.feature.controls.ButtonCaptureOverlay
import com.rommmobile.app.core.input.LogicalButton
import com.rommmobile.app.core.input.ButtonMap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import com.rommmobile.app.core.design.RommIcon as Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.rommmobile.app.R
import com.rommmobile.app.BuildConfig
import com.rommmobile.app.core.design.PadButton
import com.rommmobile.app.core.design.PadGlyph
import com.rommmobile.app.core.design.QrImage
import com.rommmobile.app.core.input.rememberHasGamepad
import com.rommmobile.app.core.input.LocalGamepad
import androidx.compose.runtime.withFrameNanos
import com.rommmobile.app.core.design.PillShape
import com.rommmobile.app.core.design.RommTheme
import com.rommmobile.app.core.design.PopoActor
import com.rommmobile.app.core.design.PopoSprite
import com.rommmobile.app.core.design.PopoIcons
import com.rommmobile.app.core.design.RommTopBar
import com.rommmobile.app.core.design.SwitchRow
import com.rommmobile.app.core.design.RommDialog
import com.rommmobile.app.core.design.SettingRow
import com.rommmobile.app.core.design.gamepadFocus
import com.rommmobile.app.core.design.gamepadFocusRing
import com.rommmobile.app.core.design.gamepadFocusRow
import com.rommmobile.app.feature.search.DeckField
import com.rommmobile.app.core.input.rightStickScroll
import com.rommmobile.app.core.storage.StorageLocations
import com.rommmobile.app.data.prefs.Launcher
import com.rommmobile.app.data.repo.Session
import com.rommmobile.app.feature.settings.MappingEditDialog
import com.rommmobile.app.feature.settings.MappingRow
import com.rommmobile.app.feature.settings.MappingStatus

@Composable
fun launcherLabel(l: Launcher): String = when (l) {
    Launcher.ESDE -> "ES-DE"
    Launcher.COCOON -> "Cocoon"
    Launcher.DAIJISHO -> "Daijishō"
    Launcher.BEACON -> "Beacon"
    Launcher.IISU -> "iiSU"
    Launcher.PEGASUS -> "Pegasus"
    Launcher.CUSTOM -> stringResource(R.string.launcher_custom)
}

fun launcherDescRes(l: Launcher): Int = when (l) {
    Launcher.ESDE -> R.string.launcher_esde_desc
    Launcher.COCOON -> R.string.launcher_cocoon_desc
    Launcher.DAIJISHO -> R.string.launcher_daijisho_desc
    Launcher.BEACON -> R.string.launcher_beacon_desc
    Launcher.IISU -> R.string.launcher_iisu_desc
    Launcher.PEGASUS -> R.string.launcher_pegasus_desc
    Launcher.CUSTOM -> R.string.launcher_custom_desc
}

// Controls first: every later step is navigated with the buttons this one names, and a pad whose
// A and B are the other way round would otherwise back out of the sign-in it was confirming.
private const val STEP_CONTROLS = 0
internal const val STEP_SERVER = 1
private const val STEP_AUTH = 2
private const val STEP_LAUNCHER = 3
private const val STEP_STORAGE = 4
private const val STEP_FILENAMES = 5
private const val STEP_SUMMARY = 6
private val STEP_TITLES = listOf(
    R.string.ob_step_controls, R.string.ob_step_server, R.string.ob_step_auth, R.string.ob_step_launcher,
    R.string.ob_step_storage, R.string.ob_step_filenames, R.string.ob_step_summary,
)

private fun guideHint(state: OnboardingState, session: Session, hasPad: Boolean): Int = when (state.step) {
    STEP_CONTROLS -> when {
        !hasPad -> R.string.popo_ob_controls_touch
        state.buttonMapRecorded -> R.string.popo_ob_controls_ok
        state.controlsPrompted -> R.string.popo_ob_controls_later
        else -> R.string.popo_ob_controls_pad
    }
    STEP_SERVER -> when (state.probe) {
        is ProbeState.Ok -> R.string.popo_ob_server_ok
        is ProbeState.Error -> R.string.popo_ob_server_error
        else -> R.string.popo_ob_server
    }
    STEP_AUTH -> when {
        session is Session.LoggedIn -> R.string.popo_ob_auth_ok
        state.auth is AuthUiState.Error -> R.string.popo_ob_auth_error
        state.authMethod == AuthMethod.DEVICE && state.device.error != null -> R.string.popo_ob_auth_error
        state.authMethod == AuthMethod.DEVICE -> R.string.popo_ob_auth_device
        state.authMethod == AuthMethod.PASSWORD -> R.string.popo_ob_auth_password
        else -> R.string.popo_ob_auth_token
    }
    STEP_LAUNCHER -> R.string.popo_ob_launcher
    STEP_STORAGE -> when (state.rootWritable) {
        true -> R.string.popo_ob_storage_ok
        false -> R.string.popo_ob_storage_error
        null -> R.string.popo_ob_storage
    }
    STEP_FILENAMES -> R.string.popo_ob_names
    else -> if (state.summaryBusy) R.string.popo_ob_summary_scanning else R.string.popo_ob_summary
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(onCheckUpdates: () -> Unit, onDone: () -> Unit) {
    val vm: OnboardingViewModel = hiltViewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    val session by vm.session.collectAsStateWithLifecycle()
    val layout = RommTheme.layout
    val colors = RommTheme.colors
    val hasGamepad by rememberHasGamepad()
    // The button recorder. Owned here rather than by the Controls step so its scrim covers Next
    // and Back as well; the step only asks for it.
    var capture by remember { mutableStateOf<CaptureSession?>(null) }
    val popo = RommTheme.isPopo
    val needsMap = state.step == STEP_CONTROLS && state.loaded && hasGamepad &&
        !state.buttonMapRecorded && !state.controlsPrompted
    val recordFocus = remember { FocusRequester() }
    val requiredFocus = remember { FocusRequester() }
    fun record() {
        vm.markControlsPrompted()
        capture = CaptureSession(CaptureSession.FULL_ORDER, ButtonMap.EMPTY, refuseDuplicates = true)
    }
    // Standard themes start directly at D-pad Up. Popo welcomes the player first and focuses
    // the same recorder's button. The normal confirm and back bindings stay untouched.
    LaunchedEffect(popo, needsMap) {
        if (needsMap && !popo) record()
    }

    BackHandler(enabled = state.step > 0) { vm.goTo(state.step - 1) }
    LaunchedEffect(state.step) { if (state.step == STEP_SUMMARY) vm.buildSummary() }

    val canNext = when (state.step) {
        STEP_CONTROLS -> true
        STEP_SERVER -> state.probe is ProbeState.Ok
        STEP_AUTH -> session is Session.LoggedIn
        STEP_LAUNCHER -> true
        // A folder alone is not enough: a root kept from an earlier setup shows up as "not
        // writable" once All files access is missing, and Next used to sail past it.
        STEP_STORAGE -> state.root != null && state.rootWritable == true
        else -> true
    }

    var guideEnabled by rememberSaveable { mutableStateOf(true) }
    var awaitingPermission by remember(state.step) { mutableStateOf(false) }
    val pad = LocalGamepad.current
    val inputMode = LocalInputModeManager.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val touch = inputMode.inputMode == InputMode.Touch
    val nextFr = remember { FocusRequester() }
    // Choosing an option with the pad commits it. A second press goes forward.
    // Touch mode is handled by the window-aware effect below.
    fun optionSelected() {
        if (hasGamepad && !touch && windowFocused) nextFr.requestFocus()
    }
    // A direction deliberately chosen on this page takes priority over a late probe result.
    // A new step, touch or return from a dialog/picker starts a fresh focus decision.
    // Login removes the password/token form and its selected Sign In button entirely.
    // Its old D-pad navigation must not strand the cursor on Back.
    var navigated by remember(state.step, windowFocused, capture == null, session is Session.LoggedIn) {
        mutableStateOf(false)
    }
    // NavHost already consumes the system bars and keyboard. Measure the actual space left
    // inside it, including on handhelds rotated while the wizard is running.
    BoxWithConstraints(Modifier.fillMaxSize().onPreviewKeyEvent {
        val event = it.nativeKeyEvent
        if (event.action == android.view.KeyEvent.ACTION_DOWN &&
            event.keyCode in android.view.KeyEvent.KEYCODE_DPAD_UP..android.view.KeyEvent.KEYCODE_DPAD_RIGHT) {
            navigated = true
        }
        false
    }) {
        val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        val ime = popo && imeVisible
        val compactServer = state.step == STEP_SERVER && imeVisible && maxHeight < 300.dp
        val short = maxHeight < 460.dp || maxWidth < 350.dp
        val tinyIme = (ime && maxHeight < 220.dp) ||
            (imeVisible && maxHeight < 170.dp && (state.step == STEP_SERVER || state.step == STEP_AUTH))
        // Size the guide only after insets and the keyboard are consumed. A short,
        // wide screen needs a side column to keep the QR and both actions visible.
        val optimized = popo && !ime && layout.fontScale <= 1.15f
        val snug = maxWidth >= 420.dp && maxHeight < 344.dp && layout.fontScale <= 1.05f
        val wide = optimized && maxHeight >= 264.dp &&
            (snug || maxWidth >= 566.dp && maxWidth >= maxHeight * 1.25f)
        val joined = optimized && !wide && maxWidth >= 365.dp && maxHeight >= 278.dp
        val inlineGuide = !optimized && maxWidth >= 640.dp && maxHeight < 500.dp
        val roomForGuide = popo && (!ime || maxHeight >= 390.dp) && maxWidth >= 294.dp &&
            maxHeight >= (if (inlineGuide) 248.dp else if(wide || joined) 250.dp else 304.dp) &&
            layout.fontScale <= (if (short) 1.15f else 1.4f)
        val guided = roomForGuide && guideEnabled
        val columnGuide = guided && wide
        val shared = guided && joined
        val panel = if (snug) 174.dp else (maxWidth * .30f).coerceIn(192.dp, 304.dp)
        val tall = shared && maxHeight >= maxWidth * 1.3f && layout.fontScale <= 1.05f
        val actor = if (tall) (maxWidth - 250.dp).coerceIn(100.dp, 160.dp)
            else if (columnGuide) (maxHeight * .40f).coerceIn(106.dp, 218.dp)
            else (maxHeight * .29f).coerceIn(82.dp, (maxWidth * .27f).coerceIn(82.dp, 156.dp))
        val scale = LocalDensity.current
        val target = with(scale) { actor.toPx() }
        // Prefer an integral scale for a 128 px cel when it fits the available space.
        val multiple = kotlin.math.round(target / 128f).coerceAtLeast(1f) * 128f
        val portrait = if (kotlin.math.abs(multiple - target) < target * .085f)
            with(scale) { multiple.toDp() } else actor
        val tightNames = (shared || columnGuide) && maxHeight < 424.dp && maxWidth < 630.dp
        val hint = when {
            state.step == STEP_STORAGE && awaitingPermission -> R.string.popo_ob_permission
            state.step == STEP_FILENAMES && tightNames ->
                if (state.preserveRomNames) R.string.rom_names_original_hint else R.string.rom_names_title_hint
            else -> guideHint(state, session, hasGamepad)
        }
        val side = when {
            state.step == STEP_CONTROLS && maxHeight >= 400.dp && maxWidth >= 400.dp -> 120.dp
            short -> 80.dp
            maxWidth < 400.dp -> 104.dp
            else -> 128.dp
        }
        val stepLabel = stringResource(R.string.ob_step_n, state.step + 1, STEP_TITLES.size)
        Column(Modifier.fillMaxSize()) {
            if (!tinyIme && !compactServer) {
                RommTopBar(
                    title = stringResource(STEP_TITLES[state.step]),
                    subtitle = stepLabel,
                    setupStep = state.step,
                    onBack = if (state.step > 0) ({ vm.goTo(state.step - 1) }) else null,
                ) {
                    if (roomForGuide) PopoGuideToggle(guideEnabled) { guideEnabled = it }
                }
                if (popo) PopoStepMeter(state.step, STEP_TITLES.size)
                else LinearProgressIndicator(progress = { (state.step + 1) / STEP_TITLES.size.toFloat() }, modifier = Modifier.fillMaxWidth().height(2.dp), color = colors.primary, trackColor = colors.surface, drawStopIndicator = {})
            }
            val navigation: @Composable RowScope.() -> Unit = {
                if (state.step > 0) {
                    TextButton(
                        onClick = { vm.goTo(state.step - 1) },
                        contentPadding = PaddingValues(horizontal = if (columnGuide && snug) 5.dp else if (popo) 8.dp else 14.dp, vertical = 6.dp),
                        shape = stepButtonShape(),
                        modifier = Modifier.heightIn(min = 38.dp).gamepadFocusRing(stepButtonShape()),
                    ) {
                        if (hasGamepad) { PadGlyph(PadButton.B); Spacer(Modifier.width(6.dp)) }
                        Text(stringResource(R.string.action_back))
                    }
                    Spacer(Modifier.width(8.dp))
                }
                var nextFocused by remember { mutableStateOf(false) }
                val initial = when {
                    popo && needsMap -> recordFocus
                    canNext -> nextFr
                    state.step == STEP_STORAGE || (state.step == STEP_SERVER && state.loaded) -> requiredFocus
                    else -> null
                }
                // A already becomes DPAD_CENTER via the user's map. Repair focus instead of
                // dispatching a second click. Touch mode prevents Button from taking focus.
                LaunchedEffect(state.step, initial, awaitingPermission, hasGamepad, touch, windowFocused, capture == null, imeVisible) {
                    if (touch) navigated = false
                    if (initial == null || !windowFocused || capture != null || navigated || (!popo && imeVisible)) return@LaunchedEffect
                    if (touch && !hasGamepad) return@LaunchedEffect
                    if (touch) inputMode.requestInputMode(InputMode.Keyboard)
                    // Closing a field restores its own focus. Let that finish before handing
                    // the controller to Next, including when the server is already valid.
                    withFrameNanos { }
                    if (!navigated && pad.modalDepth == 0 && !pad.capturing) initial.requestFocus()
                }
                Button(
                    onClick = {
                        when (state.step) {
                            STEP_SERVER -> vm.confirmServer { vm.goTo(STEP_AUTH) }
                            STEP_SUMMARY -> vm.finish(onDone)
                            else -> vm.goTo(state.step + 1)
                        }
                    },
                    enabled = canNext,
                    colors = if (popo && needsMap) ButtonDefaults.buttonColors(
                        containerColor = colors.toplayer, contentColor = colors.onSurface,
                    ) else ButtonDefaults.buttonColors(),
                    // Trimmed from the Material default: at this size the pill is still an easy target
                    // and it leaves room for the pop when the pad lands on it.
                    contentPadding = PaddingValues(horizontal = if (columnGuide && snug) 8.dp else if (popo) 12.dp else 18.dp, vertical = 6.dp),
                    shape = stepButtonShape(),
                    modifier = Modifier.heightIn(min = 38.dp).focusRequester(nextFr)
                        .onFocusChanged { nextFocused = it.isFocused }.gamepadFocusRing(stepButtonShape()),
                ) {
                    Text(stringResource(if (state.step == STEP_SUMMARY) R.string.action_finish else R.string.action_next))
                    if (hasGamepad && nextFocused && canNext && windowFocused && capture == null) {
                        Spacer(Modifier.width(6.dp))
                        PadGlyph(PadButton.A)
                    } else if (popo) {
                        Spacer(Modifier.width(6.dp))
                        Icon(if (state.step == STEP_SUMMARY) PopoIcons.Check else PopoIcons.Right, null, Modifier.size(18.dp))
                    } else if (hasGamepad) Spacer(Modifier.width(24.dp))
                }
            }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                if (columnGuide) {
                    PopoSideGuide(hint, portrait, Modifier.width(panel).fillMaxHeight(), snug)
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (state.step) {
                            STEP_CONTROLS -> ControlsStep(state, onCheckUpdates, guided, hasGamepad, recordFocus) { record() }
                            STEP_SERVER -> if (state.loaded) ServerStep(state, vm::onServerInput, vm::setAdvanced, requiredFocus, guided || ime || compactServer, compactServer)
                            STEP_AUTH -> AuthStep(state, session, vm, guided || ime)
                            STEP_LAUNCHER -> LauncherStep(state.launcher) {
                                vm.setLauncher(it)
                                optionSelected()
                            }
                            STEP_STORAGE -> StorageStep(state, vm, guided, requiredFocus) { awaitingPermission = it }
                            STEP_FILENAMES -> FileNamesStep(state.preserveRomNames, tightNames) {
                                vm.setPreserveRomNames(it)
                                optionSelected()
                            }
                            else -> SummaryStep(state, vm)
                        }
                    }
                    if (shared) {
                        Row(Modifier.fillMaxWidth().padding(start=4.dp, end=12.dp, bottom=8.dp),
                            verticalAlignment=Alignment.CenterVertically) {
                            PopoSprite(PopoActor.Johnny, Modifier.size(portrait))
                            Column(Modifier.weight(1f), horizontalAlignment=Alignment.End) {
                                PopoHint(hint, true, Modifier.fillMaxWidth())
                                Spacer(Modifier.height(8.dp))
                                Row(verticalAlignment = Alignment.CenterVertically, content = navigation)
                            }
                        }
                    } else {
                        if (guided && !inlineGuide && !columnGuide)
                            PopoGuide(hint, side, short, Modifier.fillMaxWidth())
                        val bar = when {
                            guided && inlineGuide -> Modifier.padding(end = 16.dp, bottom = 4.dp)
                            columnGuide -> Modifier.padding(start=6.dp,end=if(snug) 10.dp else 18.dp,top=6.dp,bottom=if(snug) 8.dp else 12.dp)
                            popo -> Modifier.background(colors.surface).padding(horizontal = 12.dp, vertical = 8.dp)
                            else -> Modifier.background(colors.surface).padding(horizontal=layout.padding+14.dp,vertical=10.dp)
                        }
                        if (!tinyIme) Row(Modifier.fillMaxWidth().then(bar),
                            horizontalArrangement=Arrangement.End, verticalAlignment=Alignment.CenterVertically) {
                            if (guided && inlineGuide) PopoGuide(hint, 80.dp, true, Modifier.weight(1f))
                            navigation()
                        }
                    }
                }
            }
        }
        capture?.let { session ->
            ButtonCaptureOverlay(
                session = session,
                onFinished = { vm.setButtonMap(it); capture = null },
                onCancel = { capture = null },
            )
        }
    }
}

@Composable
internal fun stepButtonShape() = if (RommTheme.isPopo) MaterialTheme.shapes.small else PillShape

/** Re-authentication after an expired session: the auth step alone. */
@Composable
fun LoginScreen(onDone: () -> Unit) {
    val vm: OnboardingViewModel = hiltViewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    val session by vm.session.collectAsStateWithLifecycle()
    LaunchedEffect(session) { if (session is Session.LoggedIn) onDone() }
    Column(Modifier.fillMaxSize()) {
        RommTopBar(title = stringResource(R.string.ob_step_auth), subtitle = stringResource(R.string.login_expired))
        Box(Modifier.weight(1f)) { AuthStep(state, session, vm) }
    }
}

/* ---------------------------------- step 2 ---------------------------------- */

@Composable
private fun ServerStep(
    state: OnboardingState,
    onInput: (String) -> Unit,
    onAdvanced: (String, String, Boolean) -> Unit,
    fr: FocusRequester,
    guided: Boolean,
    compact: Boolean,
) {
    val colors = RommTheme.colors
    val layout = RommTheme.layout
    var advanced by remember { mutableStateOf(false) }
    // Keep rapid edits in order even when two keys arrive before the next VM emission.
    var address by remember(state.serverInput) { mutableStateOf(state.serverInput) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(if (compact) layout.padding else layout.padding * 2), verticalArrangement = if (RommTheme.isPopo) Arrangement.Center else Arrangement.Top) {
        if (!guided) {
            Text(stringResource(R.string.ob_server_body), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(16.dp))
        }
        DeckField(
            value = address,
            onValueChange = { text ->
                // A pasted full URL replaces the prefilled scheme.
                val next = if (text.startsWith("http://http://", true) || text.startsWith("http://https://", true)) {
                    text.drop("http://".length)
                } else text
                if (address != next) {
                    address = next
                    onInput(next)
                }
            },
            title = stringResource(R.string.ob_server_label),
            leadingIcon = if (RommTheme.isPopo) {
                { Icon(PopoIcons.Server, null, modifier = Modifier.padding(start = 10.dp), tint = colors.primaryLighten) }
            } else null,
            placeholder = "http://192.168.50.11:8080",
            address = true,
            editorStatus = if (RommTheme.isPopo) null else ({ ServerStatus(state.probe, compact = true) }),
            modifier = Modifier.widthIn(max = if (RommTheme.isPopo) 520.dp else Dp.Infinity).fillMaxWidth().focusRequester(fr),
        )
        Spacer(Modifier.height(12.dp))
        if (!guided || state.probe !is ProbeState.Idle) ServerStatus(state.probe)
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = { advanced = true }, shape = stepButtonShape(), modifier = Modifier.gamepadFocusRing(stepButtonShape())) {
            Text(stringResource(R.string.ob_server_advanced))
        }
        if (state.cfClientId.isNotBlank() || state.allowInsecureRemote) {
            Text(
                listOfNotNull(
                    state.cfClientId.takeIf { it.isNotBlank() }?.let { "Cloudflare Access" },
                    stringResource(R.string.settings_allow_insecure).takeIf { state.allowInsecureRemote },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted,
            )
        }
    }
    if (advanced) {
        AdvancedServerDialog(state, onDismiss = { advanced = false }) { id, secret, insecure ->
            onAdvanced(id, secret, insecure); advanced = false
        }
    }
}

/** Keep the probe visible even when the editor covers the original field. */
@Composable
private fun ServerStatus(probe: ProbeState, compact: Boolean = false) {
    val colors = RommTheme.colors
    val message = when (probe) {
        ProbeState.Idle -> stringResource(R.string.ob_server_idle)
        ProbeState.Probing -> stringResource(R.string.ob_server_probing)
        is ProbeState.Ok -> stringResource(R.string.ob_server_ok, probe.version ?: "?", probe.url)
        is ProbeState.Error -> probe.message
    }
    val size = if (compact) 15.dp else 22.dp
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp)) {
        when (probe) {
            ProbeState.Idle -> Unit
            ProbeState.Probing -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            is ProbeState.Ok -> Icon(Icons.Rounded.CheckCircle, null, Modifier.size(size), tint = colors.green)
            is ProbeState.Error -> Icon(Icons.Rounded.Error, null, Modifier.size(size), tint = colors.red)
        }
        Text(message, style = if (compact) MaterialTheme.typography.bodySmall else LocalTextStyle.current,
            maxLines = if (compact) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis,
            color = when (probe) {
                is ProbeState.Ok -> colors.onSurface
                is ProbeState.Error -> colors.red
                else -> colors.onSurfaceMuted
            })
    }
}

/** Cloudflare Access credentials and the plain-HTTP override, available before login. */
@Composable
private fun AdvancedServerDialog(
    state: OnboardingState,
    onDismiss: () -> Unit,
    onConfirm: (String, String, Boolean) -> Unit,
) {
    var id by remember { mutableStateOf(state.cfClientId) }
    var secret by remember { mutableStateOf(state.cfClientSecret) }
    var insecure by remember { mutableStateOf(state.allowInsecureRemote) }
    RommDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.ob_server_advanced),
        confirmText = stringResource(R.string.action_save),
        onConfirm = { onConfirm(id, secret, insecure) },
        focusConfirm = false,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.settings_cf_hint), style = MaterialTheme.typography.bodySmall, color = RommTheme.colors.onSurfaceMuted)
            Spacer(Modifier.height(8.dp))
            DeckField(id, { id = it }, "CF-Access-Client-Id", Modifier.fillMaxWidth(), next = true)
            Spacer(Modifier.height(8.dp))
            DeckField(secret, { secret = it }, "CF-Access-Client-Secret", Modifier.fillMaxWidth(), sensitive = true)
            Spacer(Modifier.height(4.dp))
            SwitchRow(
                title = stringResource(R.string.settings_allow_insecure),
                checked = insecure,
                onCheckedChange = { insecure = it },
                subtitle = stringResource(R.string.settings_allow_insecure_hint),
            )
        }
    }
}

/* ---------------------------------- step 3 ---------------------------------- */

@Composable
private fun AuthStep(state: OnboardingState, session: Session, vm: OnboardingViewModel, guided: Boolean = false) {
    val colors = RommTheme.colors
    val layout = RommTheme.layout
    // The device flow is the default method, so nothing triggers setAuthMethod for it: start it
    // when the step is first shown, otherwise the panel sits on a spinner forever.
    LaunchedEffect(state.authMethod, session) {
        if (state.authMethod == AuthMethod.DEVICE && session !is Session.LoggedIn && state.device.init == null && state.device.error == null) {
            vm.restartDeviceFlow()
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = layout.padding)) {
        if (session is Session.LoggedIn) {
            Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, null, tint = colors.green); Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.ob_auth_logged_in, session.username ?: ""), style = MaterialTheme.typography.bodyLarge)
            }
        }
        // Each method says what it does right under the tabs: "Token" and "Password" mean
        // nothing on their own, and the user should not have to try one to find out.
        val popo = RommTheme.isPopo
        val tabs = if (popo) Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = if (layout.heightDp < 390) 3.dp else 8.dp) else Modifier
        Row(Modifier.fillMaxWidth().padding(vertical = if (popo && layout.heightDp < 390) 3.dp else 6.dp).then(tabs), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AuthMethod.entries.forEach { m ->
                val selected = m == state.authMethod
                val shape = stepButtonShape()
                Text(
                    stringResource(if (popo && m == AuthMethod.DEVICE) R.string.popo_ob_device else authMethodLabel(m)),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) MaterialTheme.colorScheme.onPrimary else colors.onSurface,
                    modifier = Modifier.gamepadFocusRing(shape).clip(shape).background(if (selected) colors.primary else colors.surface).clickable { vm.setAuthMethod(m) }.padding(horizontal = if (popo && layout.heightDp < 390) 4.dp else if (popo) 10.dp else 12.dp, vertical = if (popo && layout.heightDp < 390) 4.dp else 6.dp),
                )
            }
        }
        if (session !is Session.LoggedIn && !guided) {
            Text(
                stringResource(authMethodDesc(state.authMethod)),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        val busy = state.auth == AuthUiState.Busy
        (state.auth as? AuthUiState.Error)?.let { Text(it.message, color = colors.red, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 4.dp)) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            // Once signed in, the pairing panel would keep saying "waiting for approval".
            if (session is Session.LoggedIn) {
                if (!guided) Text(
                    stringResource(R.string.ob_auth_done),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceMuted,
                    modifier = Modifier.padding(top = 8.dp),
                )
            } else when (state.authMethod) {
                AuthMethod.DEVICE -> DeviceMethod(state.device, vm)
                AuthMethod.PASSWORD -> PasswordMethod(busy, vm)
                AuthMethod.TOKEN -> TokenMethod(busy, vm, guided)
            }
        }
    }
}

private fun authMethodLabel(m: AuthMethod): Int = when (m) {
    AuthMethod.DEVICE -> R.string.auth_device
    AuthMethod.PASSWORD -> R.string.auth_password
    AuthMethod.TOKEN -> R.string.auth_token
}

private fun authMethodDesc(m: AuthMethod): Int = when (m) {
    AuthMethod.DEVICE -> R.string.auth_device_desc
    AuthMethod.PASSWORD -> R.string.auth_password_desc
    AuthMethod.TOKEN -> R.string.auth_token_desc
}


@Composable
private fun DeviceMethod(d: DeviceFlowState, vm: OnboardingViewModel) {
    val layout = RommTheme.layout
    val popo = RommTheme.isPopo
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // The guide, tabs, and system bars have already taken their share. Keep the whole
        // code in view on a square handheld, with the approval timer beside it.
        val wide = if (popo) maxHeight < 320.dp && maxWidth >= 198.dp else layout.isShort
        val qrSide = when {
            !popo -> if (layout.isShort) (maxHeight - 8.dp).coerceIn(96.dp, 160.dp) else 220.dp
            wide -> {
                // With enough room for the link and timer, use half of the panel for the code.
                val share = if (maxWidth >= 340.dp && maxHeight >= 196.dp) .525f else .46f
                (maxHeight - 10.dp).coerceIn(82.dp, minOf(maxWidth * share, 220.dp))
            }
            else -> (maxHeight - 8.dp).coerceIn(96.dp, 220.dp)
        }
        DevicePanel(d, vm, qrSide, wide)
    }
}

@Composable
private fun DevicePanel(d: DeviceFlowState, vm: OnboardingViewModel, qrSide: Dp, wide: Boolean) {
    val colors = RommTheme.colors
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize().verticalScroll(scroll).rightStickScroll(scroll, enabled = RommTheme.isPopo), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(8.dp))
        val init = d.init
        when {
            d.error != null -> {
                Text(d.error, color = colors.red, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Button(onClick = { vm.restartDeviceFlow() }, shape = stepButtonShape(), modifier = Modifier.gamepadFocusRing(stepButtonShape())) { Text(stringResource(R.string.action_retry)) }
            }
            init == null -> CircularProgressIndicator()
            else -> {
                // One thing to do: point a phone at the code. The link already carries the
                // pairing code, so there is nothing left to type or to copy across.
                val qr = @Composable { QrImage(d.verificationUrl, Modifier.size(qrSide)) }
                val caption = @Composable {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            d.verificationUrl.removePrefix("http://").removePrefix("https://"),
                            style = MaterialTheme.typography.bodySmall.copy(
                                lineBreak = androidx.compose.ui.text.style.LineBreak.Heading,
                            ),
                            color = colors.onSurfaceMuted,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(stringResource(R.string.auth_device_waiting, d.secondsLeft / 60, d.secondsLeft % 60), style=if(RommTheme.isPopo && qrSide<120.dp) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyLarge, textAlign=TextAlign.Center, color = colors.onSurfaceMuted)
                    }
                }
                // A short screen has no room for a stacked QR plus caption.
                if (wide) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        qr()
                        Spacer(Modifier.width(if (qrSide < 120.dp) 6.dp else 16.dp))
                        Box(Modifier.widthIn(max = 420.dp)) { caption() }
                    }
                } else {
                    qr()
                    Spacer(Modifier.height(10.dp))
                    caption()
                }
            }
        }
    }
}

/** On entry to a credentials tab, the first A edits the field even after a tab tap.
 * The editor itself owns subsequent transitions from username to password. */
@Composable
private fun rememberLoginFieldFocus(): FocusRequester {
    val fr = remember { FocusRequester() }
    val inputMode = LocalInputModeManager.current
    val hasPad by rememberHasGamepad()
    LaunchedEffect(hasPad) {
        if (hasPad) inputMode.requestInputMode(InputMode.Keyboard)
        fr.requestFocus()
    }
    return fr
}

@Composable
private fun PasswordMethod(busy: Boolean, vm: OnboardingViewModel) {
    var user by rememberSaveable { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    val fr = rememberLoginFieldFocus()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = RommTheme.isPopo && maxHeight < 163.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).widthIn(max = 520.dp)) {
            DeckField(
                user, { user = it }, stringResource(R.string.auth_username),
                Modifier.fillMaxWidth().focusRequester(fr), next = true, condensed = compact,
            )
            Spacer(Modifier.height(if (compact) 3.dp else 8.dp))
            DeckField(
                pass, { pass = it }, stringResource(R.string.auth_password_field),
                Modifier.fillMaxWidth(), sensitive = true, condensed = compact,
            )
            Spacer(Modifier.height(if (compact) 4.dp else 12.dp))
            Button(onClick = { vm.loginPassword(user, pass) }, enabled = !busy && user.isNotBlank() && pass.isNotEmpty(), shape = stepButtonShape(), modifier = Modifier.gamepadFocusRing(stepButtonShape())) { Text(stringResource(R.string.action_login)) }
        }
    }
}

@Composable
private fun TokenMethod(busy: Boolean, vm: OnboardingViewModel, guided: Boolean) {
    var token by remember { mutableStateOf("") }
    val fr = rememberLoginFieldFocus()
    val colors = RommTheme.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).widthIn(max = 520.dp)) {
        if (!guided) {
            Text(stringResource(R.string.auth_token_body), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceMuted)
            Spacer(Modifier.height(8.dp))
        }
        DeckField(
            token, { token = it }, stringResource(R.string.auth_token),
            Modifier.fillMaxWidth().focusRequester(fr), sensitive = true, placeholder = "rmm_…",
        )
        Spacer(Modifier.height(12.dp))
        Button(onClick = { vm.loginToken(token) }, enabled = !busy && token.isNotBlank(), shape = stepButtonShape(), modifier = Modifier.gamepadFocusRing(stepButtonShape())) { Text(stringResource(R.string.action_login)) }
    }
}

/* ---------------------------------- step 4 ---------------------------------- */

@Composable
private fun LauncherStep(selected: Launcher, onSelect: (Launcher) -> Unit) {
    val colors = RommTheme.colors
    val layout = RommTheme.layout
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = (maxWidth / (if (RommTheme.isPopo) 182.dp else 200.dp)).toInt().coerceIn(1, 4)
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            contentPadding = PaddingValues(layout.padding),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(Launcher.entries, key = { it.id }) { l ->
                val isSel = l == selected
                val shape = MaterialTheme.shapes.large
                val popo = RommTheme.isPopo
                val compact = popo && (layout.isShort || layout.heightDp <= 510)
                val fill = when {
                    !isSel -> colors.surface
                    popo -> colors.primaryDarken
                    else -> colors.primary.copy(alpha = 0.25f)
                }
                Column(
                    Modifier
                        .gamepadFocus(shape, scale = 1.03f)
                        .clip(shape)
                        .background(fill)
                        .then(if (popo && isSel) Modifier.border(1.dp, colors.primaryLighten, shape) else Modifier)
                        .clickable { onSelect(l) }
                        .padding(if (compact) 8.dp else 12.dp)
                        .heightIn(min = if (compact) 54.dp else 76.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(launcherLabel(l), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        if (isSel) Icon(Icons.Rounded.CheckCircle, null, tint = colors.primaryLighten)
                    }
                    Text(stringResource(launcherDescRes(l)), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceMuted, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/* ---------------------------------- step 1 ---------------------------------- */

/**
 * Which physical key is which printed button. Every hint in the app is drawn from this answer,
 * and the Nova and the Classic disagree on it. The recorder itself is owned by the screen (it
 * has to cover Next and Back too); this step shows what is known and offers to record again.
 * Next means "keep what the table shows".
 */
@Composable
private fun ControlsStep(
    state: OnboardingState,
    onCheckUpdates: () -> Unit,
    guided: Boolean,
    hasPad: Boolean,
    recordFocus: FocusRequester,
    onRecord: () -> Unit,
) {
    val colors = RommTheme.colors
    val layout = RommTheme.layout
    val scroll = rememberScrollState()
    val popo = RommTheme.isPopo
    var details by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).rightStickScroll(scroll, enabled = popo)
            .padding(if (popo) 12.dp else layout.padding * 2),
        verticalArrangement = if (popo && !details) Arrangement.Center else Arrangement.Top,
        horizontalAlignment = if (popo) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        if (!guided && !(popo && (!hasPad || layout.heightDp < 390))) {
            Text(stringResource(R.string.controls_intro), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(16.dp))
        }
        if (!hasPad) {
            if (popo) PopoTouchStatus()
            else Text(stringResource(R.string.controls_no_pad), style = MaterialTheme.typography.bodyMedium, color = colors.accent)
        } else {
            if (popo) {
                PopoPadWelcome(state.buttonMapRecorded, details, recordFocus, onRecord) { details = !details }
            } else {
                Text(stringResource(R.string.controls_current_title), style = MaterialTheme.typography.titleMedium)
            }
            if (!popo || details) {
                if (!state.buttonMapRecorded) {
                    // Numbers that were never measured on this pad must not read as if they were.
                    Text(stringResource(R.string.controls_default_caption), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceMuted)
                }
                Spacer(Modifier.height(8.dp))
                LogicalButton.entries.forEach {
                    val focus = if (popo) Modifier.fillMaxWidth().gamepadFocusRow(MaterialTheme.shapes.small).focusable().padding(horizontal = 8.dp) else Modifier
                    MappingRow(it, state.buttonMap, focus.padding(vertical = 3.dp))
                }
                Spacer(Modifier.height(12.dp))
            }
            if (!popo) {
                OutlinedButton(onClick = onRecord, modifier = Modifier.gamepadFocusRing(PillShape)) {
                    Text(stringResource(if (state.buttonMapRecorded) R.string.controls_redo else R.string.controls_map))
                }
            }
        }
        if (!BuildConfig.DEBUG) {
            TextButton(onClick = onCheckUpdates, shape = stepButtonShape(), modifier = Modifier.gamepadFocusRing(stepButtonShape())) {
                Text(stringResource(R.string.update_check))
            }
        }
    }
}

/* ---------------------------------- step 5 ---------------------------------- */

@Composable
private fun StorageStep(
    state: OnboardingState,
    vm: OnboardingViewModel,
    guided: Boolean,
    fr: FocusRequester,
    onPermissionStep: (Boolean) -> Unit,
) {
    val colors = RommTheme.colors
    val layout = RommTheme.layout
    val context = LocalContext.current
    var chooser by remember { mutableStateOf(false) }
    // Order matters here: access first, folder second. Without All files access the picked folder
    // silently becomes a SAF tree that every write has to go through, so the choice must not be
    // offered before the permission has been dealt with.
    var allFiles by remember { mutableStateOf(StorageLocations.hasAllFilesAccess(context)) }
    var askedOnce by rememberSaveable { mutableStateOf(false) }
    val grantIntent = remember { StorageLocations.allFilesAccessIntent(context) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val now = StorageLocations.hasAllFilesAccess(context)
                if (now != allFiles) {
                    allFiles = now
                    // Same folder, new answer: what was read-only a moment ago is writable now.
                    vm.recheckRoot()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    val settingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { askedOnce = true }
    // The folder step is reachable once access is granted, or when this device has no screen to
    // grant it on, or after the user has been to that screen once and come back without it: the
    // sequence is enforced, but nobody is left with no way forward.
    val canChoose = allFiles || grantIntent == null || askedOnce
    LaunchedEffect(canChoose) { onPermissionStep(!canChoose) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(layout.padding * 2), verticalArrangement = if (RommTheme.isPopo) Arrangement.Center else Arrangement.Top) {
        if (!guided) {
            Text(stringResource(R.string.ob_storage_body), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(8.dp))
        }
        Text(stringResource(if (allFiles) R.string.ob_storage_allfiles_ok else R.string.ob_storage_allfiles_missing), style = MaterialTheme.typography.bodyMedium, color = if (allFiles) colors.green else colors.accent)
        Spacer(Modifier.height(16.dp))
        val root = state.root
        if (root != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Folder, null, tint = colors.primaryLighten); Spacer(Modifier.width(8.dp))
                Column {
                    Text(root.displayName, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        when (state.rootWritable) { null -> stringResource(R.string.ob_storage_checking); true -> stringResource(R.string.ob_storage_writable); false -> stringResource(R.string.ob_storage_not_writable) },
                        style = MaterialTheme.typography.bodySmall, color = if (state.rootWritable == false) colors.red else colors.onSurfaceMuted,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        when {
            !canChoose -> {
                // Step one, and the only button on screen until it is done.
                Button(onClick = { settingsLauncher.launch(grantIntent!!) }, shape = stepButtonShape(), modifier = Modifier.focusRequester(fr).gamepadFocusRing(stepButtonShape())) {
                    Icon(Icons.Rounded.FolderOpen, null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.root_allfiles_grant))
                }
            }
            root == null ->
                Button(onClick = { chooser = true }, shape = stepButtonShape(), modifier = Modifier.focusRequester(fr).gamepadFocusRing(stepButtonShape())) { Text(stringResource(R.string.ob_storage_choose)) }
            else ->
                OutlinedButton(onClick = { chooser = true }, shape = stepButtonShape(), modifier = Modifier.focusRequester(fr).gamepadFocusRing(stepButtonShape())) { Text(stringResource(R.string.ob_storage_change)) }
        }
        if (canChoose && !allFiles && grantIntent != null) {
            // Came back without granting: the folder is offered, the grant stays one press away as
            // the quieter option, whether a folder is already set or not.
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = { settingsLauncher.launch(grantIntent) }, shape = stepButtonShape(), modifier = Modifier.gamepadFocusRing(stepButtonShape())) {
                Text(stringResource(R.string.root_allfiles_grant))
            }
        }
    }
    if (chooser) RootChooserDialog(preferredNames = vm.rootNames, onChosen = { vm.setRoot(it); chooser = false }, onDismiss = { chooser = false })
}

/* ---------------------------------- step 6 ---------------------------------- */

@Composable
private fun FileNamesStep(preserve: Boolean, tight: Boolean, onSelect: (Boolean) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(RommTheme.layout.padding), verticalArrangement = if (RommTheme.isPopo) Arrangement.Center else Arrangement.Top) {
        if (!tight) {
            Text(stringResource(R.string.rom_names_question), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
        }
        val options: @Composable (Modifier) -> Unit = { item ->
            SettingRow(stringResource(R.string.rom_names_title), modifier = item, subtitle = "Galaxy.nds", onClick = { onSelect(false) }) {
                RadioButton(selected = !preserve, onClick = null)
            }
            SettingRow(stringResource(R.string.rom_names_original), modifier = item, subtitle = "Galaxy (USA) (Rev 1) [Patch].nds", onClick = { onSelect(true) }) {
                RadioButton(selected = preserve, onClick = null)
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= (if(RommTheme.isPopo) 430.dp else 560.dp) * LocalDensity.current.fontScale && (RommTheme.layout.isShort || RommTheme.isPopo)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { options(Modifier.weight(1f)) }
            } else {
                Column { options(Modifier) }
            }
        }
        if (!tight) {
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(if (preserve) R.string.rom_names_original_hint else R.string.rom_names_title_hint),
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(4.dp))
        }
        Text(stringResource(R.string.rom_names_note), style = MaterialTheme.typography.bodySmall, color = RommTheme.colors.onSurfaceMuted)
    }
}

@Composable
private fun SummaryStep(state: OnboardingState, vm: OnboardingViewModel) {
    val colors = RommTheme.colors
    val layout = RommTheme.layout
    var editing by remember { mutableStateOf<MappingRow?>(null) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    Column(Modifier.fillMaxSize()) {
        val found = state.summary.count { it.status == MappingStatus.FOUND }
        Text(
            if (state.summaryBusy) stringResource(R.string.ob_summary_scanning) else stringResource(R.string.ob_summary_body, found, state.summary.size),
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = layout.padding * 2, vertical = 8.dp),
        )
        if (state.summaryBusy) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().rightStickScroll(listState), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)) {
            items(state.summary, key = { it.platform.id }) { row ->
                val (icon, tint, text) = when (row.status) {
                    MappingStatus.FOUND -> Triple(Icons.Rounded.CheckCircle, colors.green, row.mapping!!.relDir)
                    MappingStatus.TO_CREATE -> Triple(Icons.Rounded.CreateNewFolder, colors.accent, stringResource(R.string.mappings_to_create, row.proposal ?: row.platform.slug))
                    MappingStatus.TO_CHOOSE -> Triple(Icons.Rounded.Edit, colors.blue, stringResource(R.string.mappings_to_choose, row.candidates.joinToString(", ")))
                    MappingStatus.UNKNOWN -> Triple(Icons.Rounded.Edit, colors.gray, stringResource(R.string.mappings_unknown))
                }
                SettingRow(title = row.platform.name, subtitle = text, onClick = { editing = row }) { Icon(icon, null, tint = tint) }
            }
        }
    }
    editing?.let { row ->
        MappingEditDialog(
            row = row,
            rootDirs = state.rootDirs,
            onChoose = { vm.summaryChoose(row.platform.slug, it); editing = null },
            onCreate = { vm.summaryCreate(row.platform.slug, it); editing = null },
            onClear = { vm.summaryClear(row.platform.slug); editing = null },
            onDismiss = { editing = null },
        )
    }
}
