package com.bustime.app.data.repository

import android.content.Context
import com.bustime.app.data.local.AppDatabase
import com.bustime.app.data.sync.SnapshotSync
import com.bustime.app.models.BusResult
import com.bustime.app.models.Place
import com.bustime.app.models.Route
import com.bustime.app.models.RouteStop
import com.bustime.app.models.StandResult
import com.bustime.app.utils.TextNormalizer

class AppRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val dao = AppDatabase.getDatabase(appContext).transportDao()
    private val snapshotSync = SnapshotSync(appContext, dao)

    // ऐप खुलने पर चलाओ: पहली बार डेटा भरता है, फिर बदलाव देखता है
    suspend fun syncData() = snapshotSync.sync()
    fun didLastSyncFail(): Boolean = snapshotSync.lastSyncFailed
    fun wasLastSyncPaused(): Boolean = snapshotSync.lastSyncPaused
    suspend fun getSyncStatus(): String = snapshotSync.getSyncStatus()

    // हर सवाल से पहले पक्का करता है कि पहली बार का डेटा भर चुका हो
    private suspend fun <T> query(block: suspend () -> T): T {
        snapshotSync.ensureLocalData()
        return block()
    }

    // ---------- जगहें ----------
    // allowEmpty = true: टेक्स्ट खाली हो तो भी जगहों की सूची मिलती है (खोज पेज खुलते ही दिखाने के लिए)
    suspend fun searchPlaces(
        text: String,
        standsOnly: Boolean = false,
        limit: Int = 10,
        allowEmpty: Boolean = false
    ): List<Place> = query {
        val q = TextNormalizer.normalize(text)
        if (q.isEmpty() && !allowEmpty) emptyList()
        else dao.searchPlaces(q, if (standsOnly) "stand" else null, limit)
    }

    suspend fun getPlacesById(ids: Collection<String>): Map<String, Place> = query {
        if (ids.isEmpty()) emptyMap() else dao.getPlaces(ids.toList()).associateBy { it.id }
    }

    suspend fun getAllPlaces(): List<Place> = query { dao.getAllPlaces() }

    // ---------- बस ----------
    // जिन नतीजों में उस पड़ाव का समय खाली है, उनका क्रम अंदाज़े से लगता है (StopTimeEstimator)।
    // सारे समय भरे हों तो डेटाबेस का क्रम ही रहता है, यानी पहले जैसा।
    suspend fun searchBusRoutes(fromId: String, toId: String): List<BusResult> = query {
        val rows = dao.searchBusRoutes(fromId, toId)
        if (rows.none { it.fromTime == null }) {
            rows
        } else {
            val estimator = StopTimeEstimator(dao.getAllStops())
            rows.map { it to estimator.estimateAt(it.routeId, fromId, it.fromTime, toId) }
                .sortedWith(compareBy<Pair<BusResult, Int?>>({ it.second ?: Int.MAX_VALUE }, { it.first.routeId }))
                .map { it.first }
        }
    }

    suspend fun busesAtStand(standId: String): List<StandResult> = query {
        val rows = dao.busesAtStand(standId)
        if (rows.none { it.atTime == null }) {
            rows
        } else {
            val estimator = StopTimeEstimator(dao.getAllStops())
            rows.map { it to estimator.estimateAt(it.routeId, standId, it.atTime) }
                .sortedWith(compareBy<Pair<StandResult, Int?>>({ it.second ?: Int.MAX_VALUE }, { it.first.routeId }))
                .map { it.first }
        }
    }

    suspend fun getRoute(routeId: String): Route? = query { dao.getRoute(routeId) }

    suspend fun getAllRoutes(): List<Route> = query { dao.getAllRoutes() }

    suspend fun getRouteStops(routeId: String): List<RouteStop> = query { dao.getStops(routeId) }

    suspend fun getAllRouteStops(): List<RouteStop> = query { dao.getAllStops() }


    companion object {
        @Volatile
        private var INSTANCE: AppRepository? = null

        fun getInstance(context: Context): AppRepository =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: AppRepository(context).also { INSTANCE = it }
            }
    }
}
