package com.local.gamespace.overlay

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Handler
import android.os.Looper

class GameWatcher(
    private val context: Context,
    private val onGameStateChanged: (Boolean) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var lastGameActive = false

    private val checkRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            val fgPkg = getForegroundPackage()
            val prefs = context.getSharedPreferences("gamespace_prefs", Context.MODE_PRIVATE)
            val savedGames = prefs.getStringSet("selected_games", emptySet()) ?: emptySet()

            if (fgPkg != null && savedGames.contains(fgPkg) && !lastGameActive) {
                lastGameActive = true
                onGameStateChanged(true)
            }
            handler.postDelayed(this, 2000L)
        }
    }

    fun start() {
        running = true
        handler.post(checkRunnable)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(checkRunnable)
    }

    private fun getForegroundPackage(): String? {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val end = System.currentTimeMillis()
        val begin = end - 3_600_000L
        val events = usm.queryEvents(begin, end)
        val event = UsageEvents.Event()
        var latestPkg: String? = null
        var latestTime = 0L

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED && event.timeStamp >= latestTime) {
                latestTime = event.timeStamp
                latestPkg = event.packageName
            }
        }
        return latestPkg
    }
}
