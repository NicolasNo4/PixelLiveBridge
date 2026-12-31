package com.pixellive.bridge.engine

import com.pixellive.bridge.data.model.ActiveLiveTask
import com.pixellive.bridge.data.model.AppCategory
import com.pixellive.bridge.data.model.ParsedLiveUpdate

/**
 * Pure Kotlin state reducer for Delivery (Meituan / Ele.me) & Ride-Hailing (Didi):
 * 1. Sticky field merge — never loses licensePlate, vehicleInfo, merchantName, or ETA when a follow-up
 *    notification omits them (e.g. Didi sends plate in message #1 and only "距您300米" in message #2).
 * 2. Monotonic stage guard — ignores delayed out-of-order stage regressions while still absorbing newer
 *    distance / ETA / plate fields.
 * 3. Driver reassignment reset — resets Didi stage cleanly when text mentions driver change or a new
 *    distinct license plate arrives.
 * 4. Lost-push TTL expiration check — cleans up zombie cards if the terminal "已送达/已到达" push was lost.
 *
 * Strictly zero fake time-based guessing: progress & fields ONLY change from real incoming data.
 */
object OrderStateReducer {

    private val DRIVER_REASSIGN_REGEX = Regex("(更换司机|重新派单|已为您换车|为您重新呼叫|司机取消|改派)")

    const val TTL_AFTER_ETA_MS = 30 * 60_000L
    const val TTL_WITHOUT_ETA_MS = 45 * 60_000L

    fun reduce(
        previous: ParsedLiveUpdate?,
        incoming: ParsedLiveUpdate,
        rawText: String = ""
    ): ParsedLiveUpdate {
        if (incoming.category != AppCategory.DELIVERY && incoming.category != AppCategory.RIDE_HAILING) {
            return incoming
        }
        if (previous == null || previous.isTerminal || previous.orderKey != incoming.orderKey) {
            return incoming
        }

        val plateChanged = incoming.category == AppCategory.RIDE_HAILING &&
            !incoming.licensePlate.isNullOrBlank() &&
            !previous.licensePlate.isNullOrBlank() &&
            normalizePlate(incoming.licensePlate) != normalizePlate(previous.licensePlate)

        val isDriverReassigned = incoming.category == AppCategory.RIDE_HAILING &&
            (plateChanged || DRIVER_REASSIGN_REGEX.containsMatchIn(rawText))

        if (isDriverReassigned) {
            return incoming
        }

        val regressed = !incoming.isTerminal && incoming.progress < previous.progress

        val effectiveStageId = if (regressed) previous.stageId else incoming.stageId
        val effectiveStageLabel = if (regressed) previous.stageLabel else incoming.stageLabel
        val effectiveProgress = if (incoming.isTerminal) 100 else maxOf(previous.progress, incoming.progress)
        val effectiveIsTerminal = incoming.isTerminal
        val effectiveAutoCancel = if (regressed) previous.autoCancelDelaySeconds else incoming.autoCancelDelaySeconds

        // Sticky merge of persistent entity fields
        val mergedPlate = incoming.licensePlate ?: previous.licensePlate
        val mergedVehicle = incoming.vehicleInfo ?: previous.vehicleInfo
        val mergedMerchant = incoming.merchantName ?: previous.merchantName
        val mergedEtaMillis = if (effectiveIsTerminal) null else (incoming.etaMillis ?: previous.etaMillis)
        val mergedEtaDisplay = if (effectiveIsTerminal) null else (incoming.etaDisplay ?: previous.etaDisplay)
        val mergedDistance = if (effectiveIsTerminal) null else (incoming.distanceText ?: previous.distanceText)

        // Rebuild clean title / subText / contentText / shortChip using sticky fields
        val rebuiltTitle = when (incoming.category) {
            AppCategory.RIDE_HAILING -> {
                val formattedPlate = mergedPlate?.let { formatPlateWithDot(it) }
                if (!formattedPlate.isNullOrBlank()) {
                    "$formattedPlate · $effectiveStageLabel"
                } else {
                    "${incoming.appDisplayName} · $effectiveStageLabel"
                }
            }
            AppCategory.DELIVERY -> buildString {
                append(effectiveStageLabel)
                if (!effectiveIsTerminal && !mergedDistance.isNullOrBlank()) {
                    append(" · 距您")
                    append(mergedDistance)
                }
            }
            else -> incoming.title
        }

        val rebuiltSubText = when (incoming.category) {
            AppCategory.DELIVERY -> mergedMerchant ?: previous.subText ?: incoming.subText
            else -> incoming.subText
        }

        val rebuiltContent = if (effectiveIsTerminal) {
            incoming.contentText
        } else if (incoming.category == AppCategory.DELIVERY) {
            buildList {
                if (!mergedEtaDisplay.isNullOrBlank()) {
                    val cleanEta = if (mergedEtaDisplay.endsWith("送达")) mergedEtaDisplay else "${mergedEtaDisplay}送达"
                    add(cleanEta)
                }
                if (isEmpty()) {
                    if (incoming.contentText.isNotBlank()) add(incoming.contentText)
                    else if (previous.contentText.isNotBlank()) add(previous.contentText)
                }
            }.distinct().joinToString(" · ").ifBlank { effectiveStageLabel }
        } else {
            buildList {
                if (!mergedDistance.isNullOrBlank()) add("距您$mergedDistance")
                if (!mergedEtaDisplay.isNullOrBlank()) add(mergedEtaDisplay)
                if (isEmpty()) {
                    if (incoming.contentText.isNotBlank()) add(incoming.contentText)
                    else if (previous.contentText.isNotBlank()) add(previous.contentText)
                }
            }.distinct().joinToString(" · ").ifBlank { effectiveStageLabel }
        }

        val rebuiltChip = when {
            effectiveIsTerminal -> if (incoming.category == AppCategory.DELIVERY) "已送达" else "已到达"
            incoming.category == AppCategory.RIDE_HAILING && !mergedPlate.isNullOrBlank() -> mergedPlate
            !mergedDistance.isNullOrBlank() -> mergedDistance.replace("公里", "km").replace("米", "m")
            else -> effectiveStageLabel
        }

        return incoming.copy(
            stageId = effectiveStageId,
            stageLabel = effectiveStageLabel,
            progress = effectiveProgress,
            title = rebuiltTitle,
            subText = rebuiltSubText,
            contentText = rebuiltContent,
            shortCriticalText = rebuiltChip,
            etaMillis = mergedEtaMillis,
            etaDisplay = mergedEtaDisplay,
            distanceText = mergedDistance,
            licensePlate = mergedPlate,
            vehicleInfo = mergedVehicle,
            merchantName = mergedMerchant,
            autoCancelDelaySeconds = effectiveAutoCancel,
            isTerminal = effectiveIsTerminal
        )
    }

    fun isOrderExpired(task: ActiveLiveTask, nowMillis: Long): Boolean {
        if (task.isSimulation) return false
        if (task.category != AppCategory.DELIVERY && task.category != AppCategory.RIDE_HAILING) {
            return false
        }
        if (task.progress >= 100) return false
        val deadline = task.etaMillis?.plus(TTL_AFTER_ETA_MS)
            ?: (task.updatedAtMillis + TTL_WITHOUT_ETA_MS)
        return nowMillis > deadline
    }

    private fun normalizePlate(plate: String): String =
        plate.replace(Regex("[·•\\-\\s]"), "").uppercase()

    private fun formatPlateWithDot(plate: String): String {
        val clean = normalizePlate(plate)
        return if (clean.length >= 7) "${clean.substring(0, 2)}·${clean.substring(2)}" else clean
    }
}
