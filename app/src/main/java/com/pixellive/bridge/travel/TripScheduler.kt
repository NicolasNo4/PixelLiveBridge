package com.pixellive.bridge.travel

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.pixellive.bridge.data.model.AppCategory
import com.pixellive.bridge.data.model.ParsedLiveUpdate
import com.pixellive.bridge.data.model.ScheduledTrip
import com.pixellive.bridge.data.model.TripType
import com.pixellive.bridge.data.model.TripUrgencyPhase
import com.pixellive.bridge.liveupdate.LiveBridgeCoordinator
import com.pixellive.bridge.receiver.TripAlarmReceiver
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * Orchestrates the two-phase timing lifecycle for 12306 train tickets & Ctrip/airline flights:
 * - > 5 hours before departure: DORMANT (completely silent & hidden from notification shade)
 * - 5h .. 1h before departure: PRE_DEPARTURE (calm detailed railway/aviation blue Live Update)
 * - 1h .. 20m before departure: FINAL_HOUR (prominent amber gate/boarding Live Update + live countdown pill + 1-time alert)
 * - <= 20m before departure: LAST_CALL (urgent crimson sprint Live Update + live countdown pill)
 * - > 15m past departure: DEPARTED (auto-cleared & pruned)
 */
class TripScheduler(
    private val context: Context,
    private val tripStore: TripScheduleStore,
    private val coordinator: LiveBridgeCoordinator
) {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    fun evaluateAllTripsAndReschedule(nowMillis: Long = System.currentTimeMillis()) {
        // 1. Auto-clear departed trips
        val departed = tripStore.pruneDepartedTrips(nowMillis)
        for (trip in departed) {
            coordinator.manualCancelTask(orderKeyForTrip(trip.id), trip.sourcePackage)
        }

        // 2. Evaluate remaining trips and find the earliest next wakeup timestamp
        var nextWakeupMillis: Long? = null
        val trips = tripStore.trips.value

        for (trip in trips) {
            val phase = computePhase(trip.departureTimeMillis, nowMillis)
            val orderKey = orderKeyForTrip(trip.id)

            when (phase) {
                TripUrgencyPhase.DORMANT -> {
                    // Stay completely hidden until T - 5h
                    val wakeAt = trip.departureTimeMillis - PRE_DEPARTURE_WINDOW_MS
                    nextWakeupMillis = minNonNull(nextWakeupMillis, wakeAt)
                }

                TripUrgencyPhase.PRE_DEPARTURE -> {
                    val parsed = buildTripLiveUpdate(trip, phase, nowMillis, isFirstUrgentTransition = false)
                    coordinator.publishScheduledTripUpdate(parsed, nowMillis)
                    val nextTick = minOf(
                        nowMillis + 15 * 60_000L,
                        trip.departureTimeMillis - FINAL_HOUR_WINDOW_MS
                    )
                    nextWakeupMillis = minNonNull(nextWakeupMillis, nextTick)
                }

                TripUrgencyPhase.FINAL_HOUR, TripUrgencyPhase.LAST_CALL -> {
                    val isFirstUrgent = !trip.urgentAlertFired
                    val parsed = buildTripLiveUpdate(trip, phase, nowMillis, isFirstUrgentTransition = isFirstUrgent)
                    val posted = coordinator.publishScheduledTripUpdate(parsed, nowMillis)
                    if (posted && isFirstUrgent) {
                        tripStore.markUrgentAlertFired(trip.id)
                    }
                    val nextTick = when (phase) {
                        TripUrgencyPhase.FINAL_HOUR -> minOf(
                            nowMillis + 2 * 60_000L,
                            trip.departureTimeMillis - LAST_CALL_WINDOW_MS
                        )
                        else -> minOf(
                            nowMillis + 2 * 60_000L,
                            trip.departureTimeMillis + DEPARTED_GRACE_MS + 1_000L
                        )
                    }
                    nextWakeupMillis = minNonNull(nextWakeupMillis, nextTick)
                }

                TripUrgencyPhase.DEPARTED -> {
                    coordinator.manualCancelTask(orderKey, trip.sourcePackage)
                }
            }
        }

        if (nextWakeupMillis != null) {
            scheduleExactAlarm(nextWakeupMillis.coerceAtLeast(nowMillis + 15_000L))
        } else {
            cancelScheduledAlarm()
        }
    }

    fun deleteTripAndCancelNotification(trip: ScheduledTrip) {
        tripStore.removeTrip(trip.id)
        coordinator.manualCancelTask(orderKeyForTrip(trip.id), trip.sourcePackage)
        evaluateAllTripsAndReschedule()
    }

    /**
     * Allows user to immediately preview a stored trip in the notification shade even if > 5h away.
     */
    fun previewTripNow(trip: ScheduledTrip, urgentPreview: Boolean = false) {
        val now = System.currentTimeMillis()
        val phase = if (urgentPreview) TripUrgencyPhase.FINAL_HOUR else TripUrgencyPhase.PRE_DEPARTURE
        val fakeDeparture = if (urgentPreview) now + 42 * 60_000L else trip.departureTimeMillis
        val previewTrip = trip.copy(departureTimeMillis = fakeDeparture)
        val parsed = buildTripLiveUpdate(previewTrip, phase, now, isFirstUrgentTransition = urgentPreview)
        coordinator.publishScheduledTripUpdate(parsed, now)
    }

    private fun scheduleExactAlarm(triggerAtMillis: Long) {
        val pi = buildAlarmPendingIntent()
        val canExact = runCatching { alarmManager.canScheduleExactAlarms() }.getOrDefault(false)
        runCatching {
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            }
        }
    }

    private fun cancelScheduledAlarm() {
        runCatching { alarmManager.cancel(buildAlarmPendingIntent()) }
    }

    private fun buildAlarmPendingIntent(): PendingIntent {
        val intent = Intent(context, TripAlarmReceiver::class.java).apply {
            action = TripAlarmReceiver.ACTION_TRIP_REFRESH
        }
        return PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun minNonNull(a: Long?, b: Long): Long = if (a == null) b else minOf(a, b)

    companion object {
        const val PRE_DEPARTURE_WINDOW_MS = 5L * 60 * 60_000L   // 5 hours before departure
        const val FINAL_HOUR_WINDOW_MS = 60L * 60_000L          // 1 hour before departure
        const val LAST_CALL_WINDOW_MS = 20L * 60_000L           // 20 minutes before departure
        const val DEPARTED_GRACE_MS = 15L * 60_000L             // Auto-clear 15 min after departure
        private const val ALARM_REQUEST_CODE = 36_801

        fun orderKeyForTrip(tripId: String): String = "trip:$tripId"

        fun computePhase(departureMillis: Long, nowMillis: Long): TripUrgencyPhase {
            val remaining = departureMillis - nowMillis
            return when {
                remaining > PRE_DEPARTURE_WINDOW_MS -> TripUrgencyPhase.DORMANT
                remaining > FINAL_HOUR_WINDOW_MS -> TripUrgencyPhase.PRE_DEPARTURE
                remaining > LAST_CALL_WINDOW_MS -> TripUrgencyPhase.FINAL_HOUR
                remaining >= -DEPARTED_GRACE_MS -> TripUrgencyPhase.LAST_CALL
                else -> TripUrgencyPhase.DEPARTED
            }
        }

        fun computeProgress(departureMillis: Long, nowMillis: Long): Int {
            val remaining = (departureMillis - nowMillis).coerceIn(0L, PRE_DEPARTURE_WINDOW_MS)
            val elapsedRatio = 1.0 - (remaining.toDouble() / PRE_DEPARTURE_WINDOW_MS.toDouble())
            // Maps T-5h -> 5%, T-1h -> 80%, T-0m -> 99%
            return (5.0 + elapsedRatio * 94.0).roundToInt().coerceIn(5, 99)
        }

        fun buildTripLiveUpdate(
            trip: ScheduledTrip,
            phase: TripUrgencyPhase,
            nowMillis: Long,
            isFirstUrgentTransition: Boolean,
            isSimulation: Boolean = false,
            timeZone: TimeZone = TimeZone.getDefault()
        ): ParsedLiveUpdate {
            val isTrain = trip.type == TripType.TRAIN
            val isUrgent = phase == TripUrgencyPhase.FINAL_HOUR || phase == TripUrgencyPhase.LAST_CALL
            val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault()).apply {
                this.timeZone = timeZone
            }
            val depClock = timeFormat.format(Date(trip.departureTimeMillis))
            val remainingMin = ((trip.departureTimeMillis - nowMillis) / 60_000L).coerceAtLeast(0L)
            val remainingLabel = formatRemainingChinese(remainingMin)

            val routeText = if (!trip.destination.isNullOrBlank()) {
                "${trip.origin} → ${trip.destination}"
            } else {
                trip.origin
            }

            val gatePrefix = if (isTrain) "检票口" else "登机口"
            val actionVerb = if (isTrain) "发车" else "起飞"

            // Two-tier visual hierarchy:
            // - Phase 1 (5h..1h): Full detailed travel info in calm blue
            // - Phase 2 (Last 1h): Put GATE / BOARDING front & center in bold title + urgent amber/red badge!
            val title: String
            val subText: String
            val contentText: String
            val stageLabel: String

            if (!isUrgent) {
                stageLabel = if (isTrain) "行程提醒" else "航班提醒"
                title = "${trip.code} · $routeText"
                subText = buildList {
                    if (!trip.gate.isNullOrBlank()) add("$gatePrefix ${trip.gate}")
                    if (!trip.seat.isNullOrBlank()) add(if (isTrain) trip.seat else "座位 ${trip.seat}")
                    if (!trip.checkInCounter.isNullOrBlank()) add("值机 ${trip.checkInCounter}")
                    if (isEmpty()) add("${trip.sourceLabel} · ${depClock}$actionVerb")
                }.joinToString(" · ")
                contentText = buildList {
                    add("${depClock} ${actionVerb}")
                    if (remainingLabel.isNotBlank()) add("距${actionVerb} $remainingLabel")
                    if (!trip.statusNote.isNullOrBlank()) add(trip.statusNote)
                }.joinToString(" · ")
            } else {
                stageLabel = if (phase == TripUrgencyPhase.LAST_CALL) {
                    if (isTrain) "即将停检" else "最后登机"
                } else {
                    if (isTrain) "即将检票" else "即将登机"
                }

                title = when {
                    !trip.gate.isNullOrBlank() && !trip.seat.isNullOrBlank() ->
                        "$gatePrefix ${trip.gate} · ${trip.code} (${trip.seat})"
                    !trip.gate.isNullOrBlank() ->
                        "$gatePrefix ${trip.gate} · ${trip.code}"
                    !trip.seat.isNullOrBlank() ->
                        "${trip.code} (${trip.seat}) · $stageLabel"
                    else ->
                        "${trip.code} · $stageLabel"
                }

                subText = buildList {
                    add("${depClock}${actionVerb}")
                    add(routeText)
                    if (!trip.checkInCounter.isNullOrBlank() && trip.gate.isNullOrBlank()) {
                        add("值机 ${trip.checkInCounter}")
                    }
                }.joinToString(" · ")

                val urgencyHint = trip.statusNote ?: when {
                    phase == TripUrgencyPhase.LAST_CALL && isTrain -> "请立即前往检票口乘车"
                    phase == TripUrgencyPhase.LAST_CALL -> "请立即前往登机口"
                    isTrain -> "距离发车不足1小时，请提前检票"
                    else -> "距离起飞不足1小时，请前往登机口"
                }
                contentText = if (remainingMin > 0) {
                    "仅剩 ${remainingMin} 分钟 · $urgencyHint"
                } else {
                    urgencyHint
                }
            }

            val brandColorHex = when (phase) {
                TripUrgencyPhase.LAST_CALL -> "#EF4444"
                TripUrgencyPhase.FINAL_HOUR -> "#F97316"
                else -> if (isTrain) "#1D63DC" else "#0284C7"
            }

            val orderKey = if (isSimulation) "sim:${orderKeyForTrip(trip.id)}" else orderKeyForTrip(trip.id)

            return ParsedLiveUpdate(
                orderKey = orderKey,
                packageName = trip.sourcePackage,
                appDisplayName = if (isTrain) "12306 火车票" else "航班出行",
                category = if (isTrain) AppCategory.TRAIN else AppCategory.FLIGHT,
                brandColorHex = brandColorHex,
                stageId = "trip_${phase.name.lowercase()}",
                stageLabel = stageLabel,
                progress = computeProgress(trip.departureTimeMillis, nowMillis),
                title = title,
                contentText = contentText,
                subText = subText,
                shortCriticalText = if (isUrgent && !trip.gate.isNullOrBlank()) {
                    trip.gate.take(6)
                } else {
                    trip.code.take(7)
                },
                // In final hour, set future departureMillis so Android 16 status bar pill shows live countdown!
                etaMillis = if (isUrgent && trip.departureTimeMillis > nowMillis) {
                    trip.departureTimeMillis
                } else {
                    null
                },
                etaDisplay = "${depClock}${actionVerb}",
                distanceText = null,
                licensePlate = null,
                turnInstruction = null,
                segmentLengths = listOf(80, 20),
                pointPositions = emptyList(),
                gateCode = trip.gate,
                tripUrgencyPhase = phase,
                useUrgentAlertChannel = isUrgent && isFirstUrgentTransition,
                autoCancelDelaySeconds = 0,
                isTerminal = false,
                isSimulation = isSimulation
            )
        }

        private fun formatRemainingChinese(minutes: Long): String {
            if (minutes <= 0L) return ""
            val h = minutes / 60
            val m = minutes % 60
            return when {
                h > 0 && m > 0 -> "${h}小时${m}分"
                h > 0 -> "${h}小时"
                else -> "${m}分钟"
            }
        }
    }
}
