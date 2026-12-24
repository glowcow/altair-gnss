package dev.glowcow.altairgnss.recording

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.SQLException
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import dev.glowcow.altairgnss.Haptics
import dev.glowcow.altairgnss.R
import dev.glowcow.altairgnss.altimeter.Altimeter
import dev.glowcow.altairgnss.data.SettingsStore
import dev.glowcow.altairgnss.data.tracked
import dev.glowcow.altairgnss.gnss.Fix
import dev.glowcow.altairgnss.gnss.FusedPosition
import dev.glowcow.altairgnss.gnss.GnssMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The running recording as it stands; heights are metres from its zero. */
data class LiveProfile(
    val elapsedMs: Long,
    val gain: Double,
    val loss: Double,
    val lowest: Double?,
    val highest: Double?,
    /** Metres along the ground so far, and the speed now, m/s; null without a fix. */
    val distance: Double,
    val speed: Float?,
    /** The fastest so far and the average while moving, m/s. */
    val maxSpeed: Float?,
    val averageSpeed: Float?,
    /** Time spent moving so far; null until the receiver has given a speed. */
    val movingMs: Long?,
    /** Seconds the fix still has to hold before the recording begins; null once it runs. */
    val waitingSeconds: Int? = null,
    /** While it waits: metres the only position at hand may be off by, when that is too coarse to start on. */
    val coarse: Float? = null,
)

/**
 * Records the altimeter's altitude into a [Track], a point as often as the settings say. The points are
 * written by [RecordingService], which keeps the phone awake for it; this class starts and stops it.
 */
