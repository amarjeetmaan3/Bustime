package com.bustime.app.ui.home

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.bustime.app.R
import com.bustime.app.ads.AdMobAdsManager
import com.bustime.app.ui.common.GlowBorderDrawable
import com.bustime.app.ui.common.applyBouncyPress
import com.bustime.app.utils.ContactActions
import com.bustime.app.utils.LanguageHelper
import com.bustime.app.utils.TimeFormat
import com.google.android.gms.ads.nativead.NativeAd

data class RouteStripStop(
    val name: String,
    val time: String,
    val isUserStop: Boolean,
    val hasTime: Boolean,
    val isFrom: Boolean = false,
    val isTo: Boolean = false
)

data class BusItem(
    val routeId: String,
    val time: String,
    val title: String,
    val extra: String?,
    val contact: String?,
    val arrivalTime: String? = null,
    val durationLabel: String? = null,
    val serviceBadge: String? = null,
    val isStandMode: Boolean = false,
    val fromStopName: String? = null,
    val toStopName: String? = null,
    val routeSubtitle: String? = null,
    val metaPill: String? = null,
    val timeMissing: Boolean = false,
    val arrivalMissing: Boolean = false,
    val nearbyNote: String? = null,
    val sortMinutes: Int? = null,
    val glow: Boolean = false,
    val routeStripStops: List<RouteStripStop> = emptyList()
)

