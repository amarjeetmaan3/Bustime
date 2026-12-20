package com.bustime.app.utils

import com.bustime.app.models.RouteStop

/**
 * Finds real, stored times on the same route. No estimate or interpolation is performed.
 */
object NearbyTimes {
    data class Nearby(val placeId: String, val time: String)

    fun find(
        stops: List<RouteStop>?,
        placeId: String,
        preferBefore: Boolean,
        exclude: String? = null,
        maxDistance: Int = 4,
        excludedPlaceIds: Set<String> = emptySet()
    ): Nearby? {
        if (stops.isNullOrEmpty() || maxDistance < 1) return null
        val ordered = stops.sortedBy { it.stopOrder }
        val index = if (preferBefore) {
            ordered.indexOfFirst { it.placeId == placeId }
        } else {
            ordered.indexOfLast { it.placeId == placeId }
        }
        if (index < 0) return null
        val limit = minOf(maxDistance, ordered.lastIndex)
        for (distance in 1..limit) {
            val candidates = if (preferBefore) {
                listOf(index - distance, index + distance)
            } else {
                listOf(index + distance, index - distance)
            }
            for (candidateIndex in candidates) {
                val stop = ordered.getOrNull(candidateIndex) ?: continue
                if (stop.placeId == placeId || stop.placeId == exclude || stop.placeId in excludedPlaceIds) continue
                val time = stop.time?.takeIf { it.isNotBlank() } ?: continue
                return Nearby(stop.placeId, time)
            }
        }
        return null
    }

    /**
     * Keeps the requested user stops plus at most one nearby timed stop for each
     * missing user stop. The final list always follows stopOrder and has at most four entries.
     */
    fun forUsers(
        stops: List<RouteStop>?,
        userPlaceIds: List<String>,
        preferBeforeByUser: List<Boolean>
    ): List<RouteStop> {
        if (stops.isNullOrEmpty() || userPlaceIds.isEmpty()) return emptyList()
        val ordered = stops.sortedBy { it.stopOrder }
        val userIds = userPlaceIds.toSet()
        val selected = linkedMapOf<Int, RouteStop>()

        userPlaceIds.forEach { userId ->
            ordered.firstOrNull { it.placeId == userId }?.let { selected[it.stopOrder] = it }
        }
        userPlaceIds.forEachIndexed { index, userId ->
            val userStop = ordered.firstOrNull { it.placeId == userId } ?: return@forEachIndexed
            if (!userStop.time.isNullOrBlank()) return@forEachIndexed
            val nearby = find(
                ordered,
                userId,
                preferBeforeByUser.getOrElse(index) { true },
                maxDistance = 4,
                excludedPlaceIds = userIds
            ) ?: return@forEachIndexed
            ordered.firstOrNull { it.placeId == nearby.placeId && !it.time.isNullOrBlank() }?.let {
                selected[it.stopOrder] = it
            }
        }
        return selected.values.sortedBy { it.stopOrder }.take(4)
    }

    /** "06:30" -> 390; anything unreadable -> null. */
    fun minutes(hhmm: String?): Int? {
        val parts = hhmm?.trim()?.split(":") ?: return null
        val h = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val m = parts.getOrNull(1)?.toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }
}
