/*
 * NowMe: drives the Rust SDK's search backfill for one session.
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 * Please see LICENSE files in the repository root for full details.
 */

package chat.schildi.matrixsdk.nowme.search

import chat.schildi.matrixsdk.StaticRevengeSdkConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.SearchBackfillProgressListener
import timber.log.Timber
import uniffi.matrix_sdk.SearchBackfillDepth
import uniffi.matrix_sdk.SearchBackfillPhase
import uniffi.matrix_sdk.SearchBackfillProgress
import uniffi.matrix_sdk.SearchBackfillStrategy
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Backfill progress, independent of the FFI types. */
data class NowMeBackfillProgress(
    val reindexing: Boolean,
    val totalRooms: Int,
    val step: Int,
    val totalSteps: Int,
    val roomsInStep: Int,
    val roomsDoneInStep: Int,
    val weeksDone: Int,
    val maxWeeks: Int,
) {
    /** Overall completion of the sweeps, 0.0 to 1.0 (0 while reindexing). */
    val fraction: Float
        get() = when {
            reindexing -> 0f
            totalSteps == 0 -> 1f
            else -> {
                val inStep = if (roomsInStep == 0) 1f else roomsDoneInStep.toFloat() / roomsInStep
                ((step - 1).coerceAtLeast(0) + inStep) / totalSteps
            }
        }
}

sealed interface NowMeBackfillState {
    /** Not started yet (waiting for sync to start). */
    data object Idle : NowMeBackfillState

    /** Allowed to run but blocked by the platform policy (metered network, background). */
    data class Waiting(val reason: NowMeBackfillBlockReason) : NowMeBackfillState

    data class Running(val progress: NowMeBackfillProgress?) : NowMeBackfillState

    data class Done(val finishedAtMillis: Long, val weeks: Int) : NowMeBackfillState

    /** Automatic back-pagination is disabled for this client. */
    data object Unavailable : NowMeBackfillState

    data object Failed : NowMeBackfillState
}

/**
 * Runs `Client.runSearchBackfillWithDepth` (NowMe SDK patch) for one session, following
 * [NowMeSearchEnvironment.policy]: starts when sync first reports Running, even if the room list
 * is still incomplete. Pauses (cancels) when the policy
 * blocks it and starts again when allowed. A new run first re-reads the event cache, so a restart
 * costs little network for what was already fetched.
 */
class SearchBackfillController(
    private val client: Client,
    private val scope: CoroutineScope,
    private val isSyncRunning: Flow<Boolean>,
    private val environment: NowMeSearchEnvironment = NowMeSearchEnvironment,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutableState = MutableStateFlow<NowMeBackfillState>(NowMeBackfillState.Idle)
    val state: StateFlow<NowMeBackfillState> = mutableState.asStateFlow()

    /** Bumped to ask for another run after a finished one. */
    private val generation = MutableStateFlow(0)
    private var finishedGeneration = -1
    private var job: Job? = null

    private val paginationEnabled = StaticRevengeSdkConfig.clientCreationSettings?.enableAutomaticBackPagination

    @OptIn(FlowPreview::class)
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            isSyncRunning.first { it }
            NowMeSearchProbe.runFromEnvironment(client, "sync running")
            if (paginationEnabled == false) {
                mutableState.value = NowMeBackfillState.Unavailable
                return@launch
            }
            combine(generation, environment.isNetworkUnmetered, environment.isAppActive) { gen, unmetered, active ->
                gen to environment.policy.blockedReason(unmetered, active)
            }
                .distinctUntilChanged()
                .debounce(5_000L)
                // A transient block can settle back to the already running generation.
                .distinctUntilChanged()
                .collectLatest { (gen, blocked) ->
                    if (gen == finishedGeneration) return@collectLatest
                    if (blocked != null) {
                        Timber.i("NowMeSearch: backfill waiting ($blocked)")
                        mutableState.value = NowMeBackfillState.Waiting(blocked)
                        return@collectLatest
                    }
                    try {
                        runOnce()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.e(e, "NowMeSearch: backfill failed")
                        mutableState.value = NowMeBackfillState.Failed
                    }
                    if (state.value !is NowMeBackfillState.Done) return@collectLatest
                    finishedGeneration = gen
                    NowMeSearchProbe.runFromEnvironment(client, "after backfill")
                }
        }
    }

    /** Retry failures or run again if the last run finished more than [maxAgeMillis] ago (e.g. when search opens). */
    fun rerunIfOlderThan(maxAgeMillis: Long) {
        val current = state.value
        if (current is NowMeBackfillState.Failed ||
            (current is NowMeBackfillState.Done && clock() - current.finishedAtMillis > maxAgeMillis)
        ) {
            generation.value++
        }
    }

    private suspend fun runOnce() {
        val policy = environment.policy
        val started = clock()
        val last = AtomicReference<SearchBackfillProgress?>(null)
        val lastLoggedStep = AtomicInteger(-1)
        mutableState.value = NowMeBackfillState.Running(null)
        Timber.i("NowMeSearch: backfill start, ${policy.maxWeeks} weeks, ${policy.weeksPerStep} per step")

        val listener = object : SearchBackfillProgressListener {
            private var active = true

            @Synchronized
            fun deactivate() {
                active = false
            }

            @Synchronized
            override fun onProgress(progress: SearchBackfillProgress) {
                if (!active) return
                last.set(progress)
                mutableState.value = NowMeBackfillState.Running(progress.toNowMe())
                val step = progress.step.toInt()
                if (progress.phase == SearchBackfillPhase.SWEEPING && lastLoggedStep.getAndSet(step) != step) {
                    Timber.i(
                        "NowMeSearch: backfill step $step/${progress.totalSteps}, " +
                            "${progress.roomsInStep} rooms, ${progress.roomsDrained} drained, " +
                            "${(clock() - started) / 1000}s"
                    )
                }
            }
        }
        val handle = client.runSearchBackfillWithDepth(
            if (policy.foregroundOnly && environment.isAppActive.value) {
                SearchBackfillStrategy.FOREGROUND
            } else {
                SearchBackfillStrategy.BACKGROUND
            },
            SearchBackfillDepth(maxWeeks = policy.maxWeeks.toUInt(), weeksPerStep = policy.weeksPerStep.toUInt()),
            listener,
        )
        try {
            // The task handle has no completion callback: poll it.
            while (!handle.isFinished()) delay(1_000)
        } finally {
            // Cancelled (policy blocked, session closed) or finished: release the task either way.
            listener.deactivate()
            handle.cancel()
            handle.destroy()
        }

        val finished = last.get()?.phase == SearchBackfillPhase.FINISHED
        Timber.i("NowMeSearch: backfill ${if (finished) "done" else "failed"} in ${(clock() - started) / 1000}s")
        mutableState.value = if (finished) {
            NowMeBackfillState.Done(finishedAtMillis = clock(), weeks = policy.maxWeeks)
        } else {
            NowMeBackfillState.Failed
        }
    }
}

private fun SearchBackfillProgress.toNowMe() = NowMeBackfillProgress(
    reindexing = phase == SearchBackfillPhase.REINDEXING,
    totalRooms = totalRooms.toInt(),
    step = step.toInt(),
    totalSteps = totalSteps.toInt(),
    roomsInStep = roomsInStep.toInt(),
    roomsDoneInStep = roomsDoneInStep.toInt(),
    weeksDone = weeksDone.toInt(),
    maxWeeks = maxWeeks.toInt(),
)