class BusAdapter(private val onClick: (BusItem) -> Unit) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private var items: List<BusItem> = emptyList()
    private var nativeAds: List<Pair<Int, NativeAd>> = emptyList()
    private var nativePositions: List<Int> = emptyList()

    class RouteVH(view: View) : RecyclerView.ViewHolder(view) {
        val strip: LinearLayout = view.findViewById(R.id.routeStripContainer)
        val tvTitle: TextView = view.findViewById(R.id.tvBusTitle)
        val tvService: TextView = view.findViewById(R.id.tvBusService)
        val tvExtra: TextView = view.findViewById(R.id.tvBusExtra)
        val btnCall: View = view.findViewById(R.id.btnBusCall)
        val footer: View = view.findViewById(R.id.busFooter)
        val glowBorder: View = view.findViewById(R.id.glowBorder)
    }

    class StandVH(view: View) : RecyclerView.ViewHolder(view) {
        val tvTitle: TextView = view.findViewById(R.id.tvStandBusTitle)
        val tvRoute: TextView = view.findViewById(R.id.tvStandBusRoute)
        val tvMeta: TextView = view.findViewById(R.id.tvStandBusMeta)
        val strip: LinearLayout = view.findViewById(R.id.routeStripContainer)
        val btnCall: View = view.findViewById(R.id.btnStandBusCall)
        val glowBorder: View = view.findViewById(R.id.glowBorder)
    }

    fun submit(list: List<BusItem>, ads: List<Pair<Int, NativeAd>> = emptyList()) {
        items = list
        nativeAds = ads.sortedBy { it.first }
        nativePositions = nativeAds.mapIndexed { index, slot -> slot.first + index }
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int {
        val adIndex = nativePositions.indexOf(position)
        if (adIndex >= 0) return TYPE_NATIVE_BASE + adIndex
        val itemIndex = position - nativePositions.count { it < position }
        return if (items[itemIndex].isStandMode) TYPE_STAND else TYPE_ROUTE
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when {
            viewType >= TYPE_NATIVE_BASE -> {
                val adIndex = viewType - TYPE_NATIVE_BASE
                object : RecyclerView.ViewHolder(
                    AdMobAdsManager.buildNativeAdView(parent.context, nativeAds[adIndex].second)
                ) {}
            }
            viewType == TYPE_STAND -> StandVH(inflater.inflate(R.layout.item_bus_stand, parent, false))
            else -> RouteVH(inflater.inflate(R.layout.item_bus, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val viewType = getItemViewType(position)
        if (viewType >= TYPE_NATIVE_BASE) return
        val itemIndex = position - nativePositions.count { it < position }
        val item = items[itemIndex]

        if (holder is StandVH) {
            holder.tvTitle.text = item.title
            bindOptionalText(holder.tvRoute, item.routeSubtitle)
            bindOptionalText(holder.tvMeta, item.metaPill)
            bindRouteStrip(holder.strip, item.routeStripStops)
            bindGlow(holder.glowBorder, item.glow, 18f)
            bindCall(holder.btnCall, item.contact)
            holder.itemView.applyBouncyPress()
            holder.itemView.setOnClickListener { onClick(item) }
            return
        }

        val routeHolder = holder as RouteVH
        routeHolder.tvTitle.text = item.title
        bindOptionalText(routeHolder.tvService, item.routeSubtitle)
        bindOptionalText(routeHolder.tvExtra, item.extra)
        bindRouteStripVertical(routeHolder.strip, item.routeStripStops)
        bindGlow(routeHolder.glowBorder, item.glow, 20f)
        bindCall(routeHolder.btnCall, item.contact)
        routeHolder.footer.visibility = if (!item.extra.isNullOrBlank() || !item.contact.isNullOrBlank()) View.VISIBLE else View.GONE
        routeHolder.itemView.applyBouncyPress()
        routeHolder.itemView.setOnClickListener { onClick(item) }
    }

    private fun bindOptionalText(view: TextView, value: String?) {
        if (value.isNullOrBlank()) {
            view.visibility = View.GONE
        } else {
            view.text = value
            view.visibility = View.VISIBLE
        }
    }

    private fun bindCall(view: View, contact: String?) {
        if (contact.isNullOrEmpty()) {
            view.visibility = View.GONE
            view.setOnClickListener(null)
        } else {
            view.visibility = View.VISIBLE
            view.applyBouncyPress()
            view.setOnClickListener { ContactActions.dial(it.context, contact) }
        }
    }

    private fun bindRouteStripVertical(container: LinearLayout, stops: List<RouteStripStop>) {
        container.removeAllViews()
        container.visibility = if (stops.isEmpty()) View.GONE else View.VISIBLE
        if (stops.isEmpty()) return

        val density = container.resources.displayMetrics.density
        fun dp(value: Int) = (value * density + 0.5f).toInt()
        val amber = 0xFFF59E0B.toInt()
        val fromGreen = 0xFF1E9E5A.toInt()
        val toRed = 0xFFD93B3B.toInt()
        val primary = ContextCompat.getColor(container.context, R.color.textPrimary)
        val secondary = ContextCompat.getColor(container.context, R.color.textSecondary)
        val muted = ContextCompat.getColor(container.context, R.color.textMuted)
        val nameSize = if (LanguageHelper.current() == "en") 15f else 16f

        stops.forEachIndexed { index, stop ->
            val row = LinearLayout(container.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(34)
                setPadding(0, dp(3), 0, dp(3))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val marker = LinearLayout(container.context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(20), ViewGroup.LayoutParams.MATCH_PARENT)
            }
            marker.addView(View(container.context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(when {
                        stop.isFrom -> fromGreen
                        stop.isTo -> toRed
                        else -> amber
                    })
                }
                layoutParams = LinearLayout.LayoutParams(dp(12), dp(12))
            })
            row.addView(marker)

            val nameColumn = LinearLayout(container.context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(7)
                    marginEnd = dp(6)
                }
            }
            nameColumn.addView(TextView(container.context).apply {
                text = stop.name
                maxLines = 2
                setTextColor(if (stop.isUserStop) primary else secondary)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, nameSize)
                typeface = Typeface.create("sans-serif", if (stop.isUserStop) Typeface.BOLD else Typeface.NORMAL)
                includeFontPadding = true
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            row.addView(nameColumn)

            val (digits, suffix) = TimeFormat.shortDisplayParts(stop.time)
            val formatted = SpannableStringBuilder(digits)
            if (suffix.isNotEmpty()) {
                formatted.append(" ")
                val suffixStart = formatted.length
                formatted.append(suffix)
                formatted.setSpan(RelativeSizeSpan(10.5f / 16.5f), suffixStart, formatted.length, 0)
                formatted.setSpan(StyleSpan(Typeface.NORMAL), suffixStart, formatted.length, 0)
            }
            row.addView(TextView(container.context).apply {
                text = formatted
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
                textAlignment = View.TEXT_ALIGNMENT_VIEW_END
                maxLines = 1
                includeFontPadding = true
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16.5f)
                typeface = Typeface.create("monospace", Typeface.BOLD)
                setTextColor(when {
                    !stop.isUserStop -> amber
                    !stop.hasTime -> muted
                    else -> primary
                })
                layoutParams = LinearLayout.LayoutParams(dp(90), ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            container.addView(row)

            if (index < stops.lastIndex) {
                val separator = LinearLayout(container.context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(16))
                }
                separator.addView(TextView(container.context).apply {
                    text = "\u2193"
                    gravity = Gravity.CENTER
                    setTextColor(muted)
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
                    includeFontPadding = false
                    layoutParams = LinearLayout.LayoutParams(dp(20), ViewGroup.LayoutParams.MATCH_PARENT)
                })
                container.addView(separator)
            }
        }
    }

    private fun bindRouteStrip(container: LinearLayout, stops: List<RouteStripStop>) {
        container.removeAllViews()
        container.visibility = if (stops.isEmpty()) View.GONE else View.VISIBLE
        if (stops.isEmpty()) return

        val density = container.resources.displayMetrics.density
        fun dp(value: Int) = (value * density + 0.5f).toInt()
        fun dpFloat(value: Float) = (value * density + 0.5f).toInt()
        val amber = 0xFFF59E0B.toInt()
        val rail = ContextCompat.getColor(container.context, R.color.divider)
        val primary = ContextCompat.getColor(container.context, R.color.colorPrimary)
        val userText = ContextCompat.getColor(container.context, R.color.textPrimary)
        val secondary = ContextCompat.getColor(container.context, R.color.textSecondary)
        val muted = ContextCompat.getColor(container.context, R.color.textMuted)

        stops.forEachIndexed { index, stop ->
            val column = LinearLayout(container.context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val track = FrameLayout(container.context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(18)
                )
            }
            if (stops.size > 1) {
                val line = View(container.context).apply {
                    setBackgroundColor(rail)
                    val left = if (index == 0) dp(42) else 0
                    val right = if (index == stops.lastIndex) dp(42) else 0
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(2), Gravity.CENTER_VERTICAL
                    ).apply {
                        leftMargin = left
                        rightMargin = right
                    }
                }
                track.addView(line)

                // Direction arrows (left to right) on the line, evenly spaced: 1 at the quarter point
                // (centre of the right half of this column), 1 at the middle (right edge of this column)
                // and 1 at the three-quarter point (centre of the left half of the next column).
                fun arrow(gravity: Int) = TextView(container.context).apply {
                    text = "\u203A"
                    setTextColor(muted)
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    includeFontPadding = false
                    this.gravity = Gravity.CENTER
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, gravity
                    )
                }
                fun half(vararg gravities: Int) = FrameLayout(container.context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                    gravities.forEach { addView(arrow(it)) }
                }
                val arrows = LinearLayout(container.context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    addView(if (index > 0) half(Gravity.CENTER) else half())
                    addView(
                        if (index < stops.lastIndex) half(Gravity.CENTER, Gravity.END or Gravity.CENTER_VERTICAL) else half()
                    )
                }
                track.addView(arrows)
            }
            val dot = View(container.context).apply {
                val shape = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    if (stop.isUserStop) {
                        setColor(android.graphics.Color.TRANSPARENT)
                        setStroke(dp(3), primary)
                    } else {
                        setColor(amber)
                        setStroke(dp(1), amber)
                    }
                }
                background = shape
                layoutParams = FrameLayout.LayoutParams(dp(11), dp(11), Gravity.CENTER)
            }
            track.addView(dot)
            column.addView(track)

            val name = TextView(container.context).apply {
                text = stop.name
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                maxLines = 2
                setTextColor(if (stop.isUserStop) userText else secondary)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, if (LanguageHelper.current() == "en") 14f else 15f)
                typeface = Typeface.create("sans-serif", if (stop.isUserStop) Typeface.BOLD else Typeface.NORMAL)
                minHeight = dp(38)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(2) }
            }
            column.addView(name)

            val (timeDigits, timeSuffix) = TimeFormat.shortDisplayParts(stop.time)
            val timeText = SpannableStringBuilder(timeDigits)
            if (timeSuffix.isNotEmpty()) {
                timeText.append(" ")
                val suffixStart = timeText.length
                timeText.append(timeSuffix)
                timeText.setSpan(RelativeSizeSpan(10.5f / 17f), suffixStart, timeText.length, 0)
            }
            val time = TextView(container.context).apply {
                text = timeText
                maxLines = 1
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                typeface = Typeface.create("monospace", Typeface.BOLD)
                textSize = 17f
                setTextColor(
                    when {
                        !stop.isUserStop -> amber
                        !stop.hasTime -> muted
                        else -> primary
                    }
                )
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(1) }
            }
            column.addView(time)
            container.addView(column)
        }
    }

    private fun bindGlow(view: View, glow: Boolean, cornerDp: Float) {
        val current = view.background as? GlowBorderDrawable
        if (!glow) {
            current?.stop()
            view.background = null
            view.visibility = View.GONE
            return
        }
        val density = view.resources.displayMetrics.density
        val drawable = current ?: GlowBorderDrawable(cornerDp * density, 3f * density)
        view.background = drawable
        view.visibility = View.VISIBLE
        drawable.start()
    }

    private fun glowOf(holder: RecyclerView.ViewHolder): GlowBorderDrawable? = when (holder) {
        is RouteVH -> holder.glowBorder.background as? GlowBorderDrawable
        is StandVH -> holder.glowBorder.background as? GlowBorderDrawable
        else -> null
    }

    override fun onViewAttachedToWindow(holder: RecyclerView.ViewHolder) {
        super.onViewAttachedToWindow(holder)
        glowOf(holder)?.start()
    }

    override fun onViewDetachedFromWindow(holder: RecyclerView.ViewHolder) {
        super.onViewDetachedFromWindow(holder)
        glowOf(holder)?.stop()
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        super.onViewRecycled(holder)
        glowOf(holder)?.stop()
    }

    override fun getItemCount(): Int = items.size + nativeAds.size

    companion object {
        private const val TYPE_ROUTE = 0
        private const val TYPE_STAND = 1
        private const val TYPE_NATIVE_BASE = 100
    }
}
