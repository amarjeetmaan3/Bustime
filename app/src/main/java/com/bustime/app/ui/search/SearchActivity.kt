package com.bustime.app.ui.search

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bustime.app.R
import com.bustime.app.ads.AdMobAdsManager
import com.bustime.app.data.repository.AppRepository
import com.bustime.app.ui.common.TransitDurationFormatter
import com.bustime.app.ui.details.RouteDetailActivity
import com.bustime.app.ui.home.BusAdapter
import com.bustime.app.ui.home.BusItem
import com.bustime.app.utils.AnalyticsHelper
import com.bustime.app.utils.LanguageHelper
import com.bustime.app.utils.NearbyTimes
import java.util.Calendar
import com.bustime.app.utils.TimeFormat
import kotlinx.coroutines.launch

/**
 * सर्च का नतीजा अलग पेज पर। दो तरह से खुलता है:
 *  MODE = "route": FROM_ID और TO_ID के साथ (From -> To)
 *  MODE = "stand": STAND_ID के साथ (बस स्टैंड पर आने-जाने वाली बसें)
 */
class SearchActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_search)

        findViewById<Button>(R.id.btnBackSearch).visibility = View.GONE
        findViewById<View>(R.id.btnNavBackSearch)?.setOnClickListener { finish() }
        findViewById<View>(R.id.btnRefreshSearch)?.setOnClickListener { btn ->
            btn.animate().rotationBy(360f).setDuration(350).withEndAction { recreate() }.start()
        }

        val mode = intent.getStringExtra("MODE")
        if (mode == null) {
            finish()
            return
        }

        val tvTitle = findViewById<TextView>(R.id.tvSearchTitle)
        val tvSubtitle = findViewById<TextView>(R.id.tvSearchSubtitle)
        val tvEmpty = findViewById<TextView>(R.id.tvSearchEmpty)
        val recycler = findViewById<RecyclerView>(R.id.recyclerViewResults)
        recycler.layoutManager = LinearLayoutManager(this)
        val adapter = BusAdapter { item ->
            val detailIntent = Intent(this, RouteDetailActivity::class.java)
                .putExtra("ROUTE_ID", item.routeId)
            // Route search context lets the detail screen highlight the exact selected From/To stops.
            if (mode == "route") {
                intent.getStringExtra("FROM_ID")?.let { detailIntent.putExtra("SEARCH_FROM_ID", it) }
                intent.getStringExtra("TO_ID")?.let { detailIntent.putExtra("SEARCH_TO_ID", it) }
            }
            AdMobAdsManager.maybeShowFullscreen(this) { startActivity(detailIntent) }
        }
        recycler.adapter = adapter

        val repo = AppRepository.getInstance(this)

        lifecycleScope.launch {
            val lang = LanguageHelper.current()
            val stopsByRoute = repo.getAllRouteStops().groupBy { it.routeId }
            val items: List<BusItem>
            val emptyRes: Int

            if (mode == "stand") {
                val standId = intent.getStringExtra("STAND_ID")
                val stand = if (standId == null) null else repo.getPlacesById(setOf(standId))[standId]
                if (standId == null || stand == null) {
                    finish()
                    return@launch
                }
                AnalyticsHelper.logStandSearch(this@SearchActivity, standId)
                val results = repo.busesAtStand(standId)
                val nearby = results.associate { r ->
                    r.routeId to if (r.atTime.isNullOrBlank()) NearbyTimes.find(stopsByRoute[r.routeId], standId, true) else null
                }
                val names = repo.getPlacesById(
                    results.flatMap { listOf(it.routeFromId, it.routeToId) }.toSet() +
                        nearby.values.mapNotNull { it?.placeId }
                )
                fun name(id: String) = names[id]?.displayName(lang) ?: id

                tvTitle.text = getString(R.string.passing_buses)
                tvSubtitle.text = "${stand.displayName(lang)} • ${getString(R.string.buses_found_count, results.size)}"
                tvSubtitle.visibility = View.VISIBLE
                emptyRes = R.string.no_stand_buses

                items = results.map { r ->
                    val routeEndpoints = "${name(r.routeFromId)} → ${name(r.routeToId)}"
                    val primaryTitle = r.serviceName?.takeIf { it.isNotBlank() } ?: routeEndpoints
                    val subtitle = if (primaryTitle == routeEndpoints) null else routeEndpoints
                    val near = nearby[r.routeId]
                    val missing = r.atTime.isNullOrBlank()
                    BusItem(
                        routeId = r.routeId,
                        time = if (missing) getString(R.string.time_na) else TimeFormat.format(r.atTime),
                        title = primaryTitle,
                        extra = r.info?.takeIf { it.isNotBlank() },
                        contact = r.contact,
                        isStandMode = true,
                        routeSubtitle = subtitle,
                        metaPill = r.info?.takeIf { it.isNotBlank() },
                        timeMissing = missing,
                        nearbyNote = near?.let {
                            getString(R.string.nearby_stop_time, name(it.placeId), TimeFormat.format(it.time)) +
                                "\n" + getString(R.string.nearby_time_may_differ)
                        },
                        sortMinutes = NearbyTimes.minutes(r.atTime) ?: near?.let { NearbyTimes.minutes(it.time) }
                    )
                }
            } else {
                val fromId = intent.getStringExtra("FROM_ID")
                val toId = intent.getStringExtra("TO_ID")
                if (fromId == null || toId == null) {
                    finish()
                    return@launch
                }
                AnalyticsHelper.logSearchEvent(this@SearchActivity, fromId, toId, "bus")
                val results = repo.searchBusRoutes(fromId, toId)
                val nearFrom = results.associate { r ->
                    r.routeId to if (r.fromTime.isNullOrBlank()) NearbyTimes.find(stopsByRoute[r.routeId], fromId, true, toId) else null
                }
                val nearTo = results.associate { r ->
                    r.routeId to if (r.toTime.isNullOrBlank()) NearbyTimes.find(stopsByRoute[r.routeId], toId, false, fromId) else null
                }
                val names = repo.getPlacesById(
                    results.flatMap { listOf(it.routeFromId, it.routeToId) }.toSet() + fromId + toId +
                        nearFrom.values.mapNotNull { it?.placeId } + nearTo.values.mapNotNull { it?.placeId }
                )
                fun name(id: String) = names[id]?.displayName(lang) ?: id

                val fromLabel = name(fromId)
                val toLabel = name(toId)
                tvTitle.text = getString(R.string.available_buses)
                tvSubtitle.text = "$fromLabel → $toLabel • ${getString(R.string.buses_found_count, results.size)}"
                tvSubtitle.visibility = View.VISIBLE
                emptyRes = R.string.no_buses

                items = results.map { r ->
                    val routeEndpoints = "${name(r.routeFromId)} → ${name(r.routeToId)}"
                    val primaryTitle = r.serviceName?.takeIf { it.isNotBlank() } ?: routeEndpoints
                    val footerInfo = listOfNotNull(
                        routeEndpoints.takeIf { it != primaryTitle },
                        r.info?.takeIf { it.isNotBlank() }
                    ).joinToString(" • ").ifEmpty { null }
                    val fromMissing = r.fromTime.isNullOrBlank()
                    val toMissing = r.toTime.isNullOrBlank()
                    val nf = nearFrom[r.routeId]
                    val nt = nearTo[r.routeId]
                    val noteLines = listOfNotNull(
                        nf?.let { getString(R.string.nearby_stop_time, name(it.placeId), TimeFormat.format(it.time)) },
                        nt?.let { getString(R.string.nearby_stop_time, name(it.placeId), TimeFormat.format(it.time)) }
                    )
                    BusItem(
                        routeId = r.routeId,
                        time = if (fromMissing) getString(R.string.time_na) else TimeFormat.format(r.fromTime),
                        title = primaryTitle,
                        extra = footerInfo,
                        contact = r.contact,
                        arrivalTime = if (toMissing) getString(R.string.time_na) else TimeFormat.format(r.toTime),
                        durationLabel = TransitDurationFormatter.formatBetween(r.fromTime, r.toTime),
                        fromStopName = fromLabel,
                        toStopName = toLabel,
                        timeMissing = fromMissing,
                        arrivalMissing = toMissing,
                        nearbyNote = if (noteLines.isEmpty()) null
                            else (noteLines + getString(R.string.nearby_time_may_differ)).joinToString("\n"),
                        sortMinutes = NearbyTimes.minutes(r.fromTime) ?: nf?.let { NearbyTimes.minutes(it.time) }
                    )
                }
            }

            // Time order from the start of the day (a 12:15 AM bus comes first); buses with no usable time go last.
            val ordered = items.sortedBy { it.sortMinutes ?: Int.MAX_VALUE }
            val now = Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }
            val glowIndexes = comingUpIndexes(ordered, now)
            val shown = ordered.mapIndexed { i, item -> if (i in glowIndexes) item.copy(glow = true) else item }

            adapter.submit(shown)
            // Land on the buses that matter now, leaving the card above them visible so the person knows more is above.
            val first = glowIndexes.minOrNull()
            if (first != null && first >= 2) {
                recycler.post {
                    (recycler.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(first - 1, 0)
                }
            }
            recycler.scheduleLayoutAnimation()
            tvEmpty.setText(emptyRes)
            tvEmpty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
            if (shown.isNotEmpty()) {
                AdMobAdsManager.loadNativeAds(this@SearchActivity, shown.size) { nativeAds, _ ->
                    if (!isFinishing && !isDestroyed && nativeAds.isNotEmpty()) {
                        adapter.submit(shown, nativeAds)
                    }
                }
            }
        }
    }

    /**
     * Cards to light up: the one bus that just left plus everything in the next 20 minutes.
     * If nothing leaves in the next 20 minutes, the next three buses instead. If every bus has gone, none.
     */
    private fun comingUpIndexes(list: List<BusItem>, now: Int): Set<Int> {
        val firstUpcoming = list.indexOfFirst { (it.sortMinutes ?: -1) >= now }
        if (firstUpcoming < 0) return emptySet()
        val result = mutableSetOf<Int>()
        if (firstUpcoming > 0) result.add(firstUpcoming - 1)
        var i = firstUpcoming
        while (i < list.size && (list[i].sortMinutes ?: Int.MAX_VALUE) <= now + 20) { result.add(i); i++ }
        if (i == firstUpcoming) {
            var taken = 0
            while (i < list.size && taken < 3 && list[i].sortMinutes != null) { result.add(i); i++; taken++ }
        }
        return result
    }
}
