package com.local.gamespace.core

import org.json.JSONObject
import java.io.File
import kotlin.math.abs

object HardwareCtl {

    private var prevIdle = 0L
    private var prevTotal = 0L
    private var maxOverheatStart = 0L
    var isMaxMode = false
        private set

    private val bigPolicies = listOf(
        Triple("policy2", 480000L, 3014400L),
        Triple("policy5", 480000L, 2803200L),
        Triple("policy7", 480000L, 3206400L)
    )

    private val cpuFreqPaths = listOf(
        "/sys/devices/system/cpu/cpufreq/policy7/scaling_cur_freq",
        "/sys/devices/system/cpu/cpufreq/policy5/scaling_cur_freq",
        "/sys/devices/system/cpu/cpufreq/policy2/scaling_cur_freq",
        "/sys/devices/system/cpu/cpufreq/policy0/scaling_cur_freq",
        "/sys/devices/system/cpu/cpufreq/policy7/cpuinfo_cur_freq",
        "/sys/devices/system/cpu/cpufreq/policy5/cpuinfo_cur_freq",
        "/sys/devices/system/cpu/cpufreq/policy2/cpuinfo_cur_freq",
        "/sys/devices/system/cpu/cpufreq/policy0/cpuinfo_cur_freq",
        "/sys/devices/system/cpu/cpu7/cpufreq/scaling_cur_freq",
        "/sys/devices/system/cpu/cpu5/cpufreq/scaling_cur_freq",
        "/sys/devices/system/cpu/cpu2/cpufreq/scaling_cur_freq",
        "/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq"
    )

    private const val GPU_BASE = "/sys/class/kgsl/kgsl-3d0"
    private var cpuZonePath: String? = null
    private var gpuZonePath: String? = null

    init {
        for (i in 0..75) {
            val typeFile = File("/sys/class/thermal/thermal_zone$i/type")
            if (typeFile.exists()) {
                val t = typeFile.readText().trim()
                if (cpuZonePath == null && (t == "cpu_therm" || t == "cpu-2-0-0")) {
                    cpuZonePath = "/sys/class/thermal/thermal_zone$i/temp"
                }
                if (gpuZonePath == null && (t == "gpu-0" || t == "gpu-1")) {
                    gpuZonePath = "/sys/class/thermal/thermal_zone$i/temp"
                }
            }
        }
    }

    private fun readNum(path: String): Double {
        return try {
            val f = File(path)
            val txt = if (f.canRead()) f.readText().trim() else RootShell.run("cat $path 2>/dev/null")
            txt.replace("%", "").trim().toDoubleOrNull() ?: 0.0
        } catch (e: Exception) {
            0.0
        }
    }

    private fun readMaxCpuFreqKhz(): Double {
        var maxKhz = 0.0
        for (path in cpuFreqPaths) {
            val direct = readNum(path)
            val value = if (direct > 0.0) {
                direct
            } else {
                RootShell.run("cat $path 2>/dev/null").trim().toDoubleOrNull() ?: 0.0
            }
            if (value > maxKhz) {
                maxKhz = value
            }
        }
        if (maxKhz <= 0.0) {
            val shellOut = RootShell.run(
                "cat /sys/devices/system/cpu/cpufreq/policy*/scaling_cur_freq /sys/devices/system/cpu/cpufreq/policy*/cpuinfo_cur_freq 2>/dev/null"
            )
            maxKhz = shellOut.lines()
                .mapNotNull { it.trim().toDoubleOrNull() }
                .filter { it > 0.0 }
                .maxOrNull() ?: 0.0
        }
        return maxKhz
    }

    private fun readCpuLoad(): Int {
        return try {
            val line = File("/proc/stat").bufferedReader().use { it.readLine() } ?: return 0
            val parts = line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
            if (parts.size < 4) return 0
            val idle = parts[3] + (parts.getOrElse(4) { 0L })
            val total = parts.sum()
            val diffIdle = idle - prevIdle
            val diffTotal = total - prevTotal
            prevIdle = idle
            prevTotal = total
            if (diffTotal <= 0) 0 else (((diffTotal - diffIdle) * 100.0) / diffTotal).toInt().coerceIn(0, 100)
        } catch (e: Exception) {
            0
        }
    }

    private fun readFps(): Int {
        val out = RootShell.run("dumpsys SurfaceFlinger --latency 2>/dev/null | tail -n 20")
        val lines = out.lines().mapNotNull {
            val p = it.trim().split(Regex("\\s+"))
            if (p.size >= 3) p[1].toLongOrNull() else null
        }.filter { it > 0 && it < Long.MAX_VALUE }
        if (lines.size < 2) return 120
        val diffNs = lines.last() - lines.first()
        if (diffNs <= 0) return 120
        return (((lines.size - 1) * 1_000_000_000.0) / diffNs).toInt().coerceIn(1, 144)
    }

