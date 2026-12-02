package com.sky.log.data

import android.os.Handler
import android.os.Looper
import com.sky.log.util.LogParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicLong

/**
 * In-process ring buffer for captured log lines.
 *
 * logcat is bursty; lines are parsed off the service thread, collected for ~90 ms and then
 * published as one immutable list. This keeps Compose recompositions and flow emissions low
 * even when a noisy process writes hundreds of lines per second.
 */
object LogRepository {

    private const val MAX_PENDING = 8_000
    private const val FLUSH_DELAY_MS = 90L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val pending = ArrayDeque<LogLine>()
    private val nextId = AtomicLong(0L)

    private val _lines = MutableStateFlow<List<LogLine>>(emptyList())
    val lines: StateFlow<List<LogLine>> = _lines.asStateFlow()

    private val _stats = MutableStateFlow(LogStats())
    val stats: StateFlow<LogStats> = _stats.asStateFlow()

    private var maxLines: Int = 12_000
    private var flushScheduled = false
    private var captured: Long = 0L
    private var dropped: Long = 0L
    private var lastLineAt: Long = 0L

    private val flushRunnable = Runnable { flush() }

    fun setMaxLines(value: Int) {
        val safe = value.coerceIn(1_000, 200_000)
        if (safe == maxLines) return
        maxLines = safe
        val current = _lines.value
        if (current.size > safe) {
            val overflow = current.size - safe
            synchronized(lock) { dropped += overflow }
            val trimmed = current.subList(current.size - safe, current.size)
            _lines.value = ArrayList(trimmed)
        }
        publishStats()
    }

    fun appendRawBatch(rawLines: List<String>) {
        if (rawLines.isEmpty()) return
        val now = System.currentTimeMillis()
        val parsed = ArrayList<LogLine>(rawLines.size)
        for (line in rawLines) {
            if (line.isBlank()) continue
            // logcat divider banners are not application output.
            if (line.startsWith("--------- beginning of")) continue
            parsed.add(LogParser.parse(line, nextId.incrementAndGet()))
        }
        if (parsed.isEmpty()) return

        synchronized(lock) {
            pending.addAll(parsed)
            captured += parsed.size
            lastLineAt = now
            while (pending.size > MAX_PENDING) {
                pending.removeFirst()
                dropped++
            }
        }
        scheduleFlush()
    }

    private fun scheduleFlush() {
        if (flushScheduled) return
        flushScheduled = true
        mainHandler.postDelayed(flushRunnable, FLUSH_DELAY_MS)
    }

    private fun flush() {
        val batch: List<LogLine>
        val statsSnapshot: Triple<Long, Long, Long>
        synchronized(lock) {
            flushScheduled = false
            if (pending.isEmpty()) {
                publishStats()
                return
            }
            batch = ArrayList(pending)
            pending.clear()
            statsSnapshot = Triple(captured, dropped, lastLineAt)
        }

        val current = _lines.value
        val merged = ArrayList<LogLine>(current.size + batch.size)
        merged.addAll(current)
        merged.addAll(batch)

        val overflow = merged.size - maxLines
        if (overflow > 0) {
            synchronized(lock) { dropped += overflow }
            _lines.value = ArrayList(merged.subList(overflow, merged.size))
        } else {
            _lines.value = merged
        }

        val droppedSnapshot = synchronized(lock) { dropped }
        _stats.value = LogStats(
            captured = statsSnapshot.first,
            dropped = droppedSnapshot,
            buffered = _lines.value.size,
            maxLines = maxLines,
            lastLineAt = statsSnapshot.third,
        )
    }

    private fun publishStats() {
        _stats.value = LogStats(
            captured = captured,
            dropped = dropped,
            buffered = _lines.value.size,
            maxLines = maxLines,
            lastLineAt = lastLineAt,
        )
    }

    fun clear() {
        mainHandler.removeCallbacks(flushRunnable)
        synchronized(lock) {
            flushScheduled = false
            pending.clear()
            captured = 0L
            dropped = 0L
            lastLineAt = 0L
        }
        _lines.value = emptyList()
        _stats.value = LogStats(maxLines = maxLines)
    }

    fun snapshot(): List<LogLine> {
        flushNow()
        return _lines.value
    }

    fun flushNow() {
        mainHandler.removeCallbacks(flushRunnable)
        flush()
    }
}

object CaptureRepository {
    private val _state = MutableStateFlow(CaptureState())
    val state: StateFlow<CaptureState> = _state.asStateFlow()

    fun update(transform: (CaptureState) -> CaptureState) {
        _state.value = transform(_state.value)
    }

    fun set(state: CaptureState) {
        _state.value = state
    }

    fun idle(message: String? = null) {
        _state.value = CaptureState(phase = CapturePhase.IDLE, message = message)
    }
}
