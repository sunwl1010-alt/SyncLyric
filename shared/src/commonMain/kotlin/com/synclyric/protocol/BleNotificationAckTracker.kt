package com.synclyric.protocol

import kotlinx.coroutines.CompletableDeferred

/**
 * Tracks serialized BLE GATT notification confirmations keyed by (server generation, device address),
 * preventing timed-out delayed callbacks, wrong-device callbacks, or restarted GATT servers from
 * completing active waits prematurely.
 */
class BleNotificationAckTracker {

    private data class InFlightWait(
        val generation: Long,
        val deviceAddress: String,
        val deferred: CompletableDeferred<Int>
    )

    private val lock = Any()
    private var generation: Long = 0L
    private var inFlight: InFlightWait? = null
    private val pendingLateAcks = mutableMapOf<String, Int>()

    fun currentGeneration(): Long = synchronized(lock) { generation }

    fun isCurrent(gen: Long): Boolean = synchronized(lock) { generation == gen }

    fun beginWait(gen: Long, deviceAddress: String): CompletableDeferred<Int>? {
        var superseded: CompletableDeferred<Int>? = null
        val created = synchronized(lock) {
            if (gen != generation) return@synchronized null
            superseded = inFlight?.deferred
            val deferred = CompletableDeferred<Int>()
            inFlight = InFlightWait(gen, deviceAddress.uppercase(), deferred)
            deferred
        }
        superseded?.cancel()
        return created
    }

    fun onTimeout(gen: Long, deviceAddress: String, deferred: CompletableDeferred<Int>) {
        var timedOutDeferred: CompletableDeferred<Int>? = null
        synchronized(lock) {
            if (gen != generation) return
            val key = deviceAddress.uppercase()
            val active = inFlight
            if (active != null &&
                active.generation == gen &&
                active.deviceAddress == key &&
                active.deferred === deferred
            ) {
                inFlight = null
                pendingLateAcks[key] = (pendingLateAcks[key] ?: 0) + 1
                timedOutDeferred = deferred
            }
        }
        timedOutDeferred?.cancel()
    }

    fun onNotificationSent(gen: Long, deviceAddress: String, status: Int): Boolean {
        var completedDeferred: CompletableDeferred<Int>? = null
        val matched = synchronized(lock) {
            if (gen != generation) return@synchronized false
            val key = deviceAddress.uppercase()
            val lateCount = pendingLateAcks[key] ?: 0
            if (lateCount > 0) {
                if (lateCount == 1) pendingLateAcks.remove(key) else pendingLateAcks[key] = lateCount - 1
                return@synchronized false
            }
            val active = inFlight
            if (active != null && active.generation == gen && active.deviceAddress == key) {
                inFlight = null
                completedDeferred = active.deferred
                true
            } else {
                false
            }
        }
        completedDeferred?.complete(status)
        return matched
    }

    fun onDeviceDisconnected(gen: Long, deviceAddress: String, failureStatus: Int = -1) {
        var abortedDeferred: CompletableDeferred<Int>? = null
        synchronized(lock) {
            if (gen != generation) return
            val key = deviceAddress.uppercase()
            pendingLateAcks.remove(key)
            val active = inFlight
            if (active != null && active.generation == gen && active.deviceAddress == key) {
                inFlight = null
                abortedDeferred = active.deferred
            }
        }
        abortedDeferred?.complete(failureStatus)
    }

    fun resetAll(failureStatus: Int = -1): Long {
        var oldDeferred: CompletableDeferred<Int>? = null
        val nextGen = synchronized(lock) {
            generation++
            oldDeferred = inFlight?.deferred
            inFlight = null
            pendingLateAcks.clear()
            generation
        }
        oldDeferred?.complete(failureStatus)
        return nextGen
    }
}
