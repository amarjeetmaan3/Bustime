package com.bustime.app.ads

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.bustime.app.R
import com.bustime.app.utils.Constants
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.appopen.AppOpenAd
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.nativead.MediaView
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdView
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Remotely controlled switches and ad unit IDs. Unit IDs left blank fall back to Google's official
 * test units, which is only allowed in debuggable builds (see [AdMobAdsManager.unitOrTest]).
 */
data class AdConfig(
    val bannerEnabled: Boolean = false,
    val mainBannerEnabled: Boolean = false,
    val bookBusBannerEnabled: Boolean = false,
    val nativeEnabled: Boolean = false,
    val resultsNativeEnabled: Boolean = false,
    val fullscreenEnabled: Boolean = false,
    val appOpenEnabled: Boolean = false,
    val busEvery: Int = 4,
    val fullscreenEvery: Int = 5,
    val appOpenEvery: Int = 1,
    val launchCycleEvery: Int = 3,
    val nightStartHour: Int = 20,
    val nightEndHour: Int = 6,
    val bannerUnitId: String = "",
    val nativeUnitId: String = "",
    val interstitialUnitId: String = "",
    val appOpenUnitId: String = "",
    val myEnabled: Boolean = false,
    val myEveryOpen: Boolean = false,
    val myMaxPerDay: Int = 1
)

/** Google AdMob ads with the Google UMP consent flow. CustomPopupManager (own campaigns) is untouched. */
object AdMobAdsManager {
    // Google's documented sample ad units. They never serve real ads.
    // New installs see no launch popup / App Open ad for their first few opens.
    private const val AD_FREE_FIRST_OPENS = 3

    private const val TEST_BANNER = "ca-app-pub-3940256099942544/9214589741"
    private const val TEST_NATIVE = "ca-app-pub-3940256099942544/2247696110"
    private const val TEST_INTERSTITIAL = "ca-app-pub-3940256099942544/1033173712"
    private const val TEST_APP_OPEN = "ca-app-pub-3940256099942544/9257395921"

    private const val LIVE_BANNER = "ca-app-pub-9324657457517005/7394786506"
    private const val LIVE_NATIVE = "ca-app-pub-9324657457517005/8108725074"
    private const val LIVE_INTERSTITIAL = "ca-app-pub-9324657457517005/4031994670"
    private const val LIVE_APP_OPEN = "ca-app-pub-9324657457517005/1629192619"

    // Ad settings are cached so a route tap never waits on the network, and concurrent requests share one fetch.
    private const val CONFIG_TTL_MS = 10 * 60 * 1000L
    private const val CONFIG_FAIL_TTL_MS = 30 * 1000L
    // A route tap must never wait longer than this for settings/consent/ad load before the route just opens.
    private const val FULLSCREEN_MAX_WAIT_MS = 3000L
    private const val PREPARE_WATCHDOG_MS = 20000L

    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val waiting = mutableListOf<(Boolean) -> Unit>()
    @Volatile private var ready = false
    @Volatile private var preparing = false
    private var prepareAttempt = 0
    @Volatile private var cachedConfig: AdConfig? = null
    @Volatile private var cachedAtMs = 0L
    @Volatile private var cachedTtlMs = 0L
    @Volatile private var lastFetchOk = false
    private var configFetching = false
    private val configWaiters = mutableListOf<(AdConfig) -> Unit>()
    private val mobileAdsStarted = AtomicBoolean(false)

    private fun isDebuggable(context: Context) =
        (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0

    private fun unitOrTest(context: Context, configured: String, test: String): String? = when {
        // Never serve live account ads while developing or testing the app.
        isDebuggable(context) -> test
        configured.isNotBlank() -> configured
        else -> null
    }

    /** Runs the consent flow once, starts the SDK only when Google says ads may be requested. */
    private fun prepare(activity: Activity, callback: (Boolean) -> Unit) {
        synchronized(lock) {
            if (ready) { main.post { callback(true) }; return }
            waiting.add(callback)
            if (preparing) return
            preparing = true
            prepareAttempt++
        }
        val attempt = prepareAttempt
        // If consent/SDK preparation stalls, release everyone waiting (without ads) instead of hanging forever.
        main.postDelayed({
            var stuck: List<(Boolean) -> Unit> = emptyList()
            synchronized(lock) {
                if (preparing && attempt == prepareAttempt) {
                    preparing = false
                    stuck = waiting.toList()
                    waiting.clear()
                }
            }
            stuck.forEach { it(false) }
        }, PREPARE_WATCHDOG_MS)
        fun finish(canRequest: Boolean) {
            if (canRequest && mobileAdsStarted.compareAndSet(false, true)) {
                MobileAds.initialize(activity.applicationContext) {}
            }
            val callbacks: List<(Boolean) -> Unit>
            synchronized(lock) {
                ready = canRequest
                preparing = false
                callbacks = waiting.toList()
                waiting.clear()
            }
            main.post { callbacks.forEach { it(canRequest) } }
        }
        try {
            val consent = UserMessagingPlatform.getConsentInformation(activity)
            consent.requestConsentInfoUpdate(
                activity,
                ConsentRequestParameters.Builder().build(),
                {
                    UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) {
                        finish(consent.canRequestAds())
                    }
                },
                { finish(consent.canRequestAds()) }
            )
        } catch (_: Exception) {
            finish(false)
        }
    }

