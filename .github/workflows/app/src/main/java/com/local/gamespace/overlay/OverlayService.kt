package com.local.gamespace.overlay

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.TextView
import com.local.gamespace.core.HardwareCtl

class OverlayService : Service() {

    private lateinit var wm: WindowManager
    private var webView: WebView? = null
    private var edgeTab: TextView? = null
    private var watcher: GameWatcher? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isOverlayExpanded = false

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        startForegroundNotification()
        setupEdgeButton()
        setupWebOverlay()
        watcher = GameWatcher(this) { isGameActive ->
            mainHandler.post {
                edgeTab?.visibility = if (isGameActive) View.VISIBLE else View.GONE
                if (!isGameActive && isOverlayExpanded) {
                    collapseOverlay()
                }
            }
        }
        watcher?.start()
    }

    private fun startForegroundNotification() {
        val chId = "gamespace_overlay_ch"
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(chId, "Game Space Service", NotificationManager.IMPORTANCE_LOW)
        )
        val notif = Notification.Builder(this, chId)
            .setContentTitle("Game Space نشط")
            .setContentText("مراقبة الألعاب والأداء بالخلفية")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
        startForeground(101, notif)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupEdgeButton() {
        val tab = TextView(this).apply {
            text = "⚡"
            textSize = 16f
            setTextColor(Color.parseColor("#FFD23A"))
            setBackgroundColor(Color.parseColor("#CC0A0507"))
            setPadding(22, 28, 22, 28)
            visibility = View.GONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 220
        }

        var initialY = 0
        var initialTouchY = 0f
        var moved = false

        tab.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialY = params.y
                    initialTouchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (kotlin.math.abs(dy) > 10) {
                        moved = true
                        params.y = initialY + dy
                        wm.updateViewLayout(tab, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) toggleOverlay()
                    true
                }
                else -> false
            }
        }

        edgeTab = tab
        wm.addView(tab, params)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebOverlay() {
        val wv = WebView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            addJavascriptInterface(JsBridge(), "AndroidBridge")
            loadUrl("file:///android_asset/overlay.html")
            visibility = View.GONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        )

        webView = wv
        wm.addView(wv, params)
    }

    private fun toggleOverlay() {
        if (isOverlayExpanded) collapseOverlay() else expandOverlay()
    }

    private fun expandOverlay() {
        isOverlayExpanded = true
        webView?.visibility = View.VISIBLE
        webView?.evaluateJavascript("if(window.onOverlayShown) onOverlayShown();", null)
    }

    private fun collapseOverlay() {
        isOverlayExpanded = false
        webView?.visibility = View.GONE
    }

    private fun setHudOnlyMode(hudOnly: Boolean) {
        val wv = webView ?: return
        val lp = wv.layoutParams as WindowManager.LayoutParams
        if (hudOnly) {
            lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        } else {
            lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
        wm.updateViewLayout(wv, lp)
    }

    inner class JsBridge {
        @JavascriptInterface
        fun getTelemetry(): String = HardwareCtl.getTelemetryJson()

        @JavascriptInterface
        fun setCpuMode(mode: String) {
            HardwareCtl.setCpuMode(mode)
        }

        @JavascriptInterface
        fun setPerCluster(
            p2Min: Double, p2Max: Double,
            p5Min: Double, p5Max: Double,
            p7Min: Double, p7Max: Double,
            gov: String
        ) {
            HardwareCtl.setPerClusterFreqs(p2Min, p2Max, p5Min, p5Max, p7Min, p7Max, gov)
        }

        @JavascriptInterface
        fun setGpuMode(mode: String) {
            HardwareCtl.setGpuMode(mode)
        }

        @JavascriptInterface
        fun setGpuCustom(minMhz: Int, maxMhz: Int) {
            HardwareCtl.setGpuMode("custom", minMhz, maxMhz)
        }

        @JavascriptInterface
        fun setMaxMode(enable: Boolean) {
            HardwareCtl.setMaxMode(enable)
        }

        @JavascriptInterface
        fun cleanRam(): Double = HardwareCtl.cleanRam()

        @JavascriptInterface
        fun setDnd(enable: Boolean) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.isNotificationPolicyAccessGranted) {
                nm.setInterruptionFilter(
                    if (enable) NotificationManager.INTERRUPTION_FILTER_PRIORITY
                    else NotificationManager.INTERRUPTION_FILTER_ALL
                )
            }
        }

        @JavascriptInterface
        fun setPanelsHidden(hidden: Boolean) {
            mainHandler.post { setHudOnlyMode(hidden) }
        }

        @JavascriptInterface
        fun closeOverlay() {
            mainHandler.post {
                setHudOnlyMode(false)
                collapseOverlay()
            }
        }

        @JavascriptInterface
        fun resetAndClose() {
            HardwareCtl.setMaxMode(false)
            mainHandler.post {
                setHudOnlyMode(false)
                collapseOverlay()
            }
        }
    }

    override fun onDestroy() {
        watcher?.stop()
        HardwareCtl.setMaxMode(false)
        webView?.let { wm.removeView(it) }
        edgeTab?.let { wm.removeView(it) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
