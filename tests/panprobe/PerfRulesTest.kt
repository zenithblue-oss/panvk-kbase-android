// Host self-check of PanProbe's PerfRules.kt, no Android and no test library needed.
// kotlinc PerfRulesTest.kt <app>/PerfRules.kt -d /tmp/pr && kotlin -cp /tmp/pr PerfRulesTestKt
import dev.zenithblue.panvktest.PerfRules

private fun <T> eq(want: T, got: T) { if (want != got) throw AssertionError("want $want, got $got") }

fun main() {
    // Full budgets must stay what old runs used.
    eq(30, PerfRules.submitStressSeconds(false))
    eq(1000, PerfRules.fpsLoopMs(false))
    eq(emptyList<String>(), PerfRules.budgetEnv(false))
    eq(2, PerfRules.submitStressSeconds(true))
    eq(200, PerfRules.fpsLoopMs(true))
    eq(listOf("PT_QUICK=1", "PT_TESS_MS=150", "PT_WP_MS=50", "PT_WL_MS=500"), PerfRules.budgetEnv(true))

    for (t in listOf("fl12_0_exec", "fl12_1_exec")) eq(emptyList<String>(), PerfRules.quickArgs(t, false))
    eq(listOf("residency."), PerfRules.quickArgs("fl12_0_exec", true))
    eq(emptyList<String>(), PerfRules.quickArgs("fl12_1_exec", true))
    val limits = mapOf("0" to 2_000_000L, "7" to 3_000_000L, "gpu" to 900L)
    eq(null, PerfRules.throttleReason(0, limits, limits))
    eq("thermal_status_2", PerfRules.throttleReason(2, limits, limits))
    eq("cpu_clock_limit_dropped", PerfRules.throttleReason(0, limits, limits + ("7" to 2_500_000L)))
    eq("thermal_status_1+gpu_clock_limit_dropped", PerfRules.throttleReason(1, limits, limits + ("gpu" to 800L)))
    // A limit that rises or can no longer be read is not a throttle.
    eq(null, PerfRules.throttleReason(0, limits, mapOf("0" to 2_200_000L)))
    eq(null, PerfRules.throttleReason(0, emptyMap(), emptyMap()))
    println("PASS PerfRules")
}
