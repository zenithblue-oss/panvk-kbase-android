package dev.zenithblue.panvktest

/**
 * Time budgets of a quick and a full run, and when a perf result counts as throttled. No Android types here:
 * tests/panprobe/PerfRulesTest.kt runs it on the host.
 */
object PerfRules {
    // A quick run has the same tests as a full run. Tests with a fixed run time get less of it, and the slow ones run
    // fewer cases (PT_QUICK, quickArgs): each prints a "QUICK <test> skipped: ..." line.
    // The full values of the env budgets are the defaults in device/tess-perf.c, workload-perf.c and wait-latency.c.
    fun submitStressSeconds(quick: Boolean) = if (quick) 2 else 30
    fun fpsLoopMs(quick: Boolean) = if (quick) 200 else 1000

    /** Case filter of a quick run for fl12_0_exec, which starts a process and a device per case. */
    fun quickArgs(test: String, quick: Boolean) = if (quick && test == "fl12_0_exec") listOf("residency.") else emptyList()

    fun budgetEnv(quick: Boolean): List<String> =
        if (quick) listOf("PT_QUICK=1", "PT_TESS_MS=150", "PT_WP_MS=50", "PT_WL_MS=500") else emptyList()

    /**
     * Why a perf result is unreliable, or null. [maxThermal] is the highest PowerManager thermal status seen while the
     * test ran (0 = no throttling). The maps hold the clock limits (CPU number or "gpu" to limit); a clock that could
     * not be read is not in them, so it never marks a result.
     */
    fun throttleReason(maxThermal: Int, limitsBefore: Map<String, Long>, limitsAfter: Map<String, Long>): String? {
        val dropped = limitsBefore.filter { (k, v) -> (limitsAfter[k] ?: v) < v }.keys
        return listOfNotNull(
            if (maxThermal > 0) "thermal_status_$maxThermal" else null,
            if (dropped.any { it != "gpu" }) "cpu_clock_limit_dropped" else null,
            if ("gpu" in dropped) "gpu_clock_limit_dropped" else null
        ).joinToString("+").ifEmpty { null }
    }
}
