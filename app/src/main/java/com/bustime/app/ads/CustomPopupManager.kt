package com.bustime.app.ads

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.util.TypedValue
import com.bustime.app.R
import com.bustime.app.ui.details.RouteDetailActivity
import com.bustime.app.ui.bookbus.BookBusActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.bustime.app.utils.Constants
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Fetches the remotely configured, non-fullscreen owner campaign poster. */
object CustomPopupManager {
    private const val TAG = "CustomPopupManager"
    private val main = Handler(Looper.getMainLooper())

    fun showLocalSponsorshipAd(activity: Activity, onShown: (() -> Unit)? = null) {
        if (activity.isFinishing || activity.isDestroyed) return
        Thread {
            val config = try {
                val endpoint = Constants.SUPABASE_URL.trimEnd('/') + "/rest/v1/ad_settings?select=config&id=eq.1"
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 7000
                    readTimeout = 7000
                    setRequestProperty("apikey", Constants.SUPABASE_ANON_KEY)
                    if (Constants.SUPABASE_ANON_KEY.startsWith("eyJ")) {
                        setRequestProperty("Authorization", "Bearer " + Constants.SUPABASE_ANON_KEY)
                    }
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    if (conn.responseCode !in 200..299) {
                        Log.w(TAG, "ad_settings HTTP ${conn.responseCode}")
                        null
                    } else {
                        val raw = conn.inputStream.bufferedReader().use { it.readText() }
                        val rows = org.json.JSONArray(raw)
                        val root = if (rows.length() == 0) null else rows.getJSONObject(0).optJSONObject("config")
                        // Admin master switch: when OFF the owner popup is not shown either.
                        if (root == null || !root.optBoolean("all_ads_enabled", true)) null else root.optJSONObject("my")
                    }
                } finally { conn.disconnect() }
            } catch (e: Exception) {
                Log.w(TAG, "ad_settings fetch failed: ${e.message}")
                null
            }
            if (config == null || !config.optBoolean("enabled", false)) return@Thread
            // Legacy custom app_update campaigns are retired in favor of Play In-App Updates.
            // Skip silently so an old DB row never double-prompts or displays the ad poster.
            if (config.optString("category") == "app_update") return@Thread
            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val start = config.optString("start_date")
            val end = config.optString("end_date")
            if (start.isNotBlank() && today < start || end.isNotBlank() && today > end) return@Thread
            val posterUrl = config.optString("poster_url").trim()
            if (!posterUrl.startsWith("https://") && !posterUrl.startsWith("http://")) return@Thread
            val bitmap = try {
                val imgConn = (URL(posterUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 7000
                    readTimeout = 10000
                    instanceFollowRedirects = true
                }
                try {
                    if (imgConn.responseCode in 200..299) {
                        imgConn.inputStream.use { BitmapFactory.decodeStream(it) }
                    } else {
                        Log.w(TAG, "Poster download HTTP ${imgConn.responseCode}")
                        null
                    }
                } finally { imgConn.disconnect() }
            } catch (e: Exception) {
                Log.w(TAG, "Poster download failed: ${e.message}")
                null
            }
            if (bitmap == null) return@Thread
            main.post {
                if (activity.isFinishing || activity.isDestroyed) return@post
                showDialog(activity, config, bitmap, onShown)
            }
        }.start()
    }

