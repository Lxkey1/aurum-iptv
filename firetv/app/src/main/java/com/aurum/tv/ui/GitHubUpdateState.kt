package com.aurum.tv.ui

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aurum.tv.data.AppUpdates
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class GitHubUpdateUi(
    val status: String = "Check GitHub for a newer version of Aurum TV.",
    val release: AppUpdates.Release? = null,
    val busy: Boolean = false,
    val showDialog: Boolean = false
)

class GitHubUpdateState(application: Application) : AndroidViewModel(application) {
    private val updates = AppUpdates(application)
    val installedVersion get() = updates.installedVersion
    private val _ui = MutableStateFlow(GitHubUpdateUi())
    val ui = _ui.asStateFlow()
    private var launchChecked = false
    private var downloaded: Pair<AppUpdates.Release, File>? = null

    fun checkAtLaunch() {
        if (launchChecked) return
        launchChecked = true
        check(atLaunch = true)
    }

    fun showDialog(show: Boolean) {
        _ui.update { it.copy(showDialog = show) }
    }

    fun check(atLaunch: Boolean = false) = runAction("Checking GitHub…") {
        val release = updates.check()
        _ui.update {
            it.copy(
                release = release,
                status = release?.let { available -> "Version ${available.version} is available." }
                    ?: "Aurum TV is up to date.",
                showDialog = it.showDialog || (atLaunch && release != null)
            )
        }
    }

    fun install(open: (Intent) -> Unit) {
        val release = _ui.value.release ?: return
        runAction("Preparing update…") {
            if (!updates.canInstall()) {
                setStatus("Allow Aurum TV to install unknown apps in Fire TV Settings, then select Install again.")
                try {
                    open(updates.installationSettings())
                } catch (_: ActivityNotFoundException) {
                    // Some Fire OS devices expose the switch only in their Settings app.
                }
                return@runAction
            }
            val apk = downloaded?.takeIf { it.first == release && it.second.isFile }?.second
                ?: updates.download(release) { percent ->
                    setStatus(if (percent == 100) "Verifying update…" else "Downloading update… $percent%")
                }.also { downloaded = release to it }
            open(updates.installIntent(apk))
            setStatus("Confirm the update in the system installer.")
        }
    }

    private fun runAction(message: String, action: suspend () -> Unit) {
        if (_ui.value.busy) return
        _ui.update { it.copy(busy = true, status = message) }
        viewModelScope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: AppUpdates.UpdateError) {
                setStatus(error.message.orEmpty())
            } catch (_: ActivityNotFoundException) {
                setStatus("The system installer is unavailable on this device.")
            } catch (_: Exception) {
                setStatus("Couldn’t complete the update. Try again.")
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    private fun setStatus(message: String) {
        _ui.update { it.copy(status = message) }
    }
}
