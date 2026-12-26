package com.rommmobile.app

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
import android.content.pm.PackageManager.DONT_KILL_APP
import android.os.Build
import com.rommmobile.app.data.prefs.Experience

/** Called after DataStore has committed the selection, and again on process start
 * to repair an interrupted icon change. MainActivity itself is always enabled. */
internal fun Context.syncLauncherIcon(experience: Experience?) {
    val pm = packageManager
    val classic = ComponentName(this, "com.rommmobile.app.ClassicLauncher")
    val blackwall = ComponentName(this, "com.rommmobile.app.BlackwallLauncher")
    // Make the new alias available first on Android 8–12. When returning to
    // classic, reset both overrides to the defaults declared in the manifest.
    val changes = if (experience == Experience.BLACKWALL) {
        listOf(blackwall to COMPONENT_ENABLED_STATE_ENABLED, classic to COMPONENT_ENABLED_STATE_DISABLED)
    } else {
        listOf(classic to COMPONENT_ENABLED_STATE_DEFAULT, blackwall to COMPONENT_ENABLED_STATE_DEFAULT)
    }.filter { (alias, state) -> pm.getComponentEnabledSetting(alias) != state }

    if (changes.isEmpty()) return
    if (Build.VERSION.SDK_INT >= 33) {
        pm.setComponentEnabledSettings(changes.map { (alias, state) ->
            PackageManager.ComponentEnabledSetting(alias, state, DONT_KILL_APP)
        })
    } else {
        changes.forEach { (alias, state) ->
            pm.setComponentEnabledSetting(alias, state, DONT_KILL_APP)
        }
    }
}
