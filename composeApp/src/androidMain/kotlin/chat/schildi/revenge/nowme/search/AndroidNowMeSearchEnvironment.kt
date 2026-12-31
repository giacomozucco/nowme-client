/*
 * NowMe: phone policy for the local search index backfill.
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 * Please see LICENSE files in the repository root for full details.
 */

package chat.schildi.revenge.nowme.search

import android.Manifest
import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.annotation.RequiresPermission
import chat.schildi.matrixsdk.nowme.search.NowMeBackfillPolicy
import chat.schildi.matrixsdk.nowme.search.NowMeSearchEnvironment
import chat.schildi.revenge.glue.AndroidSyncOrchestrationAppStateProvider
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Phone: 3 months of history, backfilled only on an unmetered network and with the app in the
 * foreground. Must run before sessions are restored.
 *
 * Note: with a VPN (e.g. Tailscale) as default network, Android reports it metered if any
 * underlying network is metered, which is what we want here.
 */
object AndroidNowMeSearchEnvironment {
    private val unmetered = MutableStateFlow(false)
    private var started = false

    @RequiresPermission(Manifest.permission.ACCESS_NETWORK_STATE)
    fun start(application: Application) {
        if (started) return
        started = true
        NowMeSearchEnvironment.policy = NowMeBackfillPolicy.PHONE
        NowMeSearchEnvironment.isNetworkUnmetered = unmetered
        // Not isAppActive: the widget and the car also sync briefly in the background, too short to index history.
        NowMeSearchEnvironment.isAppActive = AndroidSyncOrchestrationAppStateProvider.isInForeground

        val connectivityManager = application.getSystemService(ConnectivityManager::class.java)
        connectivityManager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                unmetered.value = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            }

            override fun onLost(network: Network) {
                unmetered.value = false
            }
        })
    }
}
