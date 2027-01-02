package com.bustime.app.ui.search

import android.content.Intent
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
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
import com.bustime.app.ui.details.RouteDetailActivity
import com.bustime.app.ui.home.BusAdapter
import com.bustime.app.ui.home.BusItem
import com.bustime.app.ui.home.RouteStripStop
import com.bustime.app.utils.AnalyticsHelper
import com.bustime.app.utils.LanguageHelper
import com.bustime.app.utils.NearbyTimes
import java.util.Calendar
import com.bustime.app.utils.TimeFormat
import kotlinx.coroutines.launch

/**
 * Search results for From → To routes and buses passing a selected stand.
 */
class SearchActivity : AppCompatActivity() {

    // Accept only the first route tap until its detail screen has opened.
    private var routeNavigationPending = false
    private var routeDetailWasLaunched = false
    // Each accepted tap gets a token; only the latest token may open a detail screen.
    private var navToken = 0

    private fun releaseRouteLock() {
        routeNavigationPending = false
        findViewById<View>(R.id.recyclerViewResults)?.alpha = 1f
    }

    override fun onResume() {
        super.onResume()
        // Re-enable route selection only after returning from RouteDetailActivity.
        if (routeDetailWasLaunched) {
            routeDetailWasLaunched = false
            releaseRouteLock()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_search)

        findViewById<Button>(R.id.btnBackSearch).visibility = View.GONE
        findViewById<View>(R.id.btnNavBackSearch)?.setOnClickListener { finish() }
        findViewById<View>(R.id.btnRefreshSearch)?.setOnClickListener { btn ->
            btn.animate().rotationBy(360f).setDuration(350).withEndAction { recreate() }.start()
        }

        AdMobAdsManager.warmUp(this)
        val mode = intent.getStringExtra("MODE")
        if (mode == null) {
            finish()
            return
        }

        val tvTitle = findViewById<TextView>(R.id.tvSearchTitle)
        val tvSubtitle = findViewById<TextView>(R.id.tvSearchSubtitle)
        val tvEmpty = findViewById<TextView>(R.id.tvSearchEmpty)
        val tvLegend = findViewById<TextView>(R.id.tvSearchRouteLegend)
        val recycler = findViewById<RecyclerView>(R.id.recyclerViewResults)
        recycler.layoutManager = LinearLayoutManager(this)
        val adapter = BusAdapter { item ->
            // Ignore rapid/repeated taps while the first selected route is waiting to open.
            if (routeNavigationPending || isFinishing || isDestroyed) return@BusAdapter
            routeNavigationPending = true
            val token = ++navToken
            // Immediate visual feedback that the tap was accepted.
            recycler.alpha = 0.55f
            // Safety net: never leave the list locked if the open takes unusually long.
            recycler.postDelayed({
                if (!routeDetailWasLaunched && !isFinishing && !isDestroyed) releaseRouteLock()
            }, 8000)

            val detailIntent = Intent(this, RouteDetailActivity::class.java)
                .putExtra("ROUTE_ID", item.routeId)
            if (mode == "route") {
                intent.getStringExtra("FROM_ID")?.let { detailIntent.putExtra("SEARCH_FROM_ID", it) }
                intent.getStringExtra("TO_ID")?.let { detailIntent.putExtra("SEARCH_TO_ID", it) }
            }
            AdMobAdsManager.maybeShowFullscreen(this) {
                if (token == navToken && !isFinishing && !isDestroyed) {
                    routeDetailWasLaunched = true
                    startActivity(detailIntent)
                }
            }
        }
        recycler.adapter = adapter

        val repo = AppRepository.getInstance(this)

        lifecycleScope.launch {
            val lang = LanguageHelper.current()
            val stopsByRoute = repo.getAllRouteStops().groupBy { it.routeId }
                .mapValues { (_, stops) -> stops.sortedBy { it.stopOrder } }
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
                val nearbyByRoute = results.associate { result ->
                    result.routeId to if (result.atTime.isNullOrBlank()) {
                        NearbyTimes.find(stopsByRoute[result.routeId], standId, true)
                    } else null
                }
                val names = repo.getPlacesById(
                    results.flatMap { listOf(it.routeFromId, it.routeToId) }.toSet() + standId +
                        nearbyByRoute.values.mapNotNull { it?.placeId }
                )
                fun name(id: String) = names[id]?.displayName(lang) ?: id

                tvTitle.text = getString(R.string.passing_buses)
                tvSubtitle.text = "${stand.displayName(lang)} • ${getString(R.string.buses_found_count, results.size)}"
                tvSubtitle.visibility = View.VISIBLE
                emptyRes = R.string.no_stand_buses

                items = results.map { result ->
                    val routeEndpoints = "${name(result.routeFromId)} → ${name(result.routeToId)}"
                    val primaryTitle = routeEndpoints
                    val subtitle = result.serviceName?.takeIf { it.isNotBlank() }
                    val routeStops = stopsByRoute[result.routeId].orEmpty()
                    val selectedStops = listOfNotNull(
                        routeStops.firstOrNull { it.placeId == standId },
                        nearbyByRoute[result.routeId]?.let { nearby ->
                            routeStops.firstOrNull { it.placeId == nearby.placeId }
                        }
                    ).distinctBy { it.stopOrder }.sortedBy { it.stopOrder }
                    val strip = selectedStops.map { stop ->
                        val isUserStop = stop.placeId == standId
                        RouteStripStop(
                            name = name(stop.placeId),
                            time = if (isUserStop && stop.time.isNullOrBlank()) "--" else TimeFormat.format(stop.time),
                            isUserStop = isUserStop,
                            hasTime = !stop.time.isNullOrBlank()
                        )
                    }
                    val nearbyTime = nearbyByRoute[result.routeId]?.time
                    BusItem(
                        routeId = result.routeId,
                        time = "--",
                        title = primaryTitle,
                        extra = result.info?.takeIf { it.isNotBlank() },
                        contact = result.contact,
                        isStandMode = true,
                        routeSubtitle = subtitle,
                        metaPill = result.info?.takeIf { it.isNotBlank() },
                        timeMissing = result.atTime.isNullOrBlank(),
                        sortMinutes = NearbyTimes.minutes(result.atTime) ?: NearbyTimes.minutes(nearbyTime),
                        routeStripStops = strip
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
                val nearFrom = results.associate { result ->
                    val routeStops = stopsByRoute[result.routeId]
                    val toIdx = routeStops?.indexOfLast { it.placeId == toId } ?: -1
                    val maxIdx = if (toIdx > 0) toIdx - 1 else Int.MAX_VALUE
                    result.routeId to if (result.fromTime.isNullOrBlank()) {
                        NearbyTimes.find(routeStops, fromId, true, toId, maxIndex = maxIdx)
                    } else null
                }
                val nearTo = results.associate { result ->
                    val routeStops = stopsByRoute[result.routeId]
                    val fromIdx = routeStops?.indexOfFirst { it.placeId == fromId } ?: -1
                    val minIdx = if (fromIdx >= 0) fromIdx + 1 else 0
                    result.routeId to if (result.toTime.isNullOrBlank()) {
                        NearbyTimes.find(routeStops, toId, false, fromId, minIndex = minIdx)
                    } else null
                }
                val names = repo.getPlacesById(
                    results.flatMap { listOf(it.routeFromId, it.routeToId) }.toSet() + fromId + toId +
                        nearFrom.values.mapNotNull { it?.placeId } + nearTo.values.mapNotNull { it?.placeId }
                )
                fun name(id: String) = names[id]?.displayName(lang) ?: id

                val fromLabel = name(fromId)
                val toLabel = name(toId)
                val legend = SpannableString(
                    getString(
                        R.string.search_route_legend_from_to_nearby,
                        "\u25CF From",
                        "\u25CF To",
                        "\u25CF " + getString(R.string.search_route_legend_nearby_label)
                    )
                )
                val legendColors = intArrayOf(0xFF1E9E5A.toInt(), 0xFFD93B3B.toInt(), 0xFFF59E0B.toInt())
                var legendDot = legend.indexOf("\u25CF")
                legendColors.forEach { color ->
                    if (legendDot >= 0) {
                        legend.setSpan(ForegroundColorSpan(color), legendDot, legendDot + 1, 0)
                        legendDot = legend.indexOf("\u25CF", legendDot + 1)
                    }
                }
                tvLegend.text = legend
                tvTitle.text = getString(R.string.available_buses)
                tvSubtitle.text = "$fromLabel → $toLabel • ${getString(R.string.buses_found_count, results.size)}"
                tvSubtitle.visibility = View.VISIBLE
                emptyRes = R.string.no_buses

                items = results.map { result ->
                    val routeEndpoints = "${name(result.routeFromId)} → ${name(result.routeToId)}"
                    val primaryTitle = routeEndpoints
                    val serviceLabel = result.serviceName?.takeIf { it.isNotBlank() }
                    val footerInfo = result.info?.takeIf { it.isNotBlank() }
                    val routeStops = stopsByRoute[result.routeId].orEmpty()
                    val selectedStops = listOfNotNull(
                        routeStops.firstOrNull { it.placeId == fromId },
                        nearFrom[result.routeId]?.let { nearby -> routeStops.firstOrNull { it.placeId == nearby.placeId } },
                        nearTo[result.routeId]?.let { nearby -> routeStops.firstOrNull { it.placeId == nearby.placeId } },
                        routeStops.firstOrNull { it.placeId == toId }
                    ).distinctBy { it.stopOrder }.sortedBy { it.stopOrder }
                    val strip = selectedStops.map { stop ->
                        val isUserStop = stop.placeId == fromId || stop.placeId == toId
                        RouteStripStop(
                            name = name(stop.placeId),
                            time = if (isUserStop && stop.time.isNullOrBlank()) "--" else TimeFormat.format(stop.time),
                            isUserStop = isUserStop,
                            hasTime = !stop.time.isNullOrBlank(),
                            isFrom = stop.placeId == fromId,
                            isTo = stop.placeId == toId
                        )
                    }
                    BusItem(
                        routeId = result.routeId,
                        time = "--",
                        title = primaryTitle,
                        extra = footerInfo,
                        routeSubtitle = serviceLabel,
                        contact = result.contact,
                        fromStopName = fromLabel,
                        toStopName = toLabel,
                        timeMissing = result.fromTime.isNullOrBlank(),
                        arrivalMissing = result.toTime.isNullOrBlank(),
                        sortMinutes = NearbyTimes.minutes(result.fromTime)
                            ?: nearFrom[result.routeId]?.let { NearbyTimes.minutes(it.time) },
                        routeStripStops = strip
                    )
                }
            }

            // Actual searched-stop time first; otherwise the nearest real same-route stop time.
            // Null times remain last, including across midnight (00:xx sorts first).
            val ordered = items.sortedWith(
                compareBy<BusItem>({ it.sortMinutes ?: Int.MAX_VALUE }, { it.routeId })
            )
            val now = Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }
            val glowIndexes = comingUpIndexes(ordered, now)
            val shown = ordered.mapIndexed { i, item -> if (i in glowIndexes) item.copy(glow = true) else item }

            adapter.submit(shown)
            val first = glowIndexes.minOrNull()
            val last = glowIndexes.maxOrNull()
            val initialAnchor = if (first != null && first >= 2) first - 1 else 0
            if (initialAnchor > 0) {
                recycler.post {
                    (recycler.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(initialAnchor, 0)
                }
            }
            recycler.scheduleLayoutAnimation()
            tvEmpty.setText(emptyRes)
            tvEmpty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
            tvLegend.visibility = if (shown.isEmpty()) View.GONE else View.VISIBLE
            if (shown.isNotEmpty()) {
                AdMobAdsManager.loadNativeAds(
                    this@SearchActivity,
                    shown.size,
                    initialAnchor,
                    first,
                    last
                ) { nativeAds, _ ->
                    if (!isFinishing && !isDestroyed && nativeAds.isNotEmpty()) {
                        val lm = recycler.layoutManager as? LinearLayoutManager
                        val visiblePos = lm?.findFirstVisibleItemPosition() ?: RecyclerView.NO_POSITION
                        val visibleTop = if (visiblePos >= 0) lm?.findViewByPosition(visiblePos)?.top ?: 0 else 0
                        adapter.submit(shown, nativeAds)
                        if (visiblePos >= 0 && lm != null) {
                            val adsBefore = nativeAds.count { it.first <= visiblePos }
                            if (adsBefore > 0) {
                                lm.scrollToPositionWithOffset(visiblePos + adsBefore, visibleTop)
                            }
                        }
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
