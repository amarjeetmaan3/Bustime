package com.bustime.app.ui.home

import android.os.Bundle
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.view.View
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import android.widget.TextView
import com.bustime.app.data.RemoteContentSettings
import com.bustime.app.ads.AdMobAdsManager
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.Toolbar
import androidx.core.os.LocaleListCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.bustime.app.R
import com.bustime.app.data.repository.AppRepository
import com.bustime.app.utils.LanguageHelper
import com.bustime.app.utils.AnalyticsHelper
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import androidx.core.content.ContextCompat
import androidx.work.WorkManager
import com.google.android.material.snackbar.Snackbar
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
import androidx.activity.result.contract.ActivityResultContracts
import com.bustime.app.data.sync.DataSyncWorker
import com.bustime.app.utils.Constants

class HomeActivity : AppCompatActivity() {

    // Google Play In-App Update (flexible). Works only for Play-installed builds; silently does nothing otherwise.
    private var appUpdateManager: AppUpdateManager? = null
    private var updateListenerRegistered = false
    private var lastUpdateCheckAt = 0L
    private val updateLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { }
    private val installListener = InstallStateUpdatedListener { state ->
        if (state.installStatus() == InstallStatus.DOWNLOADED) showUpdateReadySnackbar()
    }

    private fun checkPlayUpdate() {
        try {
            val now = System.currentTimeMillis()
            val mgr = appUpdateManager ?: AppUpdateManagerFactory.create(this).also { appUpdateManager = it }
            mgr.appUpdateInfo.addOnSuccessListener { info ->
                if (isFinishing || isDestroyed) return@addOnSuccessListener
                if (info.installStatus() == InstallStatus.DOWNLOADED) {
                    showUpdateReadySnackbar(); return@addOnSuccessListener
                }
                if (now - lastUpdateCheckAt < 6 * 60 * 60 * 1000L) return@addOnSuccessListener
                if (info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE &&
                    info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE)) {
                    lastUpdateCheckAt = now
                    if (!updateListenerRegistered) { mgr.registerListener(installListener); updateListenerRegistered = true }
                    mgr.startUpdateFlowForResult(info, updateLauncher, AppUpdateOptions.newBuilder(AppUpdateType.FLEXIBLE).build())
                }
            }
        } catch (_: Exception) { }
    }

    private fun showUpdateReadySnackbar() {
        try {
            Snackbar.make(findViewById(android.R.id.content), getString(R.string.update_downloaded), Snackbar.LENGTH_INDEFINITE)
                .setAction(getString(R.string.update_restart)) { appUpdateManager?.completeUpdate() }
                .show()
        } catch (_: Exception) { }
    }

    override fun onDestroy() {
        if (updateListenerRegistered) { appUpdateManager?.unregisterListener(installListener); updateListenerRegistered = false }
        super.onDestroy()
    }

    private var syncReceiverRegistered = false
    private var foregroundSyncJob: Job? = null
    private var lastTickerSignature: String? = null
    private val syncReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            getSharedPreferences(Constants.PREFS_NAME, MODE_PRIVATE).edit()
                .putBoolean(DataSyncWorker.KEY_PENDING_UI_REFRESH, false).apply()
            if (supportFragmentManager.findFragmentById(R.id.fragmentContainer) != null) {
                refreshCurrentTab()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_home)
        AdMobAdsManager.attachBanner(this, findViewById(R.id.startioMainBanner), "main")
        cancelOldBackgroundDataSync()
        AnalyticsHelper.logFirstInstall(this)
        AnalyticsHelper.logAppOpened(this)
        // Custom sponsorship campaign is shown after the App Open ad is dismissed or skipped.

        // ऐप खुलने / वापस foreground में आने पर quietly check for new data.
        // कोई polling loop नहीं; पुराना local data offline में उपलब्ध रहता है.

        // ऊपर "भाषा" का बटन
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        toolbar.inflateMenu(R.menu.home_menu)
        updateLanguageIndicator(toolbar)
        applyWarningTicker(RemoteContentSettings.get(this))
        if (!RemoteContentSettings.hasCached(this)) {
            loadWarningTicker()
        }
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_language -> { showLanguageDialog(); true }
                R.id.action_settings -> { startActivity(Intent(this, com.bustime.app.ui.mdm.SettingsActivity::class.java)); true }
                R.id.action_refresh -> { refreshData(toolbar); true }
                R.id.action_feedback -> {
                    startActivity(android.content.Intent(this, com.bustime.app.ui.community.CommunityRequestActivity::class.java).putExtra("mode", "feedback")); true
                }
                R.id.action_my_data_privacy -> {
                    startActivity(Intent(this, com.bustime.app.ui.community.CommunityRequestActivity::class.java).putExtra("mode", "delete_data")); true
                }
                R.id.action_privacy_policy -> {
                    startActivity(android.content.Intent(this, com.bustime.app.ui.privacy.PrivacyPolicyActivity::class.java)); true
                }
                else -> false
            }
        }

        if (savedInstanceState == null) {
            AdMobAdsManager.runLaunchAdCycle(this) { onShown ->
                com.bustime.app.ads.CustomPopupManager.showLocalSponsorshipAd(this, onShown)
            }
            replaceFragment(BusFragment())
        }
    }

    override fun onStart() {
        super.onStart()
        if (!syncReceiverRegistered) {
            ContextCompat.registerReceiver(
                this,
                syncReceiver,
                IntentFilter(DataSyncWorker.ACTION_DATA_SYNCED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            syncReceiverRegistered = true
        }
    }

    override fun onPause() {
        foregroundSyncJob?.cancel()
        foregroundSyncJob = null
        super.onPause()
    }

    override fun onStop() {
        if (syncReceiverRegistered) {
            unregisterReceiver(syncReceiver)
            syncReceiverRegistered = false
        }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        checkPlayUpdate()
        // One automatic sync when the app opens (or comes back after a while). No polling loop and no
        // background work; later updates come from the Refresh button. Apply deltas silently and redraw
        // only when records changed. lastAutoSyncAt is set only after the sync finishes, so a sync cut
        // short by leaving the screen is retried on the next open.
        if (System.currentTimeMillis() - lastAutoSyncAt >= AUTO_SYNC_MIN_GAP_MS) {
            foregroundSyncJob?.cancel()
            foregroundSyncJob = lifecycleScope.launch {
                val repository = AppRepository.getInstance(this@HomeActivity)
                val prefs = getSharedPreferences(Constants.PREFS_NAME, MODE_PRIVATE)
                val changed = repository.syncData()
                lastAutoSyncAt = System.currentTimeMillis()
                // syncData() already refreshes RemoteContentSettings; update ticker only if backend text changed.
                if (!isFinishing && !isDestroyed) {
                    applyWarningTicker(RemoteContentSettings.get(this@HomeActivity))
                }
                val pendingUiRefresh = prefs.getBoolean(DataSyncWorker.KEY_PENDING_UI_REFRESH, false)
                if ((changed || pendingUiRefresh) && !isFinishing &&
                    supportFragmentManager.findFragmentById(R.id.fragmentContainer) != null) {
                    prefs.edit().putBoolean(DataSyncWorker.KEY_PENDING_UI_REFRESH, false).apply()
                    refreshCurrentTab()
                }
            }
        }
        // Marquee can miss its first start while the window is still gaining focus.
        // Re-arm it after layout whenever the app returns to the foreground.
        findViewById<TextView>(R.id.warningTicker).post {
            val ticker = findViewById<TextView>(R.id.warningTicker)
            if (ticker.visibility == View.VISIBLE && ticker.text.isNotBlank()) {
                ticker.isSelected = false
                ticker.isSelected = true
            }
        }
    }



    // Older versions scheduled a 15-minute background sync. Cancel it on devices that still have it.
    private fun cancelOldBackgroundDataSync() {
        WorkManager.getInstance(applicationContext).cancelUniqueWork("bustime_periodic_data_sync")
    }

    private fun refreshData(toolbar: Toolbar) {
        val refreshItem = toolbar.menu.findItem(R.id.action_refresh) ?: return
        if (!refreshItem.isEnabled) return
        refreshItem.isEnabled = false
        val density = resources.displayMetrics.density
        val progress = ProgressBar(this).apply {
            isIndeterminate = true
            contentDescription = getString(R.string.refresh_started)
        }
        val holder = FrameLayout(this).apply {
            val size = (48 * density).toInt()
            layoutParams = android.view.ViewGroup.LayoutParams(size, size)
            addView(progress, FrameLayout.LayoutParams(
                (24 * density).toInt(), (24 * density).toInt(), Gravity.CENTER
            ))
        }
        refreshItem.actionView = holder
        Toast.makeText(this, R.string.refresh_started, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            try {
                val repository = AppRepository.getInstance(this@HomeActivity)
                val changed = repository.syncData()
                refreshCurrentTab()
                applyWarningTicker(RemoteContentSettings.get(this@HomeActivity))
                val message = when {
                    repository.wasLastSyncPaused() -> R.string.refresh_paused
                    repository.didLastSyncFail() -> R.string.refresh_failed
                    changed -> R.string.refresh_complete
                    else -> R.string.refresh_latest
                }
                Toast.makeText(this@HomeActivity, message, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@HomeActivity, getString(R.string.refresh_failed), Toast.LENGTH_LONG).show()
            } finally {
                refreshItem.actionView = null
                refreshItem.setIcon(R.drawable.ic_refresh)
                refreshItem.isEnabled = true
            }
        }
    }

    private fun refreshCurrentTab() {
        replaceFragment(BusFragment())
    }

    private fun updateLanguageIndicator(toolbar: Toolbar) {
        val item = toolbar.menu.findItem(R.id.action_language) ?: return
        val density = resources.displayMetrics.density
        val holder = FrameLayout(this).apply {
            setPadding((4 * density).toInt(), (8 * density).toInt(), (4 * density).toInt(), (8 * density).toInt())
        }
        val languageMark = TextView(this).apply {
            text = "A ਅ अ"
            setTextColor(android.graphics.Color.WHITE)
            textSize = 13f
            typeface = androidx.core.content.res.ResourcesCompat.getFont(this@HomeActivity, R.font.plus_jakarta_sans)
                ?.let { android.graphics.Typeface.create(it, android.graphics.Typeface.BOLD) }
                ?: android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = ContextCompat.getDrawable(this@HomeActivity, R.drawable.bg_pill_lang)
            setPadding((12 * density).toInt(), (6 * density).toInt(), (12 * density).toInt(), (6 * density).toInt())
            contentDescription = getString(R.string.language)
            isClickable = true
            isFocusable = true
            setOnClickListener { showLanguageDialog() }
        }
        holder.addView(
            languageMark,
            FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                (34 * density).toInt(),
                Gravity.CENTER
            )
        )
        item.actionView = holder
        item.title = getString(R.string.language)
    }

    private fun applyWarningTicker(settings: RemoteContentSettings) {
        val ticker = findViewById<TextView>(R.id.warningTicker) ?: return
        val langs = RemoteContentSettings.pairedLanguages(LanguageHelper.current())
        val pieces = if (settings.tickerEnabled) {
            langs.mapNotNull { lang -> settings.ticker[lang]?.trim()?.takeIf { it.isNotEmpty() } }
        } else {
            emptyList()
        }
        val signature = "${settings.tickerEnabled}|${pieces.joinToString("||")}"
        if (signature == lastTickerSignature) return
        lastTickerSignature = signature
        if (pieces.isEmpty()) {
            ticker.text = ""
            ticker.visibility = View.GONE
            return
        }
        ticker.text = ("     " + pieces.joinToString("     •     ") + "     •     ").repeat(4)
        ticker.visibility = View.VISIBLE
        ticker.isSelected = false
        ticker.post {
            ticker.isSelected = true
            ticker.requestLayout()
        }
    }

    private fun loadWarningTicker() {
        lifecycleScope.launch {
            val settings = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                RemoteContentSettings.refresh(this@HomeActivity)
            }
            if (!isFinishing && !isDestroyed) {
                applyWarningTicker(settings)
            }
        }
    }

    internal fun showLanguageDialog() {
        val tags = arrayOf("en", "hi", "pa")
        val names = arrayOf("English", "हिन्दी", "ਪੰਜਾਬੀ")
        val selected = tags.indexOf(LanguageHelper.current()).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.language_title)
            .setSingleChoiceItems(names, selected) { dialog, which ->
                // भाषा बदलते ही स्क्रीन अपने-आप नई भाषा में खुल जाती है
                val selectedTag = tags[which]
                dialog.dismiss()
                if (selectedTag != LanguageHelper.current()) {
                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(selectedTag))
                    // Suppress the visible close/open transition during locale recreation.
                    overridePendingTransition(0, 0)
                }
            }
            .show()
    }

    private fun replaceFragment(fragment: Fragment) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragmentContainer, fragment)
            .commit()
    }

    companion object {
        // Automatic sync at most once per 5 minutes, so coming back from a route screen does not re-check.
        private const val AUTO_SYNC_MIN_GAP_MS = 5 * 60 * 1000L
        @Volatile private var lastAutoSyncAt = 0L
    }
}
