package com.rommmobile.app.feature.update

import android.content.Intent
import androidx.core.net.toUri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rommmobile.app.BuildConfig
import com.rommmobile.app.R
import com.rommmobile.app.core.design.RommDialog
import com.rommmobile.app.core.util.Format

@Composable
internal fun UpdateDialog(vm: UpdateViewModel) {
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    val title = stringResource(R.string.update_title)

    fun install(ready: UpdateState.Ready) {
        try {
            if (!ready.file.isFile) return vm.fail(R.string.update_download_failed)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", ready.file)
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(intent)
            vm.dismiss()
        } catch (_: Exception) {
            vm.fail(R.string.update_installer_failed)
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val ready = vm.state.value as? UpdateState.Ready ?: return@rememberLauncherForActivityResult
        if (context.packageManager.canRequestPackageInstalls()) install(ready)
    }

    when (val current = state) {
        UpdateState.Idle -> Unit
        UpdateState.Current -> RommDialog(
            onDismissRequest = vm::dismiss, title = title, confirmText = stringResource(R.string.action_close),
            onConfirm = vm::dismiss, dismissText = null,
        ) { Text(stringResource(R.string.update_current, BuildConfig.VERSION_NAME)) }
        is UpdateState.Error -> RommDialog(
            onDismissRequest = vm::dismiss, title = title, confirmText = stringResource(R.string.action_retry),
            onConfirm = { vm.dismiss(); vm.check() },
        ) { Text(stringResource(current.message)) }
        UpdateState.Checking, is UpdateState.Downloading -> RommDialog(
            onDismissRequest = vm::dismiss, title = title, confirmText = stringResource(R.string.action_cancel),
            onConfirm = vm::dismiss, dismissText = null,
        ) {
            val bar = Modifier.fillMaxWidth().padding(top = 12.dp)
            Column {
                if (current is UpdateState.Downloading) {
                    Text(stringResource(R.string.update_downloading, current.percent))
                    LinearProgressIndicator(progress = { current.percent / 100f }, modifier = bar)
                } else {
                    Text(stringResource(R.string.update_checking))
                    LinearProgressIndicator(modifier = bar)
                }
            }
        }
        is UpdateState.Available -> RommDialog(
            onDismissRequest = vm::dismiss, title = title, confirmText = stringResource(R.string.action_download),
            onConfirm = { vm.download(current.update) }, dismissText = stringResource(R.string.update_later),
            focusConfirm = false,
        ) {
            Text(stringResource(R.string.update_available, current.update.version,
                Format.bytes(current.update.size), BuildConfig.VERSION_NAME))
        }
        is UpdateState.Ready -> {
            val allowed = context.packageManager.canRequestPackageInstalls()
            RommDialog(
                onDismissRequest = vm::dismiss, title = title,
                confirmText = stringResource(if (allowed) R.string.update_install else R.string.section_settings),
                onConfirm = {
                    if (allowed) install(current)
                    else try {
                        permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            "package:${context.packageName}".toUri()))
                    } catch (_: Exception) {
                        vm.fail(R.string.update_installer_failed)
                    }
                },
            ) {
                Text(stringResource(if (allowed) R.string.update_ready else R.string.update_permission, current.version))
            }
        }
    }
}
