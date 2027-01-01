package chat.schildi.revenge.model.conversation

import io.element.android.libraries.matrix.api.exception.ClientException
import io.element.android.libraries.matrix.api.exception.ErrorKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

const val REPLY_THREAD_MAX_INDENT_DEPTH = 4
const val REPLY_THREAD_DEFAULT_MAX_ANCESTORS = 100

data class ReplyTreeInput(
    val eventId: String,
    val parentId: String?,
    val timestamp: Long?,
    val timelineOrder: Int = 0,
)

data class ReplyTreeRow(
    val eventId: String,
    val depth: Int,
    val isFocus: Boolean,
    val isMissing: Boolean = false,
) {
    fun clampedIndentDepth(maxDepth: Int = REPLY_THREAD_MAX_INDENT_DEPTH): Int =
        depth.coerceIn(0, maxDepth)
}

data class RawEventMeta(
    val inReplyToEventId: String?,
    val timestamp: Long?,
    val senderId: String?,
    val isRedacted: Boolean,
    val isEncrypted: Boolean,
    val isThreadFallback: Boolean = false,
)

/**
 * Builds the flat display list for a plain-reply (`m.in_reply_to`) thread centered on [focusEventId]:
 * 1. Ancestors of [focusEventId] up to the oldest known root (oldest on top). Missing parents are
 *    emitted as placeholder rows (`isMissing = true`) instead of dropping the chain.
 * 2. [focusEventId] itself (`isFocus = true`).
 * 3. All direct and indirect replies to [focusEventId] in DFS pre-order with siblings sorted
 *    chronologically (timestamp, then timeline order, then eventId).
 *
 * Cycles in either direction are broken cleanly via the shared visited set.
 */
fun buildReplyThreadTree(
    focusEventId: String,
    nodes: Map<String, ReplyTreeInput>,
    maxAncestors: Int = REPLY_THREAD_DEFAULT_MAX_ANCESTORS,
): List<ReplyTreeRow> {
    val visited = mutableSetOf(focusEventId)
    val ancestorChain = ArrayDeque<Pair<String, Boolean>>() // (eventId, isMissing)

    var currentId = focusEventId
    var steps = 0
    while (steps < maxAncestors) {
        val parentId = nodes[currentId]?.parentId ?: break
        if (!visited.add(parentId)) {
            // Cycle detected; stop walking up without duplicating the node.
            break
        }
        val parentExists = parentId in nodes
        ancestorChain.addFirst(parentId to !parentExists)
        if (!parentExists) {
            break
        }
        currentId = parentId
        steps++
    }

    val result = mutableListOf<ReplyTreeRow>()
    ancestorChain.forEachIndexed { index, (id, isMissing) ->
        result += ReplyTreeRow(
            eventId = id,
            depth = index,
            isFocus = false,
            isMissing = isMissing,
        )
    }

    val focusDepth = ancestorChain.size
    result += ReplyTreeRow(
        eventId = focusEventId,
        depth = focusDepth,
        isFocus = true,
        isMissing = focusEventId !in nodes,
    )

    val childrenByParent = mutableMapOf<String, MutableList<ReplyTreeInput>>()
    for (node in nodes.values) {
        val parentId = node.parentId ?: continue
        childrenByParent.getOrPut(parentId) { mutableListOf() }.add(node)
    }
    val childOrder = compareBy<ReplyTreeInput>(
        { it.timestamp ?: Long.MAX_VALUE },
        { it.timelineOrder },
        { it.eventId },
    )
    for (children in childrenByParent.values) {
        children.sortWith(childOrder)
    }

    // Iterative DFS pre-order so every child immediately follows its parent, avoiding recursion depth limits.
    val emitted = mutableSetOf<String>()
    for (row in result) {
        emitted.add(row.eventId)
    }
    val dfsStack = ArrayDeque<Pair<String, Int>>()
    val rootChildren = childrenByParent[focusEventId].orEmpty()
    for (i in rootChildren.lastIndex downTo 0) {
        val child = rootChildren[i]
        if (child.eventId !in emitted) {
            dfsStack.addLast(child.eventId to (focusDepth + 1))
        }
    }
    while (dfsStack.isNotEmpty()) {
        val (nodeId, depth) = dfsStack.removeLast()
        if (!emitted.add(nodeId)) continue
        result += ReplyTreeRow(
            eventId = nodeId,
            depth = depth,
            isFocus = false,
            isMissing = false,
        )
        val children = childrenByParent[nodeId] ?: continue
        for (i in children.lastIndex downTo 0) {
            val child = children[i]
            if (child.eventId !in emitted) {
                dfsStack.addLast(child.eventId to (depth + 1))
            }
        }
    }

    return result
}

fun parseRawEventMeta(rawJson: String?): RawEventMeta? {
    if (rawJson.isNullOrBlank()) return null
    return try {
        val obj = Json.parseToJsonElement(rawJson).jsonObject
        val content = obj["content"]?.jsonObject
        val relation = content?.get("m.relates_to")?.jsonObject
        val fallback = relation?.get("rel_type")?.jsonPrimitive?.contentOrNull == "m.thread" &&
            relation?.get("is_falling_back")?.jsonPrimitive?.booleanOrNull == true
        val inReplyToEventId = relation
            ?.get("m.in_reply_to")?.jsonObject
            ?.get("event_id")?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }
        val timestamp = obj["origin_server_ts"]?.jsonPrimitive?.longOrNull
        val senderId = obj["sender"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val type = obj["type"]?.jsonPrimitive?.contentOrNull
        val isEncrypted = type == "m.room.encrypted"
        val isRedacted = obj["unsigned"]?.jsonObject?.get("redacted_because") != null
        RawEventMeta(
            inReplyToEventId = inReplyToEventId.takeUnless { fallback },
            isThreadFallback = fallback,
            timestamp = timestamp,
            senderId = senderId,
            isRedacted = isRedacted,
            isEncrypted = isEncrypted,
        )
    } catch (_: Throwable) {
        null
    }
}

fun parseInReplyToEventId(rawJson: String?): String? = parseRawEventMeta(rawJson)?.inReplyToEventId

private val eventNotFoundPattern = Regex("""\bM_NOT_FOUND\b""", RegexOption.IGNORE_CASE)

/**
 * Returns true only when the homeserver explicitly reported that the event does not exist
 * (`M_NOT_FOUND`), so transient network/server errors are not cached as permanently missing.
 */
internal fun isEventNotFoundError(error: Throwable?, detailsErrorMessage: String? = null): Boolean = when (error) {
    is ClientException.MatrixApi -> error.kind == ErrorKind.NotFound
    else -> eventNotFoundPattern.containsMatchIn(error?.toString().orEmpty()) ||
        eventNotFoundPattern.containsMatchIn(detailsErrorMessage.orEmpty())
}