class Recorder(
    private val context: Context,
    private val scope: CoroutineScope,
    private val dao: TrackDao,
    private val altimeter: Altimeter,
    private val gnss: GnssMonitor,
    private val fused: FusedPosition,
    private val settings: SettingsStore,
    private val places: Places,
) {
    /** The recording that runs now. */
    val active: StateFlow<Track?> = dao.observeActive().stateIn(scope, SharingStarted.Eagerly, null)

    private val barometer = altimeter.state.value.hasBarometer

    private val liveState = MutableStateFlow<LiveProfile?>(null)
    val live: StateFlow<LiveProfile?> = liveState

    init {
        // A recording left open by a process that was killed ends at its last point.
        scope.launch { dao.active()?.let { end(it, null) } }
    }

    // A recording that never got an altitude holds nothing worth keeping; false when it was dropped.
    private suspend fun end(track: Track, at: Long?): Boolean {
        val last = dao.lastPointTime(track.id)
        if (last == null) dao.delete(track.id) else dao.close(track.id, maxOf(at ?: last, last))
        return last != null
    }

    fun start(activity: Activity) {
        scope.launch {
            // Without the permission the service may not go to the foreground, and the system then kills the app.
            if (dao.active() != null || context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return@launch
            val track = Track(startedAt = System.currentTimeMillis(), activity = activity.key, geotag = settings.settings.first().networkPosition)
            if (!written { dao.insert(track) }) return@launch
            context.startForegroundService(Intent(context, RecordingService::class.java))
        }
    }

    fun stop() {
        scope.launch {
            val track = dao.active()
            val kept = track?.let { end(it, now()) }
            context.stopService(Intent(context, RecordingService::class.java))
            liveState.value = null
            if (track != null) {
                Haptics.stopped(context)
                places.fill()
            }
            // A recording that vanished from the list says why.
            if (kept == false) withContext(Dispatchers.Main) { Toast.makeText(context, R.string.recording_empty, Toast.LENGTH_LONG).show() }
        }
    }

    // The wall clock as it was when the recording began, run on by a clock nobody sets: points stay in order.
    private var clockOffset: Long? = null

    /** The time of the running recording, epoch milliseconds; the phone's own when nothing is written. */
    fun now(): Long = clockOffset?.let { SystemClock.elapsedRealtime() + it } ?: System.currentTimeMillis()

    suspend fun setActivity(id: Long, activity: Activity) = dao.setActivity(id, activity.key)

    /** Counts heights of the running recording from where the phone is now. */
    fun zeroHere() {
        scope.launch {
            val track = dao.active() ?: return@launch
            altimeter.state.value.altitude?.let { dao.setZero(track.id, it) }
        }
    }

    suspend fun delete(id: Long) = dao.delete(id)

    /** Adds a checkpoint to the running recording at [timeMs], the moment the user asked for it. */
    suspend fun mark(timeMs: Long, label: String) {
        dao.active()?.let { dao.insert(Mark(trackId = it.id, timeMs = timeMs, label = label.trim().take(MAX_LABEL))) }
    }

    suspend fun labelMark(id: Long, label: String) = dao.setMarkLabel(id, label.trim().take(MAX_LABEL))

    suspend fun deleteMark(id: Long) = dao.deleteMark(id)

    private suspend fun written(write: suspend () -> Unit): Boolean = try {
        write()
        true
    } catch (error: SQLException) {
        Log.w("Recorder", "not written", error)
        false
    }

    /** Writes points until cancelled; the service runs it. */
    suspend fun record() {
        val track = dao.active() ?: return
        val climb = Climb()
        val steady = RunningMedian()
        val way = PathLength()
        var first: Double? = null
        var min = Double.MAX_VALUE
        var max = -Double.MAX_VALUE
        var fastest: Float? = null
        var movingSum = 0.0
        var movingCount = 0
        var movingMs: Long? = null
        var lastAt = 0L
        coroutineScope {
            // The altimeter and the receiver run only while their states are collected. With positions
            // wanted the receiver is kept on whatever the altitude comes from, to place the points
            // wherever it has a fix; with them off it is left to the altimeter, which underground
            // works by the barometer alone.
            val sensors = launch { altimeter.state.collect {} }
            var placing = true
            val receiver = launch {
                settings.settings.map { it.tracked(barometer) }.distinctUntilChanged().collectLatest { wanted ->
                    placing = wanted
                    if (wanted) gnss.state.collect {}
                }
            }
            // With network positioning asked for, the phone's own blend places the points where it is
            // sure enough; the receiver alone does otherwise, and wherever the blend has nothing.
            var blended: Fix? = null
            val network = launch {
                settings.settings.map { it.tracked(barometer) && it.networkPosition }.distinctUntilChanged().collectLatest { wanted ->
                    blended = null
                    if (wanted) fused.fixes.collect { blended = it }
                }
            }
            // A place of the blend makes one point: it comes less often than a point is written, and
            // written again it would be a stop followed by a leap. [take] marks it used.
            var taken = 0L
            fun blend(fresh: Long = BLEND_FRESH_MS): Fix? = blended?.takeIf {
                SystemClock.elapsedRealtime() - it.elapsedRealtimeMs < fresh && (it.horizontalAccuracy ?: Float.MAX_VALUE) <= BLEND_ACCURACY
            }
            fun place(take: Boolean = false): Fix? {
                if (!placing) return null
                blend()?.takeIf { !take || it.elapsedRealtimeMs != taken }?.let {
                    if (take) taken = it.elapsedRealtimeMs
                    return it
                }
                return gnss.state.value.let { receiver -> receiver.fix?.takeIf { receiver.hasFix && SystemClock.elapsedRealtime() - it.elapsedRealtimeMs < FRESH_MS } }
            }
            var lastAltitude: Double? = null
            try {
                val chosen = settings.settings.first()
                val moving = chosen.movingSpeed
                val walked = WalkedSpeed(moving)
                var carried: Float? = null
                var startedAt = track.startedAt
                // With positions wanted, nothing is written until the receiver has held a fix for a while:
                // its first fixes can lie far from the place.
                val steadyMs = chosen.steadyFixSeconds * 1000L
                // The figures follow every second; a point is written only as often as asked.
                val everyMs = chosen.recordSeconds * 1000L
                var writtenAt = 0L
                var held: Fix? = null
                var heldSince: Long? = null
                while (placing && steadyMs > 0) {
                    val now = SystemClock.elapsedRealtime()
                    // The blend reports seldom indoors: a pause between two of its places is not a lost fix.
                    val fixed = place() != null || blend(BLEND_HELD_MS) != null
                    heldSince = if (fixed) heldSince ?: now else null
                    val held = heldSince?.let { now - it } ?: 0L
                    if (held >= steadyMs) break
                    val coarse = blended?.takeIf { !fixed && now - it.elapsedRealtimeMs < BLEND_HELD_MS }?.horizontalAccuracy
                    liveState.value = LiveProfile(0, 0.0, 0.0, null, null, 0.0, null, null, null, null, ((steadyMs - held + 999) / 1000).toInt(), coarse)
                    delay(INTERVAL_MS)
                }
                clockOffset = System.currentTimeMillis() - SystemClock.elapsedRealtime()
                if (steadyMs > 0 && heldSince != null) {
                    startedAt = now()
                    dao.setStartedAt(track.id, startedAt)
                }
                // Felt in a pocket too: the fix has held and points are being written.
                Haptics.started(context)
                while (true) {
                    val state = altimeter.state.value
                    val now = now()
                    val fix = place(take = true)
                    // A place without a speed gets one from the way walked; between two places of the
                    // blend the points carry that speed on, so the time moving adds up.
                    val speed = when {
                        fix?.speed != null -> fix.speed.also { walked.reset() }
                        fix != null -> walked.add(fix.latitude, fix.longitude, fix.horizontalAccuracy ?: BLEND_ACCURACY, now)
                        blend() != null -> carried
                        else -> null
                    }
                    carried = speed
                    // Without the altimeter's altitude the point takes the one that came with its place, else the last one written.
                    val altitude = state.altitude ?: fix?.mslAltitude ?: fix?.altitude ?: lastAltitude
                    if (fix != null) held = fix
                    if (altitude != null) {
                        lastAltitude = altitude
                        if (now - writtenAt >= everyMs - INTERVAL_MS / 2) {
                            // A place taken since the last point still places this one while it is fresh.
                            val at = fix ?: held?.takeIf { SystemClock.elapsedRealtime() - it.elapsedRealtimeMs < minOf(everyMs, BLEND_FRESH_MS) }
                            val point =
                                Point(
                                    trackId = track.id,
                                    timeMs = now,
                                    altitude = altitude,
                                    hpa = state.pressureHpa,
                                    latitude = at?.latitude,
                                    longitude = at?.longitude,
                                    speed = speed,
                                    accuracy = at?.horizontalAccuracy,
                                )
                            // With the storage full a point is lost, not the recording: the next second tries again.
                            if (written { dao.insert(point) }) {
                                writtenAt = now
                                held = null
                            }
                        }
                        if (fix != null) way.add(fix.latitude, fix.longitude, fix.horizontalAccuracy)
                        speed?.let { speed ->
                            if (speed > (fastest ?: 0f)) fastest = speed
                            if (movingMs == null) movingMs = 0L
                            if (speed >= moving) {
                                movingSum += speed
                                movingCount++
                                if (lastAt != 0L) movingMs = (movingMs ?: 0L) + (now - lastAt).coerceAtMost(MAX_STEP_MS)
                            }
                        }
                        lastAt = now
                        // The figures follow the altitude without its jumps; the points keep it as measured.
                        val even = steady.add(altitude)
                        if (first == null) first = even
                        climb.add(even)
                        if (even < min) min = even
                        if (even > max) max = even
                    }
                    val zero = active.value?.zeroAltitude ?: first
                    liveState.value = LiveProfile(
                        elapsedMs = now - startedAt,
                        gain = climb.gain,
                        loss = climb.loss,
                        lowest = zero?.takeIf { first != null }?.let { min - it },
                        highest = zero?.takeIf { first != null }?.let { max - it },
                        distance = way.metres,
                        speed = speed,
                        maxSpeed = fastest,
                        averageSpeed = if (movingCount > 0) (movingSum / movingCount).toFloat() else null,
                        movingMs = movingMs,
                    )
                    delay(INTERVAL_MS)
                }
            } finally {
                clockOffset = null
                sensors.cancel()
                receiver.cancel()
                network.cancel()
            }
        }
    }

    companion object {
        const val INTERVAL_MS = 1_000L
        // A fix older than this describes where the phone was, not where it is.
        const val FRESH_MS = 3_000L
        const val MAX_STEP_MS = 10_000L
        const val MAX_LABEL = 80
        // The blend reports less often than the receiver, and counts only when it claims to be this close, metres.
        const val BLEND_FRESH_MS = 10_000L
        const val BLEND_ACCURACY = 30f
        // While waiting to start, a place of the blend counts as held this long.
        const val BLEND_HELD_MS = 30_000L
    }
}
