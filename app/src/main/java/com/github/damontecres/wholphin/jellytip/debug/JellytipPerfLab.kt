package com.github.damontecres.wholphin.jellytip.debug

import java.util.concurrent.TimeUnit

/**
 * LAB ONLY (never merged): `adb shell setprop debug.jellytip.off still,scrims` then restart the app to skip
 * those draw layers, so the GPU cost of each can be bisected on the TV. Read once per process.
 * `all` turns every key off. Prop values are capped at 92 bytes, so one-letter aliases work too.
 */
object JellytipPerfLab {
    private val aliases =
        mapOf(
            "s" to "still", "k" to "kb", "c" to "scrims", "b" to "backdrop", "i" to "cardimg", "j" to "cardscrim",
            "f" to "focusfx", "d" to "sibdim", "g" to "stage", "l" to "logo", "t" to "logotint", "r" to "rowalpha", "w" to "drawerscrim",
        )

    private fun readRaw(): String {
        try {
            val p = ProcessBuilder("getprop", "debug.jellytip.off").redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText().trim()
            if (!p.waitFor(1, TimeUnit.SECONDS)) p.destroy()
            if (out.isNotEmpty()) return out
        } catch (_: Throwable) {
        }
        return try {
            Class
                .forName("android.os.SystemProperties")
                .getMethod("get", String::class.java, String::class.java)
                .invoke(null, "debug.jellytip.off", "") as? String ?: ""
        } catch (_: Throwable) {
            ""
        }
    }

    private val keys: Set<String> by lazy {
        val set = readRaw().split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { aliases[it] ?: it }.toSet()
        JellytipTrace.log("perf", "lab off=$set")
        set
    }

    fun off(key: String): Boolean = keys.contains("all") || keys.contains(key)
}