    private fun fetchRows(endpoint: String): JSONObject? {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            connectTimeout = 7000
            readTimeout = 7000
            setRequestProperty("apikey", Constants.SUPABASE_ANON_KEY)
            if (Constants.SUPABASE_ANON_KEY.startsWith("eyJ")) {
                setRequestProperty("Authorization", "Bearer " + Constants.SUPABASE_ANON_KEY)
            }
            setRequestProperty("Accept", "application/json")
        }
        return try {
            if (conn.responseCode !in 200..299) return null
            val raw = conn.inputStream.bufferedReader().use { it.readText() }
            val rows = org.json.JSONArray(raw)
            if (rows.length() == 0) null else rows.optJSONObject(0)
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchOperator(id: String): JSONObject? {
        val encodedId = java.net.URLEncoder.encode(id, "UTF-8")
        val base = Constants.SUPABASE_URL.trimEnd('/') + "/rest/v1/"
        return fetchRows(base + "bus_operators?select=*&id=eq.$encodedId&active=eq.true&limit=1")
            ?: fetchRows(base + "bus_operator_submissions?select=*&id=eq.$encodedId&status=eq.approved&limit=1")
    }

    private fun showDialog(activity: Activity, config: JSONObject, bitmap: android.graphics.Bitmap, onShown: (() -> Unit)?) {
        val dm = activity.resources.displayMetrics
        val dp = dm.density
        fun px(v: Int) = (v * dp).toInt()

        val maxW = (dm.widthPixels * 0.88f).toInt()
        val maxH = (dm.heightPixels * 0.68f).toInt()
        val cornerRadiusPx = px(16).toFloat()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(px(4), px(4), px(4), px(4))
        }

        val closeIcon = TextView(activity).apply {
            text = "×"
            textSize = 20f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(android.graphics.Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(0xC8000000.toInt())
                setStroke(px(1), 0xB3FFFFFF.toInt())
            }
        }
        val close = android.widget.FrameLayout(activity).apply {
            isClickable = true
            isFocusable = true
            contentDescription = activity.getString(R.string.ad_close)
            addView(
                closeIcon,
                android.widget.FrameLayout.LayoutParams(px(34), px(34), Gravity.CENTER)
            )
        }

        val rawDelay = config.optDouble("close_delay", 3.0)
        val delaySec = (if (rawDelay.isNaN()) 3.0 else rawDelay).coerceIn(0.0, 4.0)
        val delayMs = (delaySec * 1000.0).toLong()
        if (delayMs <= 0L) {
            close.isEnabled = true
            close.alpha = 1f
        } else {
            close.isEnabled = false
            close.alpha = 0.5f
        }

        val dialog = AlertDialog.Builder(activity).setView(root).create()
        // Fit the poster frame to the bitmap's exact aspect ratio so there are no empty gaps
        // and the close button / Sponsored badge always hug the actual photo corners.
        val imgW = bitmap.width.coerceAtLeast(1).toFloat()
        val imgH = bitmap.height.coerceAtLeast(1).toFloat()
        val scale = minOf(maxW / imgW, maxH / imgH)
        val posterW = (imgW * scale).toInt().coerceAtLeast(1)
        val posterH = (imgH * scale).toInt().coerceAtLeast(1)
        val cardW = posterW

        val posterFrame = android.widget.FrameLayout(activity).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(android.graphics.Color.TRANSPARENT)
                cornerRadius = cornerRadiusPx
            }
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, cornerRadiusPx)
                }
            }
            clipToOutline = true
            elevation = px(6).toFloat()
        }

        val poster = ImageView(activity).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = activity.getString(R.string.ad_sponsored)
        }
        posterFrame.addView(
            poster,
            android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val badgeLabel = TextView(activity).apply {
            text = activity.getString(R.string.ad_sponsored)
            textSize = 11f
            setTextColor(android.graphics.Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(px(9), px(4), px(9), px(4))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xB8000000.toInt())
                cornerRadius = px(10).toFloat()
            }
        }
        posterFrame.addView(
            badgeLabel,
            android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply {
                topMargin = px(8)
                marginStart = px(8)
            }
        )

        posterFrame.addView(
            close,
            android.widget.FrameLayout.LayoutParams(px(48), px(48), Gravity.TOP or Gravity.END).apply {
                topMargin = px(2)
                marginEnd = px(2)
            }
        )

        root.addView(posterFrame, LinearLayout.LayoutParams(posterW, posterH))

        val actions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        fun action(label: String, enabled: Boolean, callback: () -> Unit) {
            if (!enabled) return
            val button = Button(activity).apply {
                text = label
                isAllCaps = false
                setTextColor(android.graphics.Color.WHITE)
                textSize = 13.5f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(px(12), px(8), px(12), px(8))
                minHeight = px(44)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(androidx.core.content.ContextCompat.getColor(activity, R.color.colorPrimary))
                    cornerRadius = px(12).toFloat()
                }
                setOnClickListener { callback() }
            }
            actions.addView(button, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(px(3), px(8), px(3), 0)
            })
        }
        val targetKind = config.optString("target_kind", "route").ifBlank { "route" }
        val targetId = config.optString("target_id").ifBlank { config.optString("route_id") }
        val defaultLabel = when (targetKind) {
            "operator" -> activity.getString(R.string.book_bus)
            "route" -> activity.getString(R.string.ad_check_route)
            else -> activity.getString(R.string.ad_learn_more)
        }
        // Keep the primary action label tied to the selected listing type. Older saved
        // campaigns may still contain a stale "Check Route" label.
        action(defaultLabel, config.optBoolean("check_route_enabled", false)) {
            if (targetId.isBlank()) {
                Toast.makeText(activity, activity.getString(R.string.ad_no_listing), Toast.LENGTH_SHORT).show()
                return@action
            }
            when (targetKind) {
                "route" -> {
                    activity.startActivity(Intent(activity, RouteDetailActivity::class.java).putExtra("ROUTE_ID", targetId))
                    dialog.dismiss()
                }
                "operator" -> GlobalScope.launch {
                    val operator = withContext(Dispatchers.IO) { fetchOperator(targetId) }
                    main.post {
                        if (activity.isFinishing || activity.isDestroyed) return@post
                        if (operator == null) {
                            Toast.makeText(activity, activity.getString(R.string.ad_listing_load_failed), Toast.LENGTH_LONG).show()
                            return@post
                        }
                        activity.startActivity(Intent(activity, com.bustime.app.ui.bookbus.BusOperatorDetailActivity::class.java).apply {
                            putExtra("operator_id", operator.optString("id"))
                            putExtra("operator_name", operator.optString("operator_name"))
                            putExtra("service_name", operator.optString("service_name"))
                            putExtra("bus_types", operator.optJSONArray("bus_types")?.toString() ?: "[]")
                            putExtra("location", operator.optString("location"))
                            putExtra("details", operator.optString("details"))
                            putExtra("phone", operator.optString("phone"))
                            putExtra("whatsapp", operator.optString("whatsapp"))
                        })
                        dialog.dismiss()
                    }
                }
                else -> Toast.makeText(activity, activity.getString(R.string.ad_unsupported_target), Toast.LENGTH_SHORT).show()
            }
        }
        action(activity.getString(R.string.call), config.optBoolean("call_enabled", false)) {
            val phone = config.optString("phone")
            if (phone.isNotBlank()) activity.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(phone))))
        }
        action(config.optString("link_label").let { if (it.isBlank() || it == "Learn more") activity.getString(R.string.ad_learn_more) else it }, config.optBoolean("link_enabled", false)) {
            val url = config.optString("url")
            if (url.startsWith("https://") || url.startsWith("http://")) activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
        if (actions.childCount > 0) {
            val actionsW = maxOf(cardW, minOf(maxW, px(240)))
            root.addView(actions, LinearLayout.LayoutParams(actionsW, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        dialog.setCancelable(delayMs <= 0L)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
        onShown?.invoke()
        dialog.window?.setLayout(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        if (delayMs > 0L) {
            val enableClose = Runnable {
                if (dialog.isShowing) {
                    close.isEnabled = true
                    close.animate().alpha(1f).setDuration(180).start()
                }
            }
            main.postDelayed(enableClose, delayMs)
            dialog.setOnDismissListener { main.removeCallbacks(enableClose) }
        }
        close.setOnClickListener { dialog.dismiss() }
    }
}
