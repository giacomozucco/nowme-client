package chat.schildi.revenge.glue

import android.Manifest
import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import androidx.annotation.RequiresPermission
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import chat.schildi.matrixsdk.ScSyncOrchestrationAppStateProvider
import chat.schildi.revenge.InboxWidget
import chat.schildi.revenge.ScCoroutines
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

object AndroidSyncOrchestrationAppStateProvider : ScSyncOrchestrationAppStateProvider {
    private const val AFTER_CLOSING = 8_000L
    private lateinit var appLifecycle: Lifecycle
    private val inForeground = MutableStateFlow(false)
    private val carActive = MutableStateFlow(false)
    private val temporaryWork = MutableStateFlow(0)
    private val scope = ScCoroutines.scope(Dispatchers.Default, "AppActive")

    /** Whether the app itself is open, regardless of the other reasons to sync. */
    val isInForeground: StateFlow<Boolean> = inForeground

    private val appActive = MutableStateFlow(false)
    private val networkAvailable = MutableStateFlow(false)

    override val isAppActive: StateFlow<Boolean> = appActive
    override val isNetworkAvailable: StateFlow<Boolean> = networkAvailable

    @RequiresPermission(Manifest.permission.ACCESS_NETWORK_STATE)
    fun start(application: Application) {
        if (::appLifecycle.isInitialized) return

        appLifecycle = ProcessLifecycleOwner.get().lifecycle
        val connectivityManager = application.getSystemService(ConnectivityManager::class.java)
        inForeground.value = isAppInForeground()
        appActive.value = inForeground.value
        combine(inForeground, carActive, temporaryWork) { foreground, car, work -> foreground || car || work > 0 }
            .onEach { appActive.value = it }
            .launchIn(scope)

        appLifecycle.addObserver(LifecycleEventObserver { _, _ ->
            val wasInForeground = inForeground.value
            val foreground = isAppInForeground()
            if (wasInForeground && !foreground && InboxWidget.isInstalled(application)) {
                // What was just read is confirmed by the server a moment later: let the widget see it.
                scope.launch(start = CoroutineStart.UNDISPATCHED) { whileActive { delay(AFTER_CLOSING) } }
            }
            inForeground.value = foreground
        })
        connectivityManager.registerDefaultNetworkCallback(networkCallback)
    }

    /** NowMe: the car screen counts as the app being open. */
    fun setCarActive(active: Boolean) {
        carActive.value = active
    }

    /** NowMe: keeps syncing during [block], even with the app closed. */
    suspend fun whileActive(block: suspend () -> Unit) {
        temporaryWork.update { it + 1 }
        try {
            block()
        } finally {
            temporaryWork.update { it - 1 }
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            networkAvailable.value = true
        }

        override fun onLost(network: Network) {
            networkAvailable.value = false
        }
    }

    private fun isAppInForeground(): Boolean {
        return appLifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    }
}

@BindingContainer
@ContributesTo(AppScope::class)
object AndroidSyncOrchestrationModule {
    @Provides
    @SingleIn(AppScope::class)
    fun provideScSyncOrchestrationAppStatProvider(): ScSyncOrchestrationAppStateProvider =
        AndroidSyncOrchestrationAppStateProvider
}
