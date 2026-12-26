package com.rommmobile.app

import com.rommmobile.app.core.input.remapKey
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rommmobile.app.core.design.RommTheme
import com.rommmobile.app.core.design.ThemeMode
import com.rommmobile.app.core.input.GamepadBus
import com.rommmobile.app.feature.main.AppViewModel
import com.rommmobile.app.feature.main.RomMRoot
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import javax.inject.Provider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.rommmobile.app.data.repo.AuthRepository

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    /** A fresh launch from the icon or the download notification, never a simple resume. */
    private val pendingIntentEpoch = androidx.compose.runtime.mutableIntStateOf(0)

    @Inject lateinit var gamepad: GamepadBus
    @Inject lateinit var auth: Provider<AuthRepository>
    private val appVm by viewModels<AppViewModel>()

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private var notificationRequested = false

    private fun requestDownloadNotifications() {
        if (Build.VERSION.SDK_INT < 33 || notificationRequested) return
        notificationRequested = true
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            runCatching { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Start the existing singleton's DataStore and Keystore reads before the first
        // composition. Both callers use the same Hilt instance and initial session.
        lifecycleScope.launch(Dispatchers.IO) { auth.get() }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent {
            // Read the palette, destination and intro from the same settings snapshot.
            val start by appVm.appStart.collectAsStateWithLifecycle()
            val themeMode = start?.theme ?: ThemeMode.DARK
            androidx.compose.runtime.SideEffect {
                val darkIcons = themeMode == ThemeMode.LIGHT || (themeMode == ThemeMode.SYSTEM &&
                    resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_NO)
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = darkIcons
                    isAppearanceLightNavigationBars = darkIcons
                }
            }
            RommTheme(themeMode = themeMode, screenMarginDp = start?.screenMarginDp ?: 0) {
                RomMRoot(appVm, start, intentEpoch = pendingIntentEpoch.intValue, onConfigured = ::requestDownloadNotifications)
            }
        }
    }

    /** singleTask delivers a second launch here even if the old activity is still alive. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        setIntent(intent)
        pendingIntentEpoch.intValue += 1
    }

    /**
     * Every key goes through the user's button map first (see [remapKey] for what each printed
     * button becomes). While a mapper is recording, it gets the raw key and nothing else does;
     * the system's own keys stay with the system, or the volume could not be set and the
     * recorder could not be left.
     */
    // Android's public Activity callback. AndroidX marks its forwarding override as
    // restricted, but unhandled keys must still go through super for normal dispatch.
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!GamepadBus.isSystemKey(event.keyCode) && gamepad.offerToCapture(event)) return true
        return gamepad.remapKey(event, dispatch = { super.dispatchKeyEvent(it) }, onBack = { onBackPressedDispatcher.onBackPressed() })
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (gamepad.onMotionEvent(event)) return true
        return super.onGenericMotionEvent(event)
    }
}