    fun getTelemetryJson(): String {
        val maxCurKhz = readMaxCpuFreqKhz()
        val cpuGhz = maxCurKhz / 1_000_000.0
        val cpuLoad = readCpuLoad()

        val gpuMhz = readNum("$GPU_BASE/gpuclk") / 1_000_000.0
        val gpuLoad = readNum("$GPU_BASE/gpu_busy_percentage").toInt().coerceIn(0, 100)

        var ct = if (cpuZonePath != null) readNum(cpuZonePath!!) / 1000.0 else 40.0
        if (ct < 0 || ct > 130) ct = 40.0
        var gt = if (gpuZonePath != null) readNum(gpuZonePath!!) / 1000.0 else 38.0
        if (gt < 0 || gt > 130) gt = 38.0

        val bt = readNum("/sys/class/power_supply/battery/temp") / 10.0
        val voltUv = readNum("/sys/class/power_supply/battery/voltage_now")
        val currUa = abs(readNum("/sys/class/power_supply/battery/current_now"))
        val watt = (voltUv / 1_000_000.0) * (currUa / 1_000_000.0)

        var memTotalKb = 11502936.0
        var memAvailKb = 4659912.0
        try {
            File("/proc/meminfo").forEachLine { l ->
                when {
                    l.startsWith("MemTotal:") -> memTotalKb = l.filter { it.isDigit() }.toDoubleOrNull() ?: memTotalKb
                    l.startsWith("MemAvailable:") -> memAvailKb = l.filter { it.isDigit() }.toDoubleOrNull() ?: memAvailKb
                }
            }
        } catch (_: Exception) {}

        var autoDisabled = false
        if (isMaxMode) {
            if (ct >= 85.0) {
                if (maxOverheatStart == 0L) maxOverheatStart = System.currentTimeMillis()
                else if (System.currentTimeMillis() - maxOverheatStart >= 30_000L) {
                    setMaxMode(false)
                    autoDisabled = true
                }
            } else {
                maxOverheatStart = 0L
            }
        }

        return JSONObject().apply {
            put("cpuGhz", cpuGhz)
            put("cpuLoad", cpuLoad)
            put("gpuMhz", gpuMhz)
            put("gpuLoad", gpuLoad)
            put("ct", ct)
            put("gt", gt)
            put("bt", bt)
            put("w", watt)
            put("ramUsed", (memTotalKb - memAvailKb) / (1024.0 * 1024.0))
            put("ramTotal", memTotalKb / (1024.0 * 1024.0))
            put("fps", readFps())
            put("maxActive", isMaxMode)
            put("autoDisabled", autoDisabled)
            put("ecoClusterLocked", true)
        }.toString()
    }

