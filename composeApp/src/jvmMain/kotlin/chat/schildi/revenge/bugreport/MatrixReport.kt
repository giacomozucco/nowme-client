package chat.schildi.revenge.bugreport

import io.element.android.libraries.sessionstorage.api.SessionData
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.UUID

internal fun useMatrixReport(url: String?) = url.isNullOrBlank()

internal fun joinedBugRoom(data: JsonObject, joined: JsonArray): String? =
    (data["room_id"] as? JsonPrimitive)?.content?.takeIf { it.startsWith("!") && JsonPrimitive(it) in joined }

// Synchronous client-server calls on BugReporter’s IO dispatcher.
internal class MatrixReport(private val http: OkHttpClient, private val session: SessionData) {
    private fun call(
        vararg path: String,
        method: String = "GET",
        body: RequestBody? = null,
        missingAllowed: Boolean = false,
    ): JsonObject {
        val url = session.homeserverUrl.toHttpUrl().newBuilder().addPathSegment("_matrix")
        path.forEach { url.addPathSegment(it) }
        val request = Request.Builder().url(url.build())
            .header("Authorization", "Bearer ${session.accessToken}")
            .method(method, body).build()
        http.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (missingAllowed && response.code == 404) return buildJsonObject {}
            check(response.isSuccessful) {
                val reason = runCatching { Json.parseToJsonElement(raw).jsonObject["error"]?.jsonPrimitive?.content }.getOrNull()
                "Matrix HTTP ${response.code} ${reason.orEmpty().take(140)}"
            }
            return Json.parseToJsonElement(raw).jsonObject
        }
    }

    private fun JsonObject.body() = toString().toRequestBody("application/json".toMediaType())

    private fun safeRoom(id: String): Boolean {
        val path = arrayOf("client", "v3", "rooms", id)
        val members = call(*path, "joined_members").getValue("joined").jsonObject
        if (members.keys != setOf(session.userId)) return false
        val rules = call(*path, "state", "m.room.join_rules", missingAllowed = true)
        return rules["join_rule"] == JsonPrimitive("invite") &&
            call(*path, "state", "m.room.encryption", missingAllowed = true).isEmpty()
    }

    private fun room(): String {
        val account = arrayOf("client", "v3", "user", session.userId, "account_data", "chat.nowme.bug_room")
        val data = call(*account, missingAllowed = true)
        if ("room_id" in data) {
            val joined = call("client", "v3", "joined_rooms").getValue("joined_rooms").jsonArray
            joinedBugRoom(data, joined)?.takeIf { safeRoom(it) }?.let { return it }
        }
        val options = buildJsonObject {
            put("name", "NowMe bug")
            put("visibility", "private")
            put("preset", "private_chat")
        }
        val id = call("client", "v3", "createRoom", method = "POST", body = options.body())
            .getValue("room_id").jsonPrimitive.content
        check(safeRoom(id)) { "Room is not private, or is encrypted" }
        call(*account, method = "PUT", body = buildJsonObject { put("room_id", id) }.body())
        return id
    }

    fun send(text: String, files: List<File>) {
        val id = room()
        fun sendEvent(content: JsonObject) {
            val response = call("client", "v3", "rooms", id, "send", "m.room.message", UUID.randomUUID().toString(), // NowMe
                method = "PUT", body = content.body())
            val eventId = response["event_id"] as? JsonPrimitive // NowMe
            check(eventId != null && eventId.isString && eventId.content.isNotBlank()) { // NowMe
                "Invio non confermato da Matrix (event_id mancante o non valido). Controlla la stanza NowMe bug prima di riprovare." // NowMe
            } // NowMe
        }
        sendEvent(buildJsonObject {
            put("msgtype", "m.text")
            put("body", text)
        })
        var remaining = RageshakeConfig.MAX_LOG_UPLOAD_SIZE
        for (file in files) {
            if (file.length() > remaining) continue
            remaining -= file.length()
            val mime = "application/gzip"
            val upload = call("media", "v3", "upload", method = "POST", body = file.asRequestBody(mime.toMediaType()))
            sendEvent(buildJsonObject {
                put("msgtype", "m.file")
                put("body", file.name)
                put("url", upload.getValue("content_uri"))
                putJsonObject("info") {
                    put("size", file.length())
                    put("mimetype", mime)
                }
            })
        }
    }
}
