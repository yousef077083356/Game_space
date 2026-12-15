package com.local.gamespace.core

import java.io.BufferedReader
import java.io.DataOutputStream
import java.io.InputStreamReader

object RootShell {
    private var process: Process? = null
    private var os: DataOutputStream? = null
    private var reader: BufferedReader? = null

    @Synchronized
    private fun ensureShell(): Boolean {
        return try {
            if (process == null || !process!!.isAlive) {
                process = Runtime.getRuntime().exec("su")
                os = DataOutputStream(process!!.outputStream)
                reader = BufferedReader(InputStreamReader(process!!.inputStream))
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    @Synchronized
    fun run(cmd: String): String {
        if (!ensureShell()) return ""
        return try {
            val marker = "___END_${System.nanoTime()}___"
            os!!.writeBytes("$cmd; echo $marker\n")
            os!!.flush()
            val sb = StringBuilder()
            var line: String?
            while (reader!!.readLine().also { line = it } != null) {
                if (line!!.contains(marker)) break
                sb.append(line).append("\n")
            }
            sb.toString().trim()
        } catch (e: Exception) {
            process = null
            ""
        }
    }

    fun hasRoot(): Boolean = run("id").contains("uid=0")
}
