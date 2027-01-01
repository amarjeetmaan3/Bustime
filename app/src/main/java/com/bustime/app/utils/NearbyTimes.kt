package com.bustime.app.utils

import com.bustime.app.models.RouteStop

/**
 * When the stop a person searched has no time, finds the closest stop on the same route that does.
 * The closest one wins whichever side it is on; on a tie the preferred side wins.
 * This is never an estimate: it only reports a time that is really stored for that other stop.
 */
object NearbyTimes {
    data class Nearby(val placeId: String, val time: String)

    fun find(
        stops: List<RouteStop>?,
        placeId: String,
        preferBefore: Boolean,
        exclude: String? = null,
        minIndex: Int = 0,
        maxIndex: Int = Int.MAX_VALUE
    ): Nearby? {
        if (stops.isNullOrEmpty()) return null
        val index = if (preferBefore) stops.indexOfFirst { it.placeId == placeId } else stops.indexOfLast { it.placeId == placeId }
        if (index < 0) return null
        for (distance in 1 until stops.size) {
            val order = if (preferBefore) listOf(index - distance, index + distance) else listOf(index + distance, index - distance)
            for (i in order) {
                if (i < minIndex || i > maxIndex) continue
                val stop = stops.getOrNull(i) ?: continue
                if (stop.placeId == placeId || stop.placeId == exclude) continue
                val time = stop.time
                if (!time.isNullOrBlank()) return Nearby(stop.placeId, time)
            }
        }
        return null
    }

    /** "06:30" -> 390; anything unreadable -> null. */
    fun minutes(hhmm: String?): Int? {
        val parts = hhmm?.trim()?.split(":") ?: return null
        val h = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val m = parts.getOrNull(1)?.toIntOrNull() ?: return null
        return h * 60 + m
    }
}
