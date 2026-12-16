package com.github.damontecres.wholphin.jellytip.debug

/**
 * LAB ONLY (never merged): `adb shell setprop debug.jellytip.off still,scrims,...` then restart the app to skip
 * those draw layers, so the GPU cost of each can be bisected on the TV. Read once per process.
 */
object JellytipPerfLab {
    private val keys: Set<String> by lazy {
        val set =
            try {
                val raw =
                    Class
                        .forName("android.os.SystemProperties")
                        .getMethod("get", String::class.java, String::class.java)
                        .invoke(null, "debug.jellytip.off", "") as? String
                raw.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            } catch (_: Throwable) {
                emptySet()
            }
        JellytipTrace.log("perf", "lab off=$set")
        set
    }

    fun off(key: String): Boolean = keys.contains(key)
}
