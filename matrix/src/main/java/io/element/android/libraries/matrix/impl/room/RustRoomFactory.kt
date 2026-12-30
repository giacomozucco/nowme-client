/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.matrix.impl.room

import chat.schildi.matrixsdk.ScTimelineFilterSettings
import io.element.android.appconfig.TimelineConfig
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.featureflag.api.FeatureFlagService
import io.element.android.libraries.featureflag.api.FeatureFlags
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.notificationsettings.NotificationSettingsService
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomMembershipObserver
import io.element.android.libraries.matrix.api.roomlist.RoomListService
import io.element.android.libraries.matrix.api.roomlist.awaitLoaded
import io.element.android.libraries.matrix.impl.room.join.map
import io.element.android.libraries.matrix.impl.room.preview.RoomPreviewInfoMapper
import io.element.android.libraries.matrix.impl.roomlist.roomOrNull
import io.element.android.services.analytics.api.AnalyticsLongRunningTransaction
import io.element.android.services.analytics.api.AnalyticsService
import io.element.android.services.analytics.api.recordTransaction
import io.element.android.services.analyticsproviders.api.recordChildTransaction
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.DateDividerMode
import org.matrix.rustcomponents.sdk.Membership
import org.matrix.rustcomponents.sdk.Room
import org.matrix.rustcomponents.sdk.RoomInfo
import org.matrix.rustcomponents.sdk.TimelineConfiguration
import org.matrix.rustcomponents.sdk.TimelineFocus
import timber.log.Timber
import uniffi.matrix_sdk_base.EncryptionState
import uniffi.matrix_sdk_ui.TimelineReadReceiptTracking
import java.util.concurrent.atomic.AtomicBoolean
import org.matrix.rustcomponents.sdk.RoomListService as InnerRoomListService

