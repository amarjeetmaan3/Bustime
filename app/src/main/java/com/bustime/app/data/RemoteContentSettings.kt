package com.bustime.app.data

import android.content.Context
import com.bustime.app.utils.Constants
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class RemoteContentSettings(
    val termsEnabled: Boolean = true,
    val terms: Map<String, String> = emptyMap(),
    val popupEnabled: Boolean = true,
    val popup: Map<String, String> = emptyMap(),
    val popupSeconds: Int = 5,
    val tickerEnabled: Boolean = true,
    val ticker: Map<String, String> = emptyMap(),
    // Admin switch: when true, phones that already have route data stop downloading route/place updates.
    val routeSyncPaused: Boolean = false
) {
    fun textFor(map: Map<String, String>, language: String): String =
        map[language]?.takeIf { it.isNotBlank() }
            ?: map[if (language == "pa") "hi" else "en"]?.takeIf { it.isNotBlank() }
            ?: map.values.firstOrNull { it.isNotBlank() }.orEmpty()

    private fun toJsonObject(): JSONObject = JSONObject().apply {
        put("terms_enabled", termsEnabled)
        put("terms", JSONObject(terms))
        put("popup_enabled", popupEnabled)
        put("popup", JSONObject(popup))
        put("popup_seconds", popupSeconds)
        put("ticker_enabled", tickerEnabled)
        put("ticker", JSONObject(ticker))
        put("route_sync_paused", routeSyncPaused)
    }

    companion object {
        private const val KEY_CACHED_SETTINGS = "cached_remote_content_settings_v1"

        @Volatile private var appContext: Context? = null
        @Volatile private var cached: RemoteContentSettings? = null
        @Volatile private var loadedFromDisk = false

        fun init(context: Context) {
            appContext = context.applicationContext
            if (!loadedFromDisk) loadFromDisk(appContext)
        }

        fun hasCached(context: Context? = null): Boolean {
            val ctx = context?.applicationContext ?: appContext
            if (ctx != null) appContext = ctx
            if (cached != null) return true
            if (!loadedFromDisk) loadFromDisk(ctx)
            return cached != null
        }

        fun get(context: Context? = null): RemoteContentSettings {
            val ctx = context?.applicationContext ?: appContext
            if (ctx != null) appContext = ctx
            cached?.let { return it }
            if (!loadedFromDisk) loadFromDisk(ctx)
            return cached ?: RemoteContentSettings()
        }

        private fun loadFromDisk(context: Context?) {
            val ctx = context ?: return
            synchronized(this) {
                if (loadedFromDisk) return
                loadedFromDisk = true
                val raw = ctx.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_CACHED_SETTINGS, null)
                    ?.takeIf { it.isNotBlank() }
                    ?: return
                cached = try {
                    parse(JSONObject(raw))
                } catch (_: Exception) {
                    null
                }
            }
        }

        private fun saveToDisk(context: Context?, settings: RemoteContentSettings) {
            val ctx = context ?: return
            try {
                val serialized = settings.toJsonObject().toString()
                val prefs = ctx.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                if (prefs.getString(KEY_CACHED_SETTINGS, null) != serialized) {
                    prefs.edit().putString(KEY_CACHED_SETTINGS, serialized).apply()
                }
            } catch (_: Exception) {
                // Keep in-memory copy even if disk write fails.
            }
        }

        private fun parse(root: JSONObject): RemoteContentSettings {
            fun map(name: String): Map<String, String> {
                val obj = root.optJSONObject(name) ?: JSONObject()
                return listOf("en", "hi", "pa").associateWith { obj.optString(it, "") }
            }
            return RemoteContentSettings(
                termsEnabled = root.optBoolean("terms_enabled", true),
                terms = map("terms"),
                popupEnabled = root.optBoolean("popup_enabled", true),
                popup = map("popup"),
                popupSeconds = root.optInt("popup_seconds", 5).coerceIn(5, 60),
                tickerEnabled = root.optBoolean("ticker_enabled", true),
                ticker = map("ticker"),
                routeSyncPaused = root.optBoolean("route_sync_paused", false)
            )
        }

        fun refresh(context: Context? = null): RemoteContentSettings {
            val ctx = context?.applicationContext ?: appContext
            if (ctx != null) appContext = ctx
            var connection: HttpURLConnection? = null
            return try {
                if (!Constants.SUPABASE_URL.startsWith("https://") || Constants.SUPABASE_ANON_KEY.isBlank()) return get(ctx)
                connection = URL(Constants.SUPABASE_URL.trimEnd('/') + "/rest/v1/app_content_settings?id=eq.1&select=settings")
                    .openConnection() as HttpURLConnection
                connection.connectTimeout = 5000
                connection.readTimeout = 7000
                connection.setRequestProperty("apikey", Constants.SUPABASE_ANON_KEY)
                if (Constants.SUPABASE_ANON_KEY.startsWith("eyJ")) connection.setRequestProperty("Authorization", "Bearer ${Constants.SUPABASE_ANON_KEY}")
                if (connection.responseCode !in 200..299) return get(ctx)
                val array = org.json.JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
                if (array.length() == 0) return get(ctx)
                val root = array.optJSONObject(0)?.optJSONObject("settings") ?: return get(ctx)
                parse(root).also {
                    cached = it
                    loadedFromDisk = true
                    saveToDisk(ctx, it)
                }
            } catch (_: Exception) { get(ctx) } finally { connection?.disconnect() }
        }

        fun pairedLanguages(language: String): List<String> =
            when (language) {
                "pa" -> listOf("pa", "hi")
                "hi" -> listOf("hi", "en")
                else -> listOf("en", "hi")
            }
    }
}