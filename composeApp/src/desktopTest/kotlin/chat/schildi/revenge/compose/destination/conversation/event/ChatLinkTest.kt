package chat.schildi.revenge.compose.destination.conversation.event

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ChatLinkTest {
    @Test fun preservesUrlsAndClassifiesDestinations() {
        fun checkLink(path: String, network: ChatNetwork, group: Boolean) {
            for (prefix in listOf("http://", "https://www.")) {
                val url = prefix + path
                assertEquals(ChatLink(url, network, group), chatLink(url))
            }
        }
        checkLink("signal.me/#p/+123", ChatNetwork.SIGNAL, false)
        checkLink("SIGNAL.me/#eu/Ab_C%2F=", ChatNetwork.SIGNAL, false)
        checkLink("signal.group/#Ab-c", ChatNetwork.SIGNAL, true)
        checkLink("chat.whatsapp.com/AbC?mode=invite", ChatNetwork.WHATSAPP, true)
        checkLink("wa.me/123", ChatNetwork.WHATSAPP, false)
        checkLink("api.whatsapp.com/send?text=a&phone=123", ChatNetwork.WHATSAPP, false)
        for (host in listOf("telegram.dog", "telegram.me", "t.me")) {
            checkLink("$host/User_name", ChatNetwork.TELEGRAM, false)
            checkLink("$host/channel/42", ChatNetwork.TELEGRAM, true)
            checkLink("$host/+Ab_c", ChatNetwork.TELEGRAM, true)
            checkLink("$host/joinchat/Ab-c", ChatNetwork.TELEGRAM, true)
        }
    }

    @Test fun ignoresOtherHostsAndActions() {
        for (path in listOf("signal.me.evil.com/#p/123", "signal.me/#eu/", "signal.group/#",
            "t.me@evil.com/name", "evil.com@t.me/name", "wa.me/me", "api.whatsapp.com/send?otherphone=1",
            "chat.whatsapp.com/", "t.me/joinchat", "t.me/name/post")) {
            assertNull(chatLink("https://$path"), path)
        }
        for (name in listOf("share", "addstickers", "iv", "proxy", "socks", "boost")) {
            assertNull(chatLink("https://t.me/$name?x=1"))
        }
        assertNull(chatLink("ftp://t.me/name"))
    }

    @Test fun distinctLinksInMessageOrder() {
        val urls = listOf("https://signal.group/#Ab", "http://wa.me/123", "https://t.me/user")
        val body = "(${urls.first()}), ${urls.joinToString(" ")} https://t.me/extra."
        assertEquals(urls, chatLinks(body).map { it.url })
    }
}