    private fun refresh(context: Context, callback: (AdConfig) -> Unit) {
        val cached = cachedConfig
        if (cached != null && SystemClock.elapsedRealtime() - cachedAtMs < cachedTtlMs) {
            main.post { callback(cached) }
            return
        }
        val startFetch: Boolean
        synchronized(lock) {
            configWaiters.add(callback)
            startFetch = !configFetching
            if (startFetch) configFetching = true
        }
        if (!startFetch) return
        Thread {
            lastFetchOk = false
            val config = fetchConfig()
            val ok = lastFetchOk
            val waiters: List<(AdConfig) -> Unit>
            synchronized(lock) {
                cachedConfig = config
                cachedAtMs = SystemClock.elapsedRealtime()
                cachedTtlMs = if (ok) CONFIG_TTL_MS else CONFIG_FAIL_TTL_MS
                waiters = configWaiters.toList()
                configWaiters.clear()
                configFetching = false
            }
            main.post { waiters.forEach { it(config) } }
        }.start()
    }

    /** Loads the ad settings in the background so the first route tap does not wait for the network. */
    fun warmUp(context: Context) = refresh(context) { }

    private fun fetchConfig(): AdConfig {
        return try {
            val endpoint = Constants.SUPABASE_URL.trimEnd('/') + "/rest/v1/ad_settings?select=config&id=eq.1"
            val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 7000
                setRequestProperty("apikey", Constants.SUPABASE_ANON_KEY)
            }
            try {
                if (connection.responseCode !in 200..299) return AdConfig()
                val rows = org.json.JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
                lastFetchOk = true
                val root = rows.optJSONObject(0)?.optJSONObject("config") ?: return AdConfig()
                // Admin master switch: when OFF every AdMob format stays disabled (AdConfig() has all formats off).
                if (!root.optBoolean("all_ads_enabled", true)) return AdConfig()
                val cfg = root.optJSONObject("admob") ?: root.optJSONObject("startio") ?: JSONObject()
                val myCfg = root.optJSONObject("my") ?: JSONObject()
                AdConfig(
                    bannerEnabled = cfg.optBoolean("banner_enabled", false),
                    mainBannerEnabled = cfg.optBoolean("main_banner_enabled", false),
                    bookBusBannerEnabled = cfg.optBoolean("book_bus_banner_enabled", false),
                    nativeEnabled = cfg.optBoolean("native_enabled", false),
                    resultsNativeEnabled = cfg.optBoolean("results_native_enabled", false),
                    fullscreenEnabled = cfg.optBoolean("fullscreen_enabled", true),
                    appOpenEnabled = cfg.optBoolean("app_open_enabled", true),
                    busEvery = cfg.optInt("bus_every", 4).coerceIn(1, 20),
                    fullscreenEvery = cfg.optInt("fullscreen_every", 5).coerceIn(2, 20),
                    appOpenEvery = cfg.optInt("app_open_every", 1).coerceIn(1, 20),
                    launchCycleEvery = cfg.optInt("launch_cycle_every", 3).coerceIn(1, 20),
                    nightStartHour = cfg.optInt("night_start_hour", 20).coerceIn(0, 23),
                    nightEndHour = cfg.optInt("night_end_hour", 6).coerceIn(0, 23),
                    bannerUnitId = cfg.optString("banner_unit_id").trim().ifBlank { LIVE_BANNER },
                    nativeUnitId = cfg.optString("native_unit_id").trim().ifBlank { LIVE_NATIVE },
                    interstitialUnitId = cfg.optString("interstitial_unit_id").trim().ifBlank { LIVE_INTERSTITIAL },
                    appOpenUnitId = cfg.optString("app_open_unit_id").trim().ifBlank { LIVE_APP_OPEN },
                    myEnabled = myCfg.optBoolean("enabled", false),
                    myEveryOpen = myCfg.optBoolean("every_open", false),
                    myMaxPerDay = myCfg.optInt("max_per_day", 1).coerceIn(1, 50)
                )
            } finally {
                connection.disconnect()
            }
        } catch (_: Exception) {
            AdConfig()
        }
    }

    private fun gone(context: Context) = context is Activity && (context.isFinishing || context.isDestroyed)

    /** Night window uses the device's local clock; defaults to 20:00–06:00. */
    private fun isInsideNightWindow(config: AdConfig): Boolean {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val start = config.nightStartHour.coerceIn(0, 23)
        val end = config.nightEndHour.coerceIn(0, 23)
        return if (start < end) hour >= start && hour < end else hour >= start || hour < end
    }

    /**
     * One persistent launch cycle. The first N-1 slots may show the owner's Custom Popup;
     * slot N is reserved exclusively for AdMob App Open. A skipped/failed AdMob slot never
     * falls back to the Custom Popup, preventing two consecutive launch interruptions.
     */
    fun runLaunchAdCycle(activity: Activity, onShowCustomPopup: (onShown: () -> Unit) -> Unit) {
        if (gone(activity)) return
        refresh(activity) { config ->
            if (gone(activity)) return@refresh
            // Owner override: when "Show on every app open" is enabled, bypass the first-3-opens delay,
            // launch cycle slots, and daily cap (master switch, campaign enabled, and dates still apply).
            if (config.myEnabled && config.myEveryOpen) {
                onShowCustomPopup {}
                return@refresh
            }
            val cycle = config.launchCycleEvery.coerceIn(1, 20)
            val prefs = activity.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            val totalOpens = prefs.getInt("launch_total_opens", 0) + 1
            prefs.edit().putInt("launch_total_opens", totalOpens).apply()
            if (totalOpens <= AD_FREE_FIRST_OPENS) return@refresh
            val previousCycle = prefs.getInt("launch_ads_cycle_length", 0)
            if (previousCycle != cycle) {
                prefs.edit().putInt("launch_ads_cycle_length", cycle).putInt("launch_ads_cycle_count", 0).apply()
            }
            val previousSlot = prefs.getInt("launch_ads_cycle_count", 0)
            val slot = (previousSlot % cycle) + 1
            prefs.edit().putInt("launch_ads_cycle_count", slot).apply()
            if (slot < cycle) {
                val today = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())
                val savedDay = prefs.getString("custom_popup_last_day", "")
                val shownToday = if (savedDay == today) {
                    prefs.getInt("custom_popup_shown_count", 1)
                } else {
                    0
                }
                val maxPerDay = config.myMaxPerDay.coerceIn(1, 50)
                if (shownToday < maxPerDay) {
                    onShowCustomPopup {
                        prefs.edit()
                            .putString("custom_popup_last_day", today)
                            .putInt("custom_popup_shown_count", shownToday + 1)
                            .apply()
                    }
                }
                return@refresh
            }
            // This slot belongs to AdMob only. If disabled, outside the night window, consent
            // is unavailable, or loading/showing fails, do not show a Custom Popup fallback.
            val unit = unitOrTest(activity, config.appOpenUnitId, TEST_APP_OPEN)
            if (!config.appOpenEnabled || !isInsideNightWindow(config) || unit == null || gone(activity)) return@refresh
            prepare(activity) { canRequest ->
                if (!canRequest || gone(activity)) return@prepare
                try {
                    AppOpenAd.load(activity, unit, AdRequest.Builder().build(), object : AppOpenAd.AppOpenAdLoadCallback() {
                        override fun onAdLoaded(ad: AppOpenAd) {
                            ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                                override fun onAdDismissedFullScreenContent() = Unit
                                override fun onAdFailedToShowFullScreenContent(error: AdError) = Unit
                            }
                            if (!gone(activity)) ad.show(activity)
                        }
                        override fun onAdFailedToLoad(error: LoadAdError) = Unit
                    })
                } catch (_: Exception) {
                    // Reserved AdMob slot remains empty; never show the Custom Popup here.
                }
            }
        }
    }

    fun attachBanner(context: Context, container: FrameLayout, placement: String) {
        container.removeAllViews()
        container.visibility = View.GONE
        if (context !is Activity) return
        refresh(context) { config ->
            val enabledForPlacement = when (placement) {
                "main", "home_mid" -> config.mainBannerEnabled
                "book_bus" -> config.bookBusBannerEnabled
                else -> false
            }
            val unit = unitOrTest(context, config.bannerUnitId, TEST_BANNER)
            if (!config.bannerEnabled || !enabledForPlacement || unit == null || gone(context)) return@refresh
            prepare(context) { canRequest ->
                if (!canRequest || gone(context)) return@prepare
                try {
                    val density = context.resources.displayMetrics.density
                    val widthDp = (context.resources.displayMetrics.widthPixels / density).toInt()
                    val banner = AdView(context).apply {
                        if (placement == "home_mid") {
                            // In-content slot: inline adaptive banner, at most 200dp tall, with the page's 16dp side margins.
                            setAdSize(AdSize.getInlineAdaptiveBannerAdSize((widthDp - 32).coerceAtLeast(320), 200))
                        } else {
                            setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(context, widthDp))
                        }
                        adUnitId = unit
                        adListener = object : AdListener() {
                            override fun onAdLoaded() { container.visibility = View.VISIBLE }
                            override fun onAdFailedToLoad(error: LoadAdError) { container.visibility = View.GONE }
                        }
                    }
                    container.addView(
                        banner,
                        FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
                    )
                    banner.loadAd(AdRequest.Builder().build())
                } catch (_: Exception) {
                    container.removeAllViews()
                    container.visibility = View.GONE
                }
            }
        }
    }

    private const val MAX_RESULTS_NATIVE_ADS = 5

    /**
     * Computes deterministic native-ad insertion indices (in bus-item coordinates).
     * When glowing cards exist:
     * - Places the first ad strictly after [glowEndIndex] (never above or between glowing cards).
     * - Spaces additional downward ads every [busEvery] buses.
     * - If fewer than [MAX_RESULTS_NATIVE_ADS] fit below (e.g. evening near end of list), places
     *   remaining slots upward among earlier buses (at least [busEvery] above [glowStartIndex]).
     * When no cards glow, falls back to spacing every [busEvery] buses from [startIndex].
     */
    private fun computeNativeAdSlots(
        resultCount: Int,
        busEvery: Int,
        startIndex: Int,
        glowStartIndex: Int?,
        glowEndIndex: Int?
    ): List<Int> {
        if (resultCount <= 0) return emptyList()
        val step = busEvery.coerceAtLeast(1)
        if (glowStartIndex != null && glowEndIndex != null &&
            glowStartIndex in 0 until resultCount && glowEndIndex in glowStartIndex until resultCount
        ) {
            val slots = mutableListOf<Int>()
            var pos = glowEndIndex + 1
            while (pos <= resultCount && slots.size < MAX_RESULTS_NATIVE_ADS) {
                slots.add(pos)
                pos += step
            }
            // If near the end of the day's list, fill remaining slots upward in earlier buses.
            var upPos = glowStartIndex - step
            while (upPos > 0 && slots.size < MAX_RESULTS_NATIVE_ADS) {
                slots.add(upPos)
                upPos -= step
            }
            return slots.sorted()
        }
        val effectiveStart = startIndex.coerceIn(0, resultCount)
        val remaining = resultCount - effectiveStart
        if (remaining < step) return emptyList()
        val count = (remaining / step).coerceIn(1, MAX_RESULTS_NATIVE_ADS)
        return List(count) { index -> effectiveStart + (index + 1) * step }
    }

    /**
     * Loads up to 5 native ads. When glowing cards are supplied, the first ad always appears
     * immediately after the last glowing card (never interrupting glowing cards).
     */
    fun loadNativeAds(
        context: Context,
        resultCount: Int,
        startIndex: Int = 0,
        glowStartIndex: Int? = null,
        glowEndIndex: Int? = null,
        callback: (List<Pair<Int, NativeAd>>, AdConfig) -> Unit
    ) {
        if (context !is Activity) { callback(emptyList(), AdConfig()); return }
        refresh(context) { config ->
            val unit = unitOrTest(context, config.nativeUnitId, TEST_NATIVE)
            val slots = computeNativeAdSlots(resultCount, config.busEvery, startIndex, glowStartIndex, glowEndIndex)
            if (!config.nativeEnabled || !config.resultsNativeEnabled || unit == null ||
                slots.isEmpty() || gone(context)) {
                callback(emptyList(), config)
                return@refresh
            }
            prepare(context) { canRequest ->
                if (!canRequest || gone(context)) {
                    callback(emptyList(), config)
                    return@prepare
                }
                val loaded = mutableListOf<Pair<Int, NativeAd>>()
                var completed = 0
                fun finishOne() {
                    completed++
                    if (completed == slots.size) callback(loaded.sortedBy { it.first }.toList(), config)
                }
                for (slot in slots) {
                    try {
                        AdLoader.Builder(context, unit)
                            .forNativeAd { ad ->
                                if (gone(context)) ad.destroy() else loaded.add(slot to ad)
                                finishOne()
                            }
                            .withAdListener(object : AdListener() {
                                override fun onAdFailedToLoad(error: LoadAdError) = finishOne()
                            })
                            .build()
                            .loadAd(AdRequest.Builder().build())
                    } catch (_: Exception) {
                        finishOne()
                    }
                }
            }
        }
    }

    /** Shows an interstitial only at the configured frequency; navigation always continues on failure. */
    fun maybeShowFullscreen(activity: Activity, onContinue: () -> Unit) {
        var continued = false
        var adShown = false
        fun continueOnce() {
            if (!continued) {
                continued = true
                if (!gone(activity)) onContinue()
            }
        }
        // Never keep the tap waiting: if settings, consent or ad load is slow, open the route without an ad.
        main.postDelayed({ if (!adShown) continueOnce() }, FULLSCREEN_MAX_WAIT_MS)
        refresh(activity) { config ->
            if (continued) return@refresh
            val unit = unitOrTest(activity, config.interstitialUnitId, TEST_INTERSTITIAL)
            if (!config.fullscreenEnabled || !isInsideNightWindow(config) || unit == null || gone(activity)) {
                continueOnce()
                return@refresh
            }
            val prefs = activity.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            val count = prefs.getInt("admob_route_open_count", 0) + 1
            prefs.edit().putInt("admob_route_open_count", count).apply()
            if (count % config.fullscreenEvery != 0) {
                continueOnce()
                return@refresh
            }
            prepare(activity) { canRequest ->
                if (!canRequest || continued || gone(activity)) {
                    continueOnce()
                    return@prepare
                }
                try {
                    InterstitialAd.load(activity, unit, AdRequest.Builder().build(), object : InterstitialAdLoadCallback() {
                        override fun onAdLoaded(ad: InterstitialAd) {
                            // Too late (route already opened) or screen gone: do not show the ad any more.
                            if (continued || gone(activity)) {
                                continueOnce()
                                return
                            }
                            ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                                override fun onAdDismissedFullScreenContent() = continueOnce()
                                override fun onAdFailedToShowFullScreenContent(error: AdError) = continueOnce()
                            }
                            adShown = true
                            ad.show(activity)
                        }

                        override fun onAdFailedToLoad(error: LoadAdError) = continueOnce()
                    })
                } catch (_: Exception) {
                    continueOnce()
                }
            }
        }
    }

    fun buildNativeAdView(context: Context, ad: NativeAd): View {
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val adView = NativeAdView(context).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setBackgroundColor(0xFFF2F5F9.toInt())
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(TextView(context).apply {
            text = context.getString(R.string.ad_label)
            textSize = 12f
            setTextColor(0xFF526174.toInt())
            setTypeface(typeface, Typeface.BOLD)
        })
        // Google MediaView renders either the native image asset or the advertiser's video.
        // Ads without media keep the compact text-only layout (no empty media placeholder).
        ad.mediaContent?.let {
            val mediaView = MediaView(context).apply {
                setImageScaleType(ImageView.ScaleType.CENTER_CROP)
            }
            adView.mediaView = mediaView
            column.addView(
                mediaView,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(180)).apply {
                    topMargin = dp(8)
                    bottomMargin = dp(4)
                }
            )
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val iconView = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        ad.icon?.drawable?.let { drawable ->
            iconView.setImageDrawable(drawable)
            row.addView(iconView, LinearLayout.LayoutParams(dp(64), dp(64)).apply { marginEnd = dp(12) })
            adView.iconView = iconView
        }
        val details = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val headline = TextView(context).apply {
            text = ad.headline
            textSize = 16f
            setTextColor(0xFF182230.toInt())
            setTypeface(typeface, Typeface.BOLD)
        }
        details.addView(headline)
        adView.headlineView = headline
        ad.body?.takeIf { it.isNotBlank() }?.let { bodyText ->
            val body = TextView(context).apply {
                text = bodyText
                textSize = 13f
                maxLines = 3
                setTextColor(0xFF526174.toInt())
            }
            details.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
            adView.bodyView = body
        }
        row.addView(details, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        column.addView(row)
        ad.callToAction?.takeIf { it.isNotBlank() }?.let { cta ->
            val button = Button(context).apply {
                text = cta
                isAllCaps = false
            }
            column.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.END })
            adView.callToActionView = button
        }
        adView.addView(column)
        adView.setNativeAd(ad)
        return adView
    }
}
