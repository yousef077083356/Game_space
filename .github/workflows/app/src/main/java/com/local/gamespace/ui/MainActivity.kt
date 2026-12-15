package com.local.gamespace.ui

import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.local.gamespace.core.RootShell
import com.local.gamespace.overlay.OverlayService

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#080507"))
            setPadding(40, 60, 40, 40)
        }

        val title = TextView(this).apply {
            text = "GAME SPACE"
            textSize = 24f
            setTextColor(Color.parseColor("#FF2D3D"))
            gravity = Gravity.CENTER
        }
        rootLayout.addView(title)

        statusText = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(0, 24, 0, 24)
        }
        rootLayout.addView(statusText)

        val btnPerms = Button(this).apply {
            text = "1. منح الصلاحيات المطلوبة (Overlay + Usage + DND)"
            setOnClickListener { requestNeededPermissions() }
        }
        rootLayout.addView(btnPerms)

        val btnStart = Button(this).apply {
            text = "2. تشغيل خدمة Game Space"
            setOnClickListener {
                startForegroundService(Intent(this@MainActivity, OverlayService::class.java))
                Toast.makeText(this@MainActivity, "الخدمة تعمل الآن — افتح أي لعبة محددة", Toast.LENGTH_LONG).show()
            }
        }
        rootLayout.addView(btnStart)

        val listTitle = TextView(this).apply {
            text = "اختر الألعاب التي يظهر فوقها الأوفرلي تلقائياً:"
            textSize = 15f
            setTextColor(Color.parseColor("#FFD23A"))
            setPadding(0, 32, 0, 16)
        }
        rootLayout.addView(listTitle)

        val scroll = ScrollView(this)
        val appsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(appsContainer)
        rootLayout.addView(scroll)

        setContentView(rootLayout)
        populateInstalledApps(appsContainer)
    }

    override fun onResume() {
        super.onResume()
        val hasRoot = RootShell.hasRoot()
        val canDraw = Settings.canDrawOverlays(this)
        val hasUsage = hasUsageStatsPermission()
        statusText.text = buildString {
            append("• صلاحية الروت (su): ${if (hasRoot) "✅ متوفرة" else "❌ غير مفعلة"}\n")
            append("• الظهور فوق التطبيقات: ${if (canDraw) "✅ مفعل" else "❌ مطلوب"}\n")
            append("• مراقبة فتح الألعاب: ${if (hasUsage) "✅ مفعل" else "❌ مطلوب"}")
        }
    }

    private fun hasUsageStatsPermission(): Boolean {
        val appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun requestNeededPermissions() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (!hasUsageStatsPermission()) {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            return
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            return
        }
        Toast.makeText(this, "جميع الصلاحيات مكتملة ✅", Toast.LENGTH_SHORT).show()
    }

    private fun populateInstalledApps(container: LinearLayout) {
        val prefs = getSharedPreferences("gamespace_prefs", Context.MODE_PRIVATE)
        val selected = prefs.getStringSet("selected_games", emptySet())?.toMutableSet() ?: mutableSetOf()

        val pm = packageManager
        val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 && it.packageName != packageName }
            .sortedBy { pm.getApplicationLabel(it).toString().lowercase() }

        for (app in apps) {
            val cb = CheckBox(this).apply {
                text = "${pm.getApplicationLabel(app)} (${app.packageName})"
                setTextColor(Color.WHITE)
                isChecked = selected.contains(app.packageName)
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selected.add(app.packageName) else selected.remove(app.packageName)
                    prefs.edit().putStringSet("selected_games", selected).apply()
                }
            }
            container.addView(cb)
        }
    }
}
