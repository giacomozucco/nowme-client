package chat.schildi.revenge.compose.destination.conversation.event

import java.net.URI

internal enum class ChatNetwork { SIGNAL, WHATSAPP, TELEGRAM }
internal data class ChatLink(val url: String, val network: ChatNetwork, val group: Boolean)

private val telegramActions = setOf("share", "addstickers", "iv", "proxy", "socks", "boost", "joinchat")
private val number = Regex("""\+?[0-9]+""")
private val code = Regex("[a-zA-Z0-9_-]+")
private val telegramName = Regex("[a-zA-Z0-9_]+")
private val webUrl = Regex("""(?i)\bhttps?://[^\s<>"']+""")

internal fun chatLinks(text: String) = webUrl.findAll(text)
    .mapNotNull { chatLink(it.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}')) }
    .distinct().take(3).toList()

internal fun chatLink(url: String): ChatLink? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if (uri.scheme?.lowercase() !in listOf("http", "https") || uri.rawAuthority != uri.host) return null
    val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
    val path = uri.rawPath.removePrefix("/").removeSuffix("/")
    val fragment = uri.rawFragment.orEmpty()
    return when (host) {
        "signal.me" -> if (path.isEmpty() && (fragment.startsWith("p/") || fragment.startsWith("eu/")) &&
            fragment.substringAfter('/').isNotEmpty()) ChatLink(url, ChatNetwork.SIGNAL, false) else null
        "signal.group" -> if (path.isEmpty() && fragment.isNotEmpty()) ChatLink(url, ChatNetwork.SIGNAL, true) else null
        "chat.whatsapp.com" -> if (code.matches(path)) ChatLink(url, ChatNetwork.WHATSAPP, true) else null
        "wa.me" -> if (number.matches(path)) ChatLink(url, ChatNetwork.WHATSAPP, false) else null
        "api.whatsapp.com" -> if (path == "send" && uri.rawQuery.orEmpty().split('&').any {
            it.startsWith("phone=") && number.matches(it.substringAfter('='))
        }) ChatLink(url, ChatNetwork.WHATSAPP, false) else null
        "t.me", "telegram.me", "telegram.dog" -> {
            val name = path.substringBefore('/')
            val group = when {
                path.startsWith("+") && code.matches(path.drop(1)) -> true
                name == "joinchat" && code.matches(path.substringAfter('/', "")) -> true
                name.lowercase() in telegramActions || !telegramName.matches(name) -> return null
                '/' in path -> if (path.substringAfter('/').toLongOrNull()?.let { it > 0 } == true) true else return null
                else -> false
            }
            ChatLink(url, ChatNetwork.TELEGRAM, group)
        }
        else -> null
    }
}
