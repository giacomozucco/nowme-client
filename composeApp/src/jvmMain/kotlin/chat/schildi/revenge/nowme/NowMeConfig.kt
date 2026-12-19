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
     * UnifiedPush / Matrix push gateway used when the distributor does not provide its own.
     *
     * TODO(nowme): our own push gateway is not set up yet. This is a placeholder on our
     *  homeserver host; pushes relying on the default gateway will not work until a gateway
     *  answering at this path exists.
     */
    const val PUSH_GATEWAY_URL = "https://gz-vm.tail37de5f.ts.net/_matrix/push/v1/notify"

    /**
     * WebPush-to-FCM gateway for the embedded FOSS FCM distributor.
     * Upstream uses SpiritCroc's gateway at up.spiritcroc.de together with its VAPID key.
     *
     * TODO(nowme): our own push gateway is not set up yet. Both values are placeholders:
     *  the endpoint points at our host (no gateway there yet), and the VAPID public key is
     *  still upstream's, kept only so the distributor's registration flow stays valid.
     *  Replace both once we run our own gateway with its own VAPID key pair.
     */
    const val FCM_GATEWAY_VAPID_PUBLIC_KEY =
        "BHX_kWKtwJNHO0oQrbyvyDpB0_FIs5ZnzlOZ5lwBtocEE55GJkcBfuPJfkEt1zjBseFdG_eGJrrmiwSm8N_vIUA"
    fun fcmGatewayEndpoint(token: String): String =
        "https://gz-vm.tail37de5f.ts.net/_matrix/push/v1/notify?t=$token"

    /**
     * Rageshake bug report endpoint. Null disables bug report uploads
     * (upstream sends them to rageshake.schildi.chat).
     */
    val BUG_REPORT_URL: String? = null
}
