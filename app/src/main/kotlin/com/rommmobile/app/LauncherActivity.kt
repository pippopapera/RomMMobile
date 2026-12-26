package com.rommmobile.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** Never leave the switchable alias on the back stack. Disabling an alias can
 * finish its activity even with DONT_KILL_APP, which only protects the process. */
class LauncherActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            // The alias has no task affinity so every icon tap reaches this
            // activity, even when the main task is already in the background.
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        })
        finish()
    }
}
