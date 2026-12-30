package chat.schildi.revenge.model.conversation

import co.touchlab.kermit.Logger

internal class OpenTrace(private val start: Long) {
    private val times = linkedMapOf<String, Long>()
    private var done = false

    @Synchronized
    fun mark(stage: String) {
        if (done || stage in times) return
        times[stage] = (System.nanoTime() - start) / 1_000_000
        if ("visible" in times && "openingEnd" in times) finish()
    }

    @Synchronized
    fun finish() {
        if (done) return
        done = true
        fun duration(from: String, to: String): Long? {
            val begin = times[from] ?: return null
            return times[to]?.minus(begin)
        }
        Logger.withTag("NowMeOpen").i(
            "tap_ms=0 " + times.entries.joinToString(" ") { "${it.key}_ms=${it.value}" } +
                " lockWait_ms=${duration("dispatch", "lock")} awaitRoomInRoomList_ms=${duration("awaitStart", "roomList")}" +
                " timelineWithConfiguration_ms=${duration("timelineStart", "timelineEnd")}"
        )
    }
}
