package com.rommmobile.app.feature.update

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rommmobile.app.BuildConfig
import com.rommmobile.app.R
import com.rommmobile.app.data.prefs.SettingsStore
import com.rommmobile.app.feature.downloads.engine.DownloadEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject

internal sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object Current : UpdateState
    data class Available(val update: AppUpdate) : UpdateState
    data class Downloading(val percent: Int) : UpdateState
    data class Ready(val file: File, val version: String) : UpdateState
    data class Error(val message: Int) : UpdateState
}

@HiltViewModel
internal class UpdateViewModel @Inject constructor(
    private val store: SettingsStore,
    private val updater: AppUpdater,
    private val network: DownloadEngine,
) : ViewModel() {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state = _state.asStateFlow()
    private var job: Job? = null

    fun check(automatic: Boolean = false) {
        if (BuildConfig.DEBUG || _state.value != UpdateState.Idle) return
        if (automatic && job?.isActive == true) return
        job?.cancel()
        if (!automatic) _state.value = UpdateState.Checking
        job = viewModelScope.launch {
            try {
                val settings = store.snapshot()
                val now = System.currentTimeMillis()
                if (automatic && !shouldCheck(settings.checkForUpdates, settings.lastUpdateCheck, now)) return@launch
                if (automatic && !network.networkUsable(settings.wifiOnly)) return@launch
                if (automatic) store.recordUpdateCheck(now)
                val update = updater.check()
                if (!automatic) store.recordUpdateCheck(now)
                if (automatic && !store.snapshot().checkForUpdates) return@launch
                _state.value = when {
                    update != null -> UpdateState.Available(update)
                    automatic -> UpdateState.Idle
                    else -> UpdateState.Current
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                if (!automatic) fail(if (e is InvalidUpdate) R.string.update_invalid else R.string.update_check_failed)
            }
        }
    }

    fun download(update: AppUpdate) {
        if (_state.value != UpdateState.Available(update)) return
        _state.value = UpdateState.Downloading(0)
        job = viewModelScope.launch {
            try {
                if (store.snapshot().wifiOnly && !network.networkUsable(true)) {
                    fail(R.string.update_wifi)
                    return@launch
                }
                val file = updater.download(update) { percent ->
                    _state.update { if (it is UpdateState.Downloading) UpdateState.Downloading(percent) else it }
                }
                _state.value = UpdateState.Ready(file, update.version)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                fail(if (e is InvalidUpdate) R.string.update_invalid else R.string.update_download_failed)
            }
        }
    }

    fun fail(message: Int) { _state.value = UpdateState.Error(message) }

    fun dismiss() {
        job?.cancel()
        _state.value = UpdateState.Idle
    }
}

internal fun shouldCheck(enabled: Boolean, lastCheck: Long, now: Long): Boolean =
    enabled && (lastCheck == 0L || now < lastCheck || now - lastCheck >= TimeUnit.DAYS.toMillis(1))
