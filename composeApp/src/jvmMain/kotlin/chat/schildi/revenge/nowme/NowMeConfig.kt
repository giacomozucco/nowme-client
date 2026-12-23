/*
 * NowMe: personal fork of SchildiChat Revenge.
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 * Please see LICENSE files in the repository root for full details.
 */

package chat.schildi.revenge.nowme

/**
 * Single place for NowMe-specific branding and external service endpoints.
 *
 * Upstream code refers to these constants instead of SchildiChat/SpiritCroc services,
 * so that upstream merges only touch a few call sites.
 */
object NowMeConfig {
    const val APP_NAME = "NowMe"

    /**
     * Our ntfy server on gz-vm (Tailscale Funnel, port 8443). It is both the UnifiedPush
     * distributor server (the ntfy Android app subscribes to it) and the Matrix push gateway.
     */
    const val NTFY_BASE_URL = "https://gz-vm.tail37de5f.ts.net:8443"

    /**
     * Last-resort Matrix push gateway. Since 26.12.23b the fallback is first read from the
     * user's server (`.well-known/matrix/client`, object [WELL_KNOWN_PUSH_KEY] with field
     * [WELL_KNOWN_PUSH_GATEWAY_FIELD], i.e. `{"chat.nowme.push": {"gateway": "https://…/_matrix/push/v1/notify"}}`),
     * so a new address does not need a new app build.
     *
     * Matrix push gateway used when the distributor's server does not announce its own.
     *
     * Normally the gateway is discovered from the UnifiedPush endpoint: for an endpoint like
     * `https://gz-vm.tail37de5f.ts.net:8443/upXXXX` the client asks
     * `https://gz-vm.tail37de5f.ts.net:8443/_matrix/push/v1/notify`, ntfy answers
     * `{"unifiedpush":{"gateway":"matrix"}}`, and that URL is used. This fallback is the same
     * gateway, so Synapse always pushes through our ntfy. Note that ntfy only accepts pushkeys
     * that live on its own base URL, so distributors pointed at other servers need their own gateway.
     *
     * Upstream fell back to SchildiChat's up.schildi.chat.
     */
    const val PUSH_GATEWAY_URL = "$NTFY_BASE_URL/_matrix/push/v1/notify"

    /** Namespaced object in `.well-known/matrix/client` holding NowMe push settings. */
    const val WELL_KNOWN_PUSH_KEY = "chat.nowme.push"

    /** Field inside [WELL_KNOWN_PUSH_KEY] with the Matrix push gateway URL (https only). */
    const val WELL_KNOWN_PUSH_GATEWAY_FIELD = "gateway"

    /*
     * Upstream also ships an embedded FOSS FCM distributor (UnifiedPush embedded-fcm-distributor)
     * that registers with Google's FCM and relays through SpiritCroc's gateway at up.spiritcroc.de
     * with its VAPID key. NowMe removes it entirely (library, manifest receiver, FossFcmDistributor,
     * and the "Force FCM distributor" setting): the phone has no Google Play services and pushes
     * must not go through Google or third-party gateways. Without an external distributor
     * installed, NowMe simply gets no push notifications (it still syncs while open).
     */

    /**
     * Rageshake bug report endpoint. Null disables bug report uploads
     * (upstream sends them to rageshake.schildi.chat).
     */
    val BUG_REPORT_URL: String? = null
}