     val allClusters = listOf(
        Triple("policy0", 364800L, 2016000L),
        Triple("policy2", 480000L, 3014400L),
        Triple("policy5", 480000L, 2803200L),
        Triple("policy7", 480000L, 3206400L)
    )
    val cmds = StringBuilder()
    for ((pol, minF, maxF) in allClusters) {
        val base = "/sys/devices/system/cpu/cpufreq/$pol"
        when (mode) {
            "eco" -> {
                val ecoMax = (maxF * 0.55).toLong().coerceAtLeast(minF)
                cmds.append("echo powersave > $base/scaling_governor; echo $ecoMax > $base/scaling_max_freq; echo $minF > $base/scaling_min_freq; ")
            }
            "balance" -> {
                cmds.append("echo walt > $base/scaling_governor; echo $maxF > $base/scaling_max_freq; echo $minF > $base/scaling_min_freq; ")
            }
            "perf" -> {
                val perfMin = (maxF * 0.70).toLong().coerceIn(minF, maxF)
                cmds.append("echo performance > $base/scaling_governor; echo $maxF > $base/scaling_max_freq; echo $perfMin > $base/scaling_min_freq; ")
            }
            "custom" -> {
                val cMax = (customMaxGhz * 1_000_000).toLong().coerceIn(minF, maxF)
                val cMin = (customMinGhz * 1_000_000).toLong().coerceIn(minF, cMax)
                cmds.append("echo walt > $base/scaling_governor; echo $cMax > $base/scaling_max_freq; echo $cMin > $base/scaling_min_freq; ")
            }
        }
    }
    if (cmds.isNotEmpty()) RootShell.run(cmds.toString())
}
    fun setPerClusterFreqs(
        p2MinGhz: Double, p2MaxGhz: Double,
        p5MinGhz: Double, p5MaxGhz: Double,
        p7MinGhz: Double, p7MaxGhz: Double,
        governor: String = "walt"
    ) {
        val bounds = mapOf(
            "policy2" to Pair(480000L, 3014400L),
            "policy5" to Pair(480000L, 2803200L),
            "policy7" to Pair(480000L, 3206400L)
        )
        val requested = listOf(
            Triple("policy2", p2MinGhz, p2MaxGhz),
            Triple("policy5", p5MinGhz, p5MaxGhz),
            Triple("policy7", p7MinGhz, p7MaxGhz)
        )
        val cmds = StringBuilder()
        for ((pol, minReq, maxReq) in requested) {
            val (absMin, absMax) = bounds[pol] ?: continue
            val minKhz = (minReq * 1_000_000).toLong().coerceIn(absMin, absMax)
            val maxKhz = (maxReq * 1_000_000).toLong().coerceIn(minKhz, absMax)
            val base = "/sys/devices/system/cpu/cpufreq/$pol"
            cmds.append("echo $governor > $base/scaling_governor; echo $minKhz > $base/scaling_min_freq; echo $maxKhz > $base/scaling_max_freq; ")
        }
        if (cmds.isNotEmpty()) RootShell.run(cmds.toString())
    }

        fun setGpuMode(mode: String, customMinMhz: Int = 264, customMaxMhz: Int = 937) {
        val cmd = when (mode) {
            "eco" -> "echo 264000000 > $GPU_BASE/min_gpuclk; echo 264000000 > $GPU_BASE/max_gpuclk; echo 0 > $GPU_BASE/force_clk_on"
            "balance" -> "echo 264000000 > $GPU_BASE/min_gpuclk; echo 510000000 > $GPU_BASE/max_gpuclk; echo 0 > $GPU_BASE/force_clk_on"
            "perf" -> "echo 510000000 > $GPU_BASE/min_gpuclk; echo 937000000 > $GPU_BASE/max_gpuclk; echo 1 > $GPU_BASE/force_clk_on"
            "custom" -> {
                val minHz = customMinMhz * 1_000_000L
                val maxHz = customMaxMhz * 1_000_000L
                "echo $minHz > $GPU_BASE/min_gpuclk; echo $maxHz > $GPU_BASE/max_gpuclk"
            }
            else -> ""
        }
        if (cmd.isNotEmpty()) RootShell.run(cmd)
    }

        fun setMaxMode(enable: Boolean) {
        isMaxMode = enable
        maxOverheatStart = 0L
        val allClusters = listOf(
            Triple("policy0", 364800L, 2016000L),
            Triple("policy2", 480000L, 3014400L),
            Triple("policy5", 480000L, 2803200L),
            Triple("policy7", 480000L, 3206400L)
        )
        if (enable) {
            val cmds = StringBuilder()
            cmds.append("stop mi_thermald; stop vendor.thermal-hal; setprop sys.thermal.enable false; ")
            for ((pol, _, maxF) in allClusters) {
                val base = "/sys/devices/system/cpu/cpufreq/$pol"
                cmds.append("echo performance > $base/scaling_governor; echo $maxF > $base/scaling_max_freq; echo $maxF > $base/scaling_min_freq; ")
            }
            cmds.append("echo 937000000 > $GPU_BASE/max_gpuclk; echo 510000000 > $GPU_BASE/min_gpuclk; echo 1 > $GPU_BASE/force_clk_on; echo 1 > $GPU_BASE/force_bus_on; echo 1 > $GPU_BASE/force_rail_on")
            RootShell.run(cmds.toString())
        } else {
            val cmds = StringBuilder()
            cmds.append("echo 0 > $GPU_BASE/force_clk_on; echo 0 > $GPU_BASE/force_bus_on; echo 0 > $GPU_BASE/force_rail_on; ")
            for ((pol, minF, maxF) in allClusters) {
                val base = "/sys/devices/system/cpu/cpufreq/$pol"
                cmds.append("echo walt > $base/scaling_governor; echo $maxF > $base/scaling_max_freq; echo $minF > $base/scaling_min_freq; ")
            }
            cmds.append("start vendor.thermal-hal; start mi_thermald; setprop sys.thermal.enable true")
            RootShell.run(cmds.toString())
            setCpuMode("balance")
            setGpuMode("balance")
        }
    }


    fun cleanRam(): Double {
        val before = readMemAvailableGb()
        RootShell.run("sync; echo 3 > /proc/sys/vm/drop_caches; am kill-all")
        val after = readMemAvailableGb()
        return (after - before).coerceAtLeast(0.2)
    }

    private fun readMemAvailableGb(): Double {
        var avail = 0.0
        File("/proc/meminfo").forEachLine { l ->
            if (l.startsWith("MemAvailable:")) {
                avail = (l.filter { it.isDigit() }.toDoubleOrNull() ?: 0.0) / (1024.0 * 1024.0)
            }
        }
        return avail
    }
}
