package com.pixellive.bridge.travel

import android.content.Context
import com.pixellive.bridge.data.model.ScheduledTrip
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Persists upcoming 12306 train tickets & Ctrip/airline flights in local SharedPreferences JSON.
 * Handles deduplication, smart field merging (e.g. gate/terminal arriving in a later push),
 * refund cancellation, and automatic pruning of departed trips.
 */
class TripScheduleStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _trips = MutableStateFlow<List<ScheduledTrip>>(emptyList())
    val trips: StateFlow<List<ScheduledTrip>> = _trips.asStateFlow()

    init {
        _trips.value = loadPersistedTrips()
    }

    @Synchronized
    fun applyParseOutcome(outcome: TripParseOutcome, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val current = _trips.value.toMutableList()
        var changed = false

        if (!outcome.cancelledCode.isNullOrBlank()) {
            val before = current.size
            current.removeAll { it.code.equals(outcome.cancelledCode, ignoreCase = true) }
            if (current.size != before) changed = true
        }

        if (outcome.trip != null) {
            val incoming = outcome.trip
            // Skip already-departed historical SMS (> 30 min in the past)
            if (incoming.departureTimeMillis < nowMillis - 30 * 60_000L) {
                return changed
            }
            val existingIdx = current.indexOfFirst { it.id == incoming.id }
            if (existingIdx >= 0) {
                val old = current[existingIdx]
                val merged = old.copy(
                    departureTimeMillis = incoming.departureTimeMillis,
                    arrivalTimeMillis = incoming.arrivalTimeMillis ?: old.arrivalTimeMillis,
                    origin = if (incoming.origin.length > old.origin.length || old.origin == "火车站" || old.origin == "出发机场") {
                        incoming.origin
                    } else {
                        old.origin
                    },
                    destination = incoming.destination ?: old.destination,
                    terminal = incoming.terminal ?: old.terminal,
                    gate = incoming.gate ?: old.gate,
                    checkInCounter = incoming.checkInCounter ?: old.checkInCounter,
                    seat = incoming.seat ?: old.seat,
                    statusNote = incoming.statusNote ?: old.statusNote,
                    sourceLabel = if (old.sourceLabel == "自动识别") incoming.sourceLabel else old.sourceLabel,
                    updatedAtMillis = nowMillis
                )
                if (merged != old) {
                    current[existingIdx] = merged
                    changed = true
                }
            } else {
                current.add(incoming)
                changed = true
            }
        } else if (!outcome.partialUpdateCode.isNullOrBlank()) {
            // Merge live gate/check-in/boarding/delay notification into matching upcoming trip
            val idx = current.indexOfFirst {
                it.code.equals(outcome.partialUpdateCode, ignoreCase = true) &&
                    it.departureTimeMillis >= nowMillis - 30 * 60_000L
            }
            if (idx >= 0) {
                val old = current[idx]
                val merged = old.copy(
                    gate = outcome.gate ?: old.gate,
                    checkInCounter = outcome.checkInCounter ?: old.checkInCounter,
                    seat = outcome.seat ?: old.seat,
                    terminal = outcome.terminal ?: old.terminal,
                    statusNote = outcome.statusNote ?: old.statusNote,
                    updatedAtMillis = nowMillis
                )
                if (merged != old) {
                    current[idx] = merged
                    changed = true
                }
            }
        }

        if (changed) {
            persistAndEmit(current, nowMillis)
        }
        return changed
    }

    @Synchronized
    fun markUrgentAlertFired(tripId: String) {
        val current = _trips.value.toMutableList()
        val idx = current.indexOfFirst { it.id == tripId }
        if (idx >= 0 && !current[idx].urgentAlertFired) {
            current[idx] = current[idx].copy(urgentAlertFired = true)
            persistAndEmit(current, System.currentTimeMillis())
        }
    }

    @Synchronized
    fun removeTrip(tripId: String): Boolean {
        val current = _trips.value.toMutableList()
        val removed = current.removeAll { it.id == tripId }
        if (removed) {
            persistAndEmit(current, System.currentTimeMillis())
        }
        return removed
    }

    @Synchronized
    fun pruneDepartedTrips(nowMillis: Long = System.currentTimeMillis()): List<ScheduledTrip> {
        val current = _trips.value.toMutableList()
        val departed = current.filter { nowMillis > it.departureTimeMillis + 15 * 60_000L }
        if (departed.isNotEmpty()) {
            current.removeAll { it.id in departed.map { d -> d.id }.toSet() }
            persistAndEmit(current, nowMillis)
        }
        return departed
    }

    private fun persistAndEmit(list: MutableList<ScheduledTrip>, nowMillis: Long) {
        val sorted = list
            .filter { !it.isCancelled && nowMillis <= it.departureTimeMillis + 20 * 60_000L }
            .sortedBy { it.departureTimeMillis }
            .take(MAX_TRIPS)
        _trips.value = sorted
        runCatching {
            prefs.edit().putString(KEY_TRIPS_JSON, json.encodeToString(sorted)).apply()
        }
    }

    private fun loadPersistedTrips(): List<ScheduledTrip> {
        val raw = prefs.getString(KEY_TRIPS_JSON, null) ?: return emptyList()
        val now = System.currentTimeMillis()
        return runCatching {
            json.decodeFromString<List<ScheduledTrip>>(raw)
                .filter { !it.isCancelled && now <= it.departureTimeMillis + 20 * 60_000L }
                .sortedBy { it.departureTimeMillis }
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val PREFS_NAME = "pixel_live_bridge_trips"
        private const val KEY_TRIPS_JSON = "scheduled_trips_v1"
        private const val MAX_TRIPS = 20
    }
}