class RustRoomFactory(
    private val sessionId: SessionId,
    private val deviceId: DeviceId,
    private val notificationSettingsService: NotificationSettingsService,
    private val sessionCoroutineScope: CoroutineScope,
    private val dispatchers: CoroutineDispatchers,
    private val systemClock: SystemClock,
    private val roomContentForwarder: RoomContentForwarder,
    private val roomListService: RoomListService,
    private val innerRoomListService: InnerRoomListService,
    private val roomSyncSubscriber: RoomSyncSubscriber,
    private val timelineEventFilterFactory: TimelineEventFilterFactory,
    private val featureFlagService: FeatureFlagService,
    private val roomMembershipObserver: RoomMembershipObserver,
    private val roomInfoMapper: RoomInfoMapper,
    private val analyticsService: AnalyticsService,
    recentRoomCapacity: Int = 8,
) {
    private val dispatcher = dispatchers.computation.limitedParallelism(1)
    private val recent = RecentRooms(dispatchers.io, capacity = recentRoomCapacity)
    private class Gate {
        val mutex = Mutex()
        var users = 0
    }
    private val gates = mutableMapOf<RoomId, Gate>()

    private suspend fun serializedForRoom(id: RoomId, block: suspend () -> Unit) {
        val gate = synchronized(gates) { gates.getOrPut(id) { Gate() }.also { it.users++ } }
        try {
            gate.mutex.withLock { block() }
        } finally {
            synchronized(gates) {
                gate.users--
                if (gate.users == 0) gates.remove(id)
            }
        }
    }

    init {
        sessionCoroutineScope.launch(dispatchers.io) {
            io.element.android.libraries.matrix.api.RecentRoomMemory.trims.collect { recent.clear() }
        }
    }

    suspend fun recentRoom(
        id: RoomId, settings: ScTimelineFilterSettings, invalidate: Boolean, mark: (String) -> Unit,
    ): JoinedRoom? {
        val context = currentCoroutineContext()
        context.ensureActive()
        if (isDestroyed.get()) {
            Timber.d("Room factory is destroyed, returning null for $id")
            return null
        }
        var lease: JoinedRoom? = null
        val lookup = CoroutineScope(context + supervisorJob + dispatchers.io).async {
            mark("dispatch")
            serializedForRoom(id) {
                mark("lock")
                if (isDestroyed.get()) {
                    Timber.d("Room factory is destroyed, returning null for $id")
                    return@serializedForRoom
                }
                if (invalidate) recent.remove(id)
                mark("awaitStart")
                val sdk = awaitRoomInRoomList(id) ?: run {
                    recent.remove(id)
                    return@serializedForRoom
                }
                var transferred = false
                try {
                    mark("roomList")
                    val info = sdk.roomInfo()
                    if (info.membership != Membership.JOINED) {
                        recent.remove(id)
                        return@serializedForRoom
                    }
                    val hide = settings.preferHideThreadedEvents ?: featureFlagService.isFeatureEnabled(FeatureFlags.Threads)
                    val encrypted = when (info.encryptionState) {
                        EncryptionState.ENCRYPTED -> true
                        EncryptionState.NOT_ENCRYPTED -> false
                        EncryptionState.UNKNOWN -> null
                    }
                    val key = RecentRooms.Key(settings, hide, info.joinRule?.map(), encrypted)
                    lease = recent.borrow(id, key)
                    if (lease == null) {
                        val owner = createJoined(sdk, info, settings, hide, mark).joinedRoom
                        transferred = true
                        lease = recent.insert(owner, key)
                        mark("miss")
                    } else {
                        mark("hit")
                    }
                } finally {
                    if (!transferred) sdk.destroy()
                }
            }
        }
        try {
            lookup.await()
            return lease
        } catch (failure: Throwable) {
            // Cancellation can race delivery across dispatchers.
            withContext(NonCancellable) { lookup.cancelAndJoin() }
            lease?.close()
            if (failure is CancellationException && isDestroyed.get() && context.isActive) {
                return null
            }
            throw failure
        }
    }

    private suspend fun createJoined(
        sdkRoom: Room,
        roomInfo: RoomInfo,
        scTimelineFilterSettings: ScTimelineFilterSettings?,
        hideThreadedEvents: Boolean,
        mark: (String) -> Unit,
    ): GetRoomResult.Joined {
        val parentTransaction = analyticsService.getLongRunningTransaction(AnalyticsLongRunningTransaction.OpenRoom)
        return analyticsService.recordTransaction(
            name = "Get joined room",
            operation = "RustRoomFactory.getJoinedRoomOrPreview",
            parentTransaction = parentTransaction,
        ) { transaction ->
            // Init the live timeline in the SDK from the Room
            val timeline = if (scTimelineFilterSettings == null) null else transaction.recordChildTransaction(
                operation = "sdkRoom.timelineWithConfiguration",
                description = "Get timeline from the SDK",
            ) {
                val isEncrypted = when (roomInfo.encryptionState) {
                    EncryptionState.ENCRYPTED -> true
                    EncryptionState.NOT_ENCRYPTED -> false
                    EncryptionState.UNKNOWN -> null
                }
                val timelineFilter = timelineEventFilterFactory.create(
                    hideMembershipInPublicChats = !scTimelineFilterSettings.showMembershipEventsInPublicRooms,
                    joinRule = roomInfo.joinRule?.map(),
                    isEncrypted = isEncrypted,
                    excludedStateTypes = TimelineConfig.excludedEvents,
                )
                mark("timelineStart")
                sdkRoom.timelineWithConfiguration(
                    TimelineConfiguration(
                        focus = TimelineFocus.Live(hideThreadedEvents = hideThreadedEvents),
                        //filter = timelineFilter?.let(TimelineFilter::EventFilter) ?: TimelineFilter.All,
                        filter = timelineFilter.scTimelineFilter(scTimelineFilterSettings),
                        internalIdPrefix = "live",
                        dateDividerMode = DateDividerMode.DAILY,
                        trackReadReceipts = if (scTimelineFilterSettings.showHiddenEvents) TimelineReadReceiptTracking.ALL_EVENTS else TimelineReadReceiptTracking.MESSAGE_LIKE_EVENTS,
                        reportUtds = false,
                    )
                ).also { mark("timelineEnd") }
            }

            GetRoomResult.Joined(
                JoinedRustRoom(
                    baseRoom = getBaseRoom(sdkRoom, roomInfo),
                    notificationSettingsService = notificationSettingsService,
                    roomContentForwarder = roomContentForwarder,
                    liveInnerTimeline = timeline,
                    coroutineDispatchers = dispatchers,
                    systemClock = systemClock,
                    featureFlagService = featureFlagService,
                )
            )
        }
    }

    private val supervisorJob = SupervisorJob() // SC: don't need mutex for everything, if all we need is checking for destroy
    private val isDestroyed: AtomicBoolean = AtomicBoolean(false)

    // SC: supervisor / cancellable + join, instead of mutex. Name is not exactly correct but allows us to keep return@block names the same
    private suspend fun <T> withLock(block: suspend () -> T): T {
        val callerContext = currentCoroutineContext()
        callerContext.ensureActive()
        val lookup = CoroutineScope(callerContext + supervisorJob + dispatcher).async { block() }
        try {
            return lookup.await()
        } finally {
            // Propagate caller cancellations
            lookup.cancel()
        }
    }

    suspend fun destroy() {
        withContext(NonCancellable + dispatcher) {
            Timber.d("Destroying room factory")
            isDestroyed.set(true)
            supervisorJob.cancelAndJoin()
            recent.shutdown()
        }
    }

    suspend fun getBaseRoom(roomId: RoomId): RustBaseRoom? /*= withContext(dispatcher)*/ {
        return /*mutex.*/withLock {
            if (isDestroyed.get()) {
                Timber.d("Room factory is destroyed, returning null for $roomId")
                return@withLock null
            }
            val room = awaitRoomInRoomList(roomId) ?: return@withLock null
            getBaseRoom(sdkRoom = room, roomInfo = room.roomInfo())
        }
    }

    private fun getBaseRoom(sdkRoom: Room, roomInfo: RoomInfo) = RustBaseRoom(
        sessionId = sessionId,
        deviceId = deviceId,
        innerRoom = sdkRoom,
        coroutineDispatchers = dispatchers,
        roomSyncSubscriber = roomSyncSubscriber,
        roomMembershipObserver = roomMembershipObserver,
        roomInfoMapper = roomInfoMapper,
        initialRoomInfo = roomInfoMapper.map(roomInfo),
        sessionCoroutineScope = sessionCoroutineScope,
    )

    suspend fun getJoinedRoomOrPreview(roomId: RoomId, serverNames: List<String>, /* SC */ scTimelineFilterSettings: ScTimelineFilterSettings?): GetRoomResult? /*= withContext(dispatcher)*/ {
        return /*mutex.*/withLock {
            if (isDestroyed.get()) {
                Timber.d("Room factory is destroyed, returning null for $roomId")
                return@withLock null
            }

            val sdkRoom = awaitRoomInRoomList(roomId) ?: return@withLock null
            val roomInfo = sdkRoom.roomInfo()

            val parentTransaction = analyticsService.getLongRunningTransaction(AnalyticsLongRunningTransaction.OpenRoom)

            if (roomInfo.membership == Membership.JOINED) {
                createJoined(sdkRoom, roomInfo, scTimelineFilterSettings,
                    scTimelineFilterSettings?.preferHideThreadedEvents ?: featureFlagService.isFeatureEnabled(FeatureFlags.Threads)) {}
            } else {
                analyticsService.recordTransaction(
                    name = "Get preview of room",
                    operation = "RustRoomFactory.getJoinedRoomOrPreview",
                    parentTransaction = parentTransaction,
                ) {
                    val preview = try {
                        sdkRoom.previewRoom(via = serverNames)
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e // SC
                        Timber.e(e, "Failed to get room preview for $roomId")
                        return@recordTransaction null
                    }

                    GetRoomResult.NotJoined(
                        NotJoinedRustRoom(
                            sessionId = sessionId,
                            localRoom = getBaseRoom(sdkRoom, roomInfo),
                            previewInfo = RoomPreviewInfoMapper.map(preview.info()),
                            dispatcher = dispatcher,
                        )
                    )
                }
            }
        }
    }

    /**
     * Get the Rust room for a room, retrying after the room list is loaded if necessary.
     */
    private suspend fun awaitRoomInRoomList(roomId: RoomId): Room? {
        var sdkRoom = innerRoomListService.roomOrNull(roomId)
        if (sdkRoom == null) {
            // ... otherwise, lets wait for the SS to load all rooms and check again.
            roomListService.allRooms.awaitLoaded()
            sdkRoom = innerRoomListService.roomOrNull(roomId)
        }

        if (sdkRoom == null) {
            Timber.d("Room not found for $roomId")
            return null
        }

        return sdkRoom
    }
}

sealed interface GetRoomResult {
    data class Joined(val joinedRoom: JoinedRoom) : GetRoomResult
    data class NotJoined(val notJoinedRoom: NotJoinedRustRoom) : GetRoomResult

    val room: BaseRoom?
        get() = when (this) {
            is Joined -> joinedRoom
            is NotJoined -> notJoinedRoom.localRoom
        }
}
