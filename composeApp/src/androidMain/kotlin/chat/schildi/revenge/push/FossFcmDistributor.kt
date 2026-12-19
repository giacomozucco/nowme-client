package chat.schildi.revenge.push

import chat.schildi.revenge.nowme.NowMeConfig
import org.unifiedpush.android.embedded_fcm_distributor.EmbeddedDistributorReceiver
import org.unifiedpush.android.embedded_fcm_distributor.Gateway

class FossFcmDistributor : EmbeddedDistributorReceiver() {
    override val gateway = object : Gateway {
        override val vapid = NowMeConfig.FCM_GATEWAY_VAPID_PUBLIC_KEY

        override fun getEndpoint(token: String): String = NowMeConfig.fcmGatewayEndpoint(token)
    }
}
