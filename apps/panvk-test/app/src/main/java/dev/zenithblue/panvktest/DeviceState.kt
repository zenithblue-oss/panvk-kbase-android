package dev.zenithblue.panvktest

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.system.Os
import android.system.OsConstants
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Thermal status, battery temperature and clocks before and after one perf test. Created right before the test;
 * [stop] ends it. A value the app may not read (SELinux blocks many GPU nodes) is "unavailable:<reason>".
 */
class DeviceState(private val ctx: Context) {
    private class Reading(val json: JSONObject, val limits: Map<String, Long>) {
        fun line() = json.keys().asSequence().joinToString(" ") { "$it=${json.get(it)}" }
    }

    private val pm = ctx.getSystemService(PowerManager::class.java)
    private val before = read()
    private var after: Reading? = null
    // The status can rise and fall again while the test runs. The listener is also called once at the start.
    private val maxThermal = AtomicInteger(pm.currentThermalStatus)
    private val listener = PowerManager.OnThermalStatusChangedListener { s -> maxThermal.accumulateAndGet(s) { a, b -> maxOf(a, b) } }

    init { pm.addThermalStatusListener({ it.run() }, listener) }

    fun stop() {
        pm.removeThermalStatusListener(listener)
        after = read().also { maxThermal.accumulateAndGet(pm.currentThermalStatus) { a, b -> maxOf(a, b) } }
    }

    val unreliable: String? get() = PerfRules.throttleReason(maxThermal.get(), before.limits, after?.limits ?: emptyMap())

    fun toJson(): JSONObject = JSONObject().put("before", before.json).put("after", after?.json ?: JSONObject.NULL)
        .put("maxThermalStatus", maxThermal.get())

    fun lines(test: String) = listOf("DEVICE $test before ${before.line()}",
        "DEVICE $test after ${after?.line() ?: "unavailable:read_failed"} max_thermal_status=${maxThermal.get()}")

    private fun read(): Reading {
        val limits = HashMap<String, Long>()
        val battery = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE }
        val cpus = (0 until Os.sysconf(OsConstants._SC_NPROCESSORS_CONF).toInt()).joinToString(",") { n ->
            val dir = "/sys/devices/system/cpu/cpu$n/cpufreq"
            val max = node("$dir/scaling_max_freq")
            max.toLongOrNull()?.let { limits["$n"] = it }
            "$n:${node("$dir/scaling_cur_freq")}/$max"
        }
        // The first GPU clock node that can be read, else why the last one that exists cannot.
        var gpu = "unavailable:not_found"
        for ((cur, max) in gpuNodes()) {
            val v = node(cur)
            if (v == "unavailable:not_found") continue
            gpu = v
            if (v.startsWith("unavailable:")) continue
            val m = max?.let { node(it) } ?: "unavailable:no_node"
            m.toLongOrNull()?.let { limits["gpu"] = it }
            gpu = "$v/$m@$cur"
            break
        }
        return Reading(JSONObject().put("thermal_status", pm.currentThermalStatus)
            .put("battery_c", battery?.let { it / 10.0 } ?: "unavailable:no_battery_reading")
            .put("cpu_khz", cpus).put("gpu_clock", gpu), limits)
    }

    /** Current and maximum clock nodes. The unit is the vendor's, so the node path is part of the value. */
    private fun gpuNodes(): List<Pair<String, String?>> {
        val mali = "/sys/class/misc/mali0/device"
        val devfreq = File("$mali/devfreq").listFiles()?.map { it.path }.orEmpty()
        return devfreq.map { "$it/cur_freq" to "$it/max_freq" } + listOf(
            "$mali/cur_freq" to "$mali/scaling_max_freq", // Pixel
            "/sys/kernel/gpu/gpu_clock" to "/sys/kernel/gpu/gpu_max_clock", // Samsung
            "/sys/kernel/ged/hal/current_freqency" to null // MediaTek, the vendor's spelling
        )
    }

    private fun node(path: String): String = try {
        File(path).readText().trim().replace(Regex("\\s+"), "_").ifEmpty { "unavailable:empty" }
    } catch (e: Exception) {
        "unavailable:" + when {
            e.message?.contains("EACCES") == true || e.message?.contains("Permission denied") == true -> "permission_denied"
            e.message?.contains("ENOENT") == true -> "not_found"
            else -> "read_error"
        }
    }
}
