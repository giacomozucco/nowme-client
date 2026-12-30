package io.element.android.libraries.matrix.impl.room

import chat.schildi.matrixsdk.ScTimelineFilterSettings
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.join.JoinRule
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

internal class RecentRooms(private val dispatcher: CoroutineDispatcher, private val capacity: Int) {
    data class Key(
        val settings: ScTimelineFilterSettings,
        val hideThreads: Boolean,
        val joinRule: JoinRule?,
        val encrypted: Boolean?,
    )

    // Native closes can be slow. Drain them before destroying the client, even if
    // logout has already cancelled the session scope.
    private val cleanupJob = SupervisorJob()
    private val cleanup = CoroutineScope(dispatcher + cleanupJob)

    private class Entry(val room: JoinedRoom, val key: Key) {
        var borrowers = 0
        var retired = false
    }

    private val owners = mutableSetOf<Entry>()
    private val rooms = LinkedHashMap<RoomId, Entry>(16, 0.75f, true)

    @Synchronized
    fun borrow(id: RoomId, key: Key): JoinedRoom? {
        val entry = rooms[id] ?: return null
        if (entry.key != key) {
            remove(id)
            return null
        }
        return lease(entry)
    }

    @Synchronized
    fun insert(room: JoinedRoom, key: Key): JoinedRoom {
        val id = room.roomId
        remove(id)
        val entry = Entry(room, key)
        owners.add(entry)
        rooms[id] = entry
        val result = lease(entry)
        if (rooms.size > capacity) remove(rooms.keys.first())
        room.roomCoroutineScope.launch(dispatcher) {
            // Keeps the SDK diff subscriber and replay alive without running UI post-processors.
            room.liveTimeline.onSyncedEventReceived.collect {}
        }
        room.roomCoroutineScope.launch(dispatcher) {
            room.roomInfoFlow.first {
                it.currentUserMembership != CurrentUserMembership.JOINED ||
                    it.joinRule != key.joinRule || it.isEncrypted != key.encrypted
            }
            synchronized(this@RecentRooms) {
                if (rooms.entries.any { it.value === entry }) remove(id)
            }
        }
        return result
    }

    private fun lease(entry: Entry): JoinedRoom {
        entry.borrowers++
        return object : JoinedRoom by entry.room {
            private val released = AtomicBoolean()
            override fun close() = destroy()
            override fun destroy() {
                if (!released.compareAndSet(false, true)) return
                synchronized(this@RecentRooms) {
                    if (--entry.borrowers == 0 && entry.retired) dispose(entry)
                }
            }
        }
    }

    @Synchronized
    fun remove(id: RoomId) {
        val entry = rooms.remove(id) ?: return
        entry.retired = true
        if (entry.borrowers == 0) dispose(entry)
    }

    private fun dispose(entry: Entry) {
        if (owners.remove(entry)) cleanup.launch { entry.room.close() }
    }

    // At session shutdown even outstanding leases are unusable. Late releases are harmless.
    suspend fun shutdown() {
        synchronized(this) {
            rooms.clear()
            owners.toList().forEach(::dispose)
            cleanupJob.complete()
        }
        cleanupJob.join()
    }

    @Synchronized
    fun clear() = rooms.keys.toList().forEach(::remove)
}
